package app.weightbridge

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import app.weightbridge.core.BodyMeasurement
import app.weightbridge.core.FatSample
import app.weightbridge.core.MeasurementMerger
import app.weightbridge.core.MeasurementSource
import app.weightbridge.core.WeightSample
import kotlinx.coroutines.runBlocking
import java.time.Instant
import kotlin.reflect.KClass

/**
 * Lukee painon ja rasvaprosentin Health Connectista (Terveysyhteys). Withings-sovellus
 * kirjoittaa ne sinne, kun Health Connect -yhteys on Withings-sovelluksessa päällä.
 */
class HealthConnectSource(private val context: Context) : MeasurementSource {

    override fun fetch(since: Long): List<BodyMeasurement> = runBlocking { fetchSuspend(since) }

    suspend fun fetchSuspend(since: Long): List<BodyMeasurement> {
        val client = HealthConnectClient.getOrCreate(context)
        val filter = TimeRangeFilter.after(Instant.ofEpochSecond(since))
        val weights = readAll(client, WeightRecord::class, filter)
            .filter { it.metadata.dataOrigin.packageName !in IGNORED_ORIGINS }
            .map {
                WeightSample(it.metadata.id, it.time.epochSecond, it.weight.inKilograms, it.metadata.dataOrigin.packageName)
            }
        val fats = readAll(client, BodyFatRecord::class, filter)
            .filter { it.metadata.dataOrigin.packageName !in IGNORED_ORIGINS }
            .map { FatSample(it.time.epochSecond, it.percentage.value, it.metadata.dataOrigin.packageName) }
        return MeasurementMerger.merge(weights, fats)
    }

    /**
     * Kaikkien Terveysyhteyden painojen ajat (myös Garminin omat): näitä ei tuoda
     * tiedostosta uudelleen, koska ne ovat jo Garminissa.
     */
    suspend fun allWeightTimestamps(): List<Long> {
        val client = HealthConnectClient.getOrCreate(context)
        return readAll(client, WeightRecord::class, TimeRangeFilter.after(Instant.EPOCH)).map { it.time.epochSecond }
    }

    /** Viimeisin punnitus, näytetään käyttäjälle tarkistukseksi. */
    suspend fun latest(): BodyMeasurement? =
        fetchSuspend(Instant.now().epochSecond - 365L * 86_400).maxByOrNull { it.timestamp }

    /**
     * Vianmääritys: mitä Terveysyhteydessä on viimeisen vuoden ajalta, ryhmiteltynä
     * sovelluksen mukaan, joka tiedot on kirjoittanut.
     */
    suspend fun diagnose(): String = buildString {
        val client = HealthConnectClient.getOrCreate(context)
        val granted = runCatching { client.permissionController.getGrantedPermissions() }
            .getOrElse {
                append("Lupien tarkistus epäonnistui: ${it.message}")
                return@buildString
            }
        appendLine("Luvat:")
        appendLine("  paino: " + yesNo(HealthPermission.getReadPermission(WeightRecord::class) in granted))
        appendLine("  rasvaprosentti: " + yesNo(HealthPermission.getReadPermission(BodyFatRecord::class) in granted))
        appendLine("  vanhat tiedot: " + yesNo(HISTORY_PERMISSION in granted))
        appendLine("  taustalukeminen: " + yesNo(BACKGROUND_PERMISSION in granted))

        val filter = TimeRangeFilter.after(Instant.now().minusSeconds(365L * 86_400))
        try {
            val weights = readAll(client, WeightRecord::class, filter)
            val fats = readAll(client, BodyFatRecord::class, filter)
            appendLine()
            appendLine("Painoja Terveysyhteydessä (viim. 12 kk): ${weights.size}")
            weights.groupBy { it.metadata.dataOrigin.packageName }.forEach { (pkg, list) ->
                val last = list.maxBy { it.time }
                val ignored = if (pkg in IGNORED_ORIGINS) " (ohitetaan)" else ""
                appendLine("  ${appName(pkg)}$ignored: ${list.size} kpl, viimeisin ${formatDate(last.time)} " +
                    "%.1f kg".format(last.weight.inKilograms))
            }
            appendLine("Rasvaprosentteja: ${fats.size}")
            fats.groupBy { it.metadata.dataOrigin.packageName }.forEach { (pkg, list) ->
                appendLine("  ${appName(pkg)}: ${list.size} kpl, viimeisin ${formatDate(list.maxBy { it.time }.time)}")
            }
            if (weights.none { it.metadata.dataOrigin.packageName == WITHINGS_PACKAGE }) {
                appendLine()
                appendLine("Withings ei ole kirjoittanut painoja Terveysyhteyteen.")
            }
        } catch (e: Exception) {
            appendLine()
            appendLine("Lukeminen epäonnistui: ${e.javaClass.simpleName}: ${e.message}")
        }
    }.trim()

    private fun yesNo(b: Boolean) = if (b) "kyllä" else "EI"

    private fun formatDate(t: Instant) =
        java.time.format.DateTimeFormatter.ofPattern("d.M.yyyy").withZone(java.time.ZoneId.systemDefault()).format(t)

    private fun appName(pkg: String): String = when (pkg) {
        WITHINGS_PACKAGE -> "Withings"
        "com.garmin.android.apps.connectmobile" -> "Garmin Connect"
        "com.google.android.apps.fitness" -> "Google Fit"
        "com.sec.android.app.shealth" -> "Samsung Health"
        else -> runCatching {
            context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
    }

    private suspend fun <T : Record> readAll(
        client: HealthConnectClient,
        type: KClass<T>,
        filter: TimeRangeFilter,
    ): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val response = client.readRecords(ReadRecordsRequest(type, filter, pageToken = token))
            out += response.records
            token = response.pageToken
        } while (!token.isNullOrEmpty())
        return out
    }

    companion object {
        /** Garminin omia painoja ei lähetetä takaisin Garminiin (estää silmukan). */
        private val IGNORED_ORIGINS = setOf("com.garmin.android.apps.connectmobile")

        const val WITHINGS_PACKAGE = "com.withings.wiscale2"
        const val HEALTH_CONNECT_PACKAGE = "com.google.android.apps.healthdata"

        val READ_PERMISSIONS = setOf(
            HealthPermission.getReadPermission(WeightRecord::class),
            HealthPermission.getReadPermission(BodyFatRecord::class),
        )
        const val BACKGROUND_PERMISSION = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
        /** Ilman tätä Terveysyhteys antaa vain noin 30 päivää ennen luvan myöntämistä. */
        const val HISTORY_PERMISSION = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY
        val ALL_PERMISSIONS = READ_PERMISSIONS + BACKGROUND_PERMISSION + HISTORY_PERMISSION

        fun isAvailable(context: Context): Boolean =
            HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

        suspend fun grantedPermissions(context: Context): Set<String> =
            HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions()
    }
}
