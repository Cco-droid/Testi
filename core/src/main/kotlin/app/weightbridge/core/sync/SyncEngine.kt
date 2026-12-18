package app.weightbridge.core.sync

import app.weightbridge.core.AuthException
import app.weightbridge.core.BodyMeasurement
import app.weightbridge.core.MeasurementSource
import app.weightbridge.core.fit.FitWeightEncoder
import app.weightbridge.core.garmin.GarminClient
import app.weightbridge.core.garmin.UploadResult
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class SyncResult(val uploaded: List<BodyMeasurement>, val message: String)

/** Lukee uudet mittaukset lähteestä ja lähettää ne Garmin Connectiin yhtenä FIT-tiedostona. */
class SyncEngine(
    private val settings: Settings,
    private val source: MeasurementSource,
    private val garmin: GarminClient,
    private val encoder: FitWeightEncoder = FitWeightEncoder(),
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    fun run(log: (String) -> Unit = {}): SyncResult {
        val now = clock()
        if (settings.garminOAuth1 == null) error("Garmin-tiliä ei ole yhdistetty")

        // Katsotaan muutama päivä taaksepäin, koska Withings voi viedä mittauksen
        // Health Connectiin myöhässä. Tuplat estetään tunnisteiden avulla.
        val synced = settings.syncedIds.toSet()
        val lastSync = settings.lastSyncTime
        // Kunnes ensimmäinen punnitus on lähetetty, haetaan aina koko alkuhistoria.
        val since = if (lastSync == null || synced.isEmpty()) {
            now - settings.initialHistoryDays * 86_400L
        } else {
            lastSync - LOOKBACK_SEC
        }
        val all = source.fetch(since)
        val fresh = all.filter { it.id !in synced }.distinctBy { it.id }.sortedBy { it.timestamp }
        log("Löytyi ${all.size} punnitusta, joista uusia ${fresh.size}")

        if (fresh.isNotEmpty()) {
            val fit = encoder.encode(fresh, now)
            val result = uploadWithRetry("weight_${now}.fit", fit, now)
            if (result == UploadResult.DUPLICATE) log("Garmin: tiedosto oli jo ladattu")
            settings.syncedIds = settings.syncedIds + fresh.map { it.id }
        }
        // Aikaleimaa ei siirretä eteenpäin ennen kuin lähteestä on löytynyt jotain: muuten
        // ensimmäiset, myöhässä saapuvat punnitukset jäisivät hakuikkunan ulkopuolelle.
        if (all.isNotEmpty()) settings.lastSyncTime = now

        val message = if (all.isEmpty()) {
            "${format(now)}: Terveysyhteydestä ei löytynyt punnituksia"
        } else if (fresh.isEmpty()) {
            "${format(now)}: ei uusia punnituksia"
        } else {
            val last = fresh.last()
            "${format(now)}: lähetetty Garminiin ${fresh.size} kpl (viimeisin ${describe(last)})"
        }
        settings.lastResult = message
        log(message)
        return SyncResult(fresh, message)
    }

    /**
     * Lähettää tiedostosta tuodut punnitukset Garminiin [CHUNK] kappaleen erissä.
     * Jo aiemmin tuodut ja punnitukset, jotka ovat alle 5 minuutin päässä jostain
     * [alreadyInGarmin]-ajasta, ohitetaan.
     */
    fun uploadImported(
        measurements: List<BodyMeasurement>,
        alreadyInGarmin: Collection<Long> = emptyList(),
        log: (String) -> Unit = {},
    ): Int {
        if (settings.garminOAuth1 == null) error("Garmin-tiliä ei ole yhdistetty")
        val pending = pendingImports(measurements, alreadyInGarmin)
        val now = clock()
        var done = 0
        for ((index, chunk) in pending.chunked(CHUNK).withIndex()) {
            uploadWithRetry("withings_import_${now}_$index.fit", encoder.encode(chunk, now), now)
            settings.importedTimestamps = settings.importedTimestamps + chunk.map { it.timestamp }
            done += chunk.size
            log("Lähetetty $done / ${pending.size}")
        }
        val message = "${format(now)}: vanhoja punnituksia lähetetty Garminiin $done kpl"
        settings.lastResult = message
        return done
    }

    /** Ne tuodut punnitukset, joita ei ole vielä lähetetty. */
    fun pendingImports(measurements: List<BodyMeasurement>, alreadyInGarmin: Collection<Long>): List<BodyMeasurement> {
        val imported = settings.importedTimestamps
        val existing = alreadyInGarmin.sorted()
        return measurements
            .filter { it.timestamp !in imported }
            .filter { m -> existing.none { kotlin.math.abs(it - m.timestamp) <= DUPLICATE_WINDOW_SEC } }
            .distinctBy { it.timestamp }
            .sortedBy { it.timestamp }
    }

    private fun garminAccessToken(now: Long, forceNew: Boolean): String {
        val cached = settings.garminOAuth2
        if (!forceNew && cached != null && cached.expiresAt - 120 > now) return cached.accessToken
        val consumer = settings.garminConsumer ?: garmin.fetchConsumer().also { settings.garminConsumer = it }
        val oauth1 = settings.garminOAuth1 ?: error("Garmin-tiliä ei ole yhdistetty")
        val oauth2 = garmin.exchangeOAuth2(consumer, oauth1, now)
        settings.garminOAuth2 = oauth2
        return oauth2.accessToken
    }

    private fun uploadWithRetry(name: String, bytes: ByteArray, now: Long): UploadResult =
        try {
            garmin.uploadFit(garminAccessToken(now, forceNew = false), name, bytes)
        } catch (e: AuthException) {
            garmin.uploadFit(garminAccessToken(now, forceNew = true), name, bytes)
        }

    private fun format(epochSeconds: Long): String =
        DateTimeFormatter.ofPattern("d.M.yyyy HH:mm").withZone(zone).format(Instant.ofEpochSecond(epochSeconds))

    companion object {
        private const val LOOKBACK_SEC = 3 * 86_400L
        private const val DUPLICATE_WINDOW_SEC = 300L
        private const val CHUNK = 100

        /** Esim. "82.3 kg, rasva 21.4 %". */
        fun describe(m: BodyMeasurement): String {
            val weight = "%.1f kg".format(m.weightKg)
            val fat = m.fatPercent?.let { ", rasva " + "%.1f".format(it) + " %" } ?: ""
            return weight + fat
        }
    }
}
