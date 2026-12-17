package app.weightbridge.core.garmin

import app.weightbridge.core.ApiException
import app.weightbridge.core.AuthException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class GarminConsumer(val key: String, val secret: String)

/** Pitkäikäinen (noin vuoden) OAuth1-token, jolla haetaan lyhytikäisiä OAuth2-tokeneita. */
data class GarminOAuth1(val token: String, val secret: String, val mfaToken: String?)

data class GarminOAuth2(val accessToken: String, val expiresAt: Long)

enum class UploadResult { UPLOADED, DUPLICATE }

/**
 * Garmin Connectin epävirallinen rajapinta, sama jota Garminin mobiilisovellus käyttää
 * (toteutus seuraa avoimen lähdekoodin garth-kirjastoa). Garmin ei tarjoa kuluttajille
 * virallista rajapintaa painotietojen kirjoittamiseen.
 */
class GarminClient(
    private val http: OkHttpClient,
    private val connectApi: HttpUrl = "https://connectapi.garmin.com/".toHttpUrl(),
    private val consumerUrl: HttpUrl = "https://thegarth.s3.amazonaws.com/oauth_consumer.json".toHttpUrl(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Haetaan Garmin-mobiilisovelluksen OAuth-consumer-avaimet (julkaistu garth-projektin toimesta). */
    fun fetchConsumer(): GarminConsumer {
        val req = Request.Builder().url(consumerUrl).get().build()
        http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw ApiException("OAuth consumerin haku epäonnistui: HTTP ${r.code}")
            val o = json.parseToJsonElement(text).jsonObject
            return GarminConsumer(
                o["consumer_key"]!!.jsonPrimitive.content,
                o["consumer_secret"]!!.jsonPrimitive.content,
            )
        }
    }

    /** Vaihtaa SSO-kirjautumisesta saadun lipun (ST-...) OAuth1-tokeniksi. */
    fun ticketToOAuth1(consumer: GarminConsumer, ticket: String): GarminOAuth1 {
        val url = connectApi.newBuilder()
            .addPathSegments("oauth-service/oauth/preauthorized")
            .addQueryParameter("ticket", ticket)
            .addQueryParameter("login-url", SSO_EMBED)
            .addQueryParameter("accepts-mfa-tokens", "true")
            .build()
        val auth = OAuth1Signer.authorizationHeader("GET", url, emptyList(), consumer.key, consumer.secret)
        val req = Request.Builder().url(url).get()
            .header("Authorization", auth)
            .header("User-Agent", MOBILE_USER_AGENT)
            .build()
        http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (r.code == 401 || r.code == 403) throw AuthException("Garmin hylkäsi kirjautumisen (HTTP ${r.code})")
            if (!r.isSuccessful) throw ApiException("Garmin preauthorized HTTP ${r.code}: ${text.take(200)}")
            val params = parseForm(text)
            return GarminOAuth1(
                token = params["oauth_token"] ?: throw ApiException("Garmin: oauth_token puuttuu"),
                secret = params["oauth_token_secret"] ?: throw ApiException("Garmin: oauth_token_secret puuttuu"),
                mfaToken = params["mfa_token"],
            )
        }
    }

    fun exchangeOAuth2(consumer: GarminConsumer, oauth1: GarminOAuth1, now: Long): GarminOAuth2 {
        val url = connectApi.newBuilder().addPathSegments("oauth-service/oauth/exchange/user/2.0").build()
        val form = buildList { oauth1.mfaToken?.let { add("mfa_token" to it) } }
        val auth = OAuth1Signer.authorizationHeader(
            "POST", url, form, consumer.key, consumer.secret, oauth1.token, oauth1.secret,
        )
        val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
        val req = Request.Builder().url(url).post(body)
            .header("Authorization", auth)
            .header("User-Agent", MOBILE_USER_AGENT)
            .build()
        http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (r.code == 401 || r.code == 403) throw AuthException("Garmin-kirjautuminen on vanhentunut, kirjaudu uudelleen")
            if (!r.isSuccessful) throw ApiException("Garmin token exchange HTTP ${r.code}: ${text.take(200)}")
            val o = json.parseToJsonElement(text).jsonObject
            val expiresIn = o["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L
            return GarminOAuth2(o["access_token"]!!.jsonPrimitive.content, now + expiresIn)
        }
    }

    fun uploadFit(accessToken: String, fileName: String, bytes: ByteArray): UploadResult {
        val url = connectApi.newBuilder().addPathSegments("upload-service/upload").build()
        val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, bytes.toRequestBody("application/octet-stream".toMediaType()))
            .build()
        val req = Request.Builder().url(url).post(multipart)
            .header("Authorization", "Bearer $accessToken")
            .header("User-Agent", API_USER_AGENT)
            .build()
        http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            return when {
                r.code == 409 -> UploadResult.DUPLICATE
                r.code == 401 || r.code == 403 -> throw AuthException("Garmin hylkäsi tokenin (HTTP ${r.code})")
                r.isSuccessful -> UploadResult.UPLOADED
                else -> throw ApiException("Garmin upload HTTP ${r.code}: ${text.take(300)}")
            }
        }
    }

    companion object {
        const val SSO = "https://sso.garmin.com/sso"
        const val SSO_EMBED = "$SSO/embed"
        const val MOBILE_USER_AGENT = "com.garmin.android.apps.connectmobile"
        const val API_USER_AGENT = "GCM-iOS-5.7.2.1"

        /** Garminin kirjautumissivu, joka avataan WebView'ssä. */
        val SIGNIN_URL: String = "$SSO/signin".toHttpUrl().newBuilder()
            .addQueryParameter("id", "gauth-widget")
            .addQueryParameter("embedWidget", "true")
            .addQueryParameter("gauthHost", SSO_EMBED)
            .addQueryParameter("service", SSO_EMBED)
            .addQueryParameter("source", SSO_EMBED)
            .addQueryParameter("redirectAfterAccountLoginUrl", SSO_EMBED)
            .addQueryParameter("redirectAfterAccountCreationUrl", SSO_EMBED)
            .build().toString()

        private val TICKET_REGEX = Regex("""ticket=(ST-[^"'&\\\s<]+)""")

        /** Etsii SSO-lipun URL:stä tai sivun HTML:stä. */
        fun extractTicket(text: String): String? =
            TICKET_REGEX.find(text)?.groupValues?.get(1)

        internal fun parseForm(text: String): Map<String, String> =
            text.trim().split("&").filter { it.contains("=") }.associate {
                val (k, v) = it.split("=", limit = 2)
                java.net.URLDecoder.decode(k, "UTF-8") to java.net.URLDecoder.decode(v, "UTF-8")
            }
    }
}
