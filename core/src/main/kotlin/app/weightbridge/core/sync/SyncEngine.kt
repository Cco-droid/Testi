package app.weightbridge.core.sync

import app.weightbridge.core.AuthException
import app.weightbridge.core.BodyMeasurement
import app.weightbridge.core.fit.FitWeightEncoder
import app.weightbridge.core.garmin.GarminClient
import app.weightbridge.core.garmin.UploadResult
import app.weightbridge.core.withings.WithingsClient
import app.weightbridge.core.withings.WithingsTokens
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class SyncResult(val uploaded: List<BodyMeasurement>, val message: String)

/**
 * Hakee uudet mittaukset Withingsistä ja lähettää ne Garmin Connectiin yhtenä FIT-tiedostona.
 */
class SyncEngine(
    private val settings: Settings,
    private val withings: WithingsClient,
    private val garmin: GarminClient,
    private val encoder: FitWeightEncoder = FitWeightEncoder(),
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    fun run(log: (String) -> Unit = {}): SyncResult {
        val now = clock()
        val creds = settings.withingsCredentials
        if (creds.clientId.isBlank() || creds.clientSecret.isBlank()) error("Withings-sovelluksen Client ID / Secret puuttuu")
        var tokens = settings.withingsTokens ?: error("Withings-tiliä ei ole yhdistetty")
        if (settings.garminOAuth1 == null) error("Garmin-tiliä ei ole yhdistetty")

        if (tokens.expiresAt - 120 < now) {
            log("Uusitaan Withings-token…")
            tokens = refreshWithings(tokens, now)
        }

        val since = settings.lastUpdate ?: (now - settings.initialHistoryDays * 86_400L)
        log("Haetaan Withings-mittaukset ${format(since)} jälkeen…")
        val heightM = settings.heightCm?.let { it / 100.0 }
        val all = try {
            withings.getMeasurements(tokens.accessToken, since, heightM)
        } catch (e: AuthException) {
            log("Withings-token hylättiin, yritetään uusia…")
            tokens = refreshWithings(tokens, now)
            withings.getMeasurements(tokens.accessToken, since, heightM)
        }

        val synced = settings.syncedIds.toSet()
        val fresh = all.filter { it.id !in synced }.distinctBy { it.id }.sortedBy { it.timestamp }
        log("Withingsistä ${all.size} mittausta, joista uusia ${fresh.size}")

        if (fresh.isNotEmpty()) {
            val fit = encoder.encode(fresh, now)
            val result = uploadWithRetry("withings_${now}.fit", fit, now)
            log(if (result == UploadResult.DUPLICATE) "Garmin: tiedosto oli jo ladattu" else "Lähetetty Garminiin")
            settings.syncedIds = settings.syncedIds + fresh.map { it.id }
        }
        // Pieni päällekkäisyys, jotta myöhässä tallentuneet mittaukset eivät jää väliin.
        settings.lastUpdate = now - 3600

        val message = if (fresh.isEmpty()) {
            "${format(now)}: ei uusia mittauksia"
        } else {
            val last = fresh.last()
            val weight = "%.1f kg".format(last.weightKg)
            val fat = last.fatPercent?.let { ", rasva " + "%.1f".format(it) + " %" } ?: ""
            "${format(now)}: lähetetty ${fresh.size} mittausta (viimeisin $weight$fat)"
        }
        settings.lastResult = message
        log(message)
        return SyncResult(fresh, message)
    }

    private fun refreshWithings(tokens: WithingsTokens, now: Long): WithingsTokens {
        val refreshed = withings.refresh(settings.withingsCredentials, tokens.refreshToken, now)
        settings.withingsTokens = refreshed
        return refreshed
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
}
