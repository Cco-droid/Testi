package app.weightbridge.core.withings

import app.weightbridge.core.ApiException
import app.weightbridge.core.AuthException
import app.weightbridge.core.BodyMeasurement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.math.pow

data class WithingsTokens(
    val accessToken: String,
    val refreshToken: String,
    /** Unix-aika sekunteina. */
    val expiresAt: Long,
    val userId: String,
)

data class WithingsCredentials(
    val clientId: String,
    val clientSecret: String,
    val redirectUri: String,
)

/** Withings Public API: OAuth2 ja Measure - Getmeas. */
class WithingsClient(
    private val http: OkHttpClient,
    private val authorizeBase: HttpUrl = "https://account.withings.com/oauth2_user/authorize2".toHttpUrl(),
    private val apiBase: HttpUrl = "https://wbsapi.withings.net/".toHttpUrl(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun authorizeUrl(creds: WithingsCredentials, state: String): String =
        authorizeBase.newBuilder()
            .addQueryParameter("response_type", "code")
            .addQueryParameter("client_id", creds.clientId)
            .addQueryParameter("scope", "user.metrics")
            .addQueryParameter("redirect_uri", creds.redirectUri)
            .addQueryParameter("state", state)
            .build().toString()

    fun exchangeCode(creds: WithingsCredentials, code: String, now: Long): WithingsTokens =
        requestToken(
            now,
            "grant_type" to "authorization_code",
            "client_id" to creds.clientId,
            "client_secret" to creds.clientSecret,
            "code" to code,
            "redirect_uri" to creds.redirectUri,
        )

    fun refresh(creds: WithingsCredentials, refreshToken: String, now: Long): WithingsTokens =
        requestToken(
            now,
            "grant_type" to "refresh_token",
            "client_id" to creds.clientId,
            "client_secret" to creds.clientSecret,
            "refresh_token" to refreshToken,
        )

    private fun requestToken(now: Long, vararg params: Pair<String, String>): WithingsTokens {
        val form = FormBody.Builder().add("action", "requesttoken")
        params.forEach { (k, v) -> form.add(k, v) }
        val body = post(apiBase.resolve("v2/oauth2")!!, form.build(), bearer = null)
        val tokenBody = body["body"]!!.jsonObject
        return WithingsTokens(
            accessToken = tokenBody["access_token"]!!.jsonPrimitive.content,
            refreshToken = tokenBody["refresh_token"]!!.jsonPrimitive.content,
            expiresAt = now + (tokenBody["expires_in"]?.jsonPrimitive?.longOrNull ?: 10800L),
            userId = tokenBody["userid"]?.jsonPrimitive?.content ?: "",
        )
    }

    /**
     * Hakee painomittaukset, joita on lisätty tai muutettu [lastUpdate]-hetken (Unix s) jälkeen.
     * Ryhmät, joissa ei ole painoa, ohitetaan.
     */
    fun getMeasurements(accessToken: String, lastUpdate: Long, heightM: Double?): List<BodyMeasurement> {
        val result = mutableListOf<BodyMeasurement>()
        var offset: Long? = null
        do {
            val form = FormBody.Builder()
                .add("action", "getmeas")
                .add("meastypes", MEAS_TYPES.joinToString(","))
                .add("category", "1") // todelliset mittaukset, ei tavoitteita
                .add("lastupdate", lastUpdate.toString())
            if (offset != null) form.add("offset", offset.toString())
            val resp = post(apiBase.resolve("measure")!!, form.build(), bearer = accessToken)
            val body = resp["body"]!!.jsonObject
            result += parseGroups(body, heightM)
            val more = body["more"]?.jsonPrimitive?.intOrNull ?: 0
            offset = body["offset"]?.jsonPrimitive?.longOrNull
        } while (more != 0 && offset != null && offset > 0)
        return result
    }

    private fun post(url: HttpUrl, form: FormBody, bearer: String?): JsonObject {
        val req = Request.Builder().url(url).post(form).apply {
            if (bearer != null) header("Authorization", "Bearer $bearer")
        }.build()
        http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw ApiException("Withings HTTP ${r.code}: ${text.take(200)}")
            val obj = json.parseToJsonElement(text).jsonObject
            val status = obj["status"]?.jsonPrimitive?.int ?: -1
            if (status == 0) return obj
            val error = obj["error"]?.jsonPrimitive?.content ?: ""
            // 100-102 ja 200 = tunnistusvirheitä, 401 = virheellinen token, 503 = virheellinen refresh token
            if (status in AUTH_ERRORS) throw AuthException("Withings: tunnistus epäonnistui ($status $error)")
            throw ApiException("Withings virhe $status $error")
        }
    }

    companion object {
        const val TYPE_WEIGHT = 1
        const val TYPE_FAT_RATIO = 6
        const val TYPE_FAT_MASS = 8
        const val TYPE_MUSCLE_MASS = 76
        const val TYPE_HYDRATION = 77
        const val TYPE_BONE_MASS = 88
        const val TYPE_VISCERAL_FAT = 170

        val MEAS_TYPES = listOf(
            TYPE_WEIGHT, TYPE_FAT_RATIO, TYPE_FAT_MASS, TYPE_MUSCLE_MASS,
            TYPE_HYDRATION, TYPE_BONE_MASS, TYPE_VISCERAL_FAT,
        )
        private val AUTH_ERRORS = setOf(100, 101, 102, 200, 401, 503)

        internal fun parseGroups(body: JsonObject, heightM: Double?): List<BodyMeasurement> {
            val groups = body["measuregrps"]?.jsonArray ?: return emptyList()
            return groups.mapNotNull { el ->
                val g = el.jsonObject
                val values = mutableMapOf<Int, Double>()
                g["measures"]?.jsonArray?.forEach { m ->
                    val mo = m.jsonObject
                    val type = mo["type"]!!.jsonPrimitive.int
                    val value = mo["value"]!!.jsonPrimitive.long
                    val unit = mo["unit"]!!.jsonPrimitive.int
                    values[type] = value * 10.0.pow(unit)
                }
                val weight = values[TYPE_WEIGHT] ?: return@mapNotNull null
                val fatPercent = values[TYPE_FAT_RATIO]
                    ?: values[TYPE_FAT_MASS]?.let { it / weight * 100.0 }
                BodyMeasurement(
                    id = g["grpid"]!!.jsonPrimitive.long,
                    timestamp = g["date"]!!.jsonPrimitive.long,
                    weightKg = weight,
                    fatPercent = fatPercent,
                    fatMassKg = values[TYPE_FAT_MASS],
                    muscleMassKg = values[TYPE_MUSCLE_MASS],
                    boneMassKg = values[TYPE_BONE_MASS],
                    hydrationPercent = values[TYPE_HYDRATION]?.let { it / weight * 100.0 },
                    visceralFatRating = values[TYPE_VISCERAL_FAT]?.let { Math.round(it).toInt() },
                    bmi = heightM?.takeIf { it > 0.5 }?.let { weight / (it * it) },
                )
            }
        }
    }
}
