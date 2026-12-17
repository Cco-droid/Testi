package app.weightbridge.core.sync

import app.weightbridge.core.garmin.GarminConsumer
import app.weightbridge.core.garmin.GarminOAuth1
import app.weightbridge.core.garmin.GarminOAuth2
import app.weightbridge.core.withings.WithingsCredentials
import app.weightbridge.core.withings.WithingsTokens

/** Yksinkertainen avain-arvo-tallennus (Androidilla SharedPreferences). */
interface KeyValueStore {
    fun get(key: String): String?
    fun put(key: String, value: String?)
}

class InMemoryStore : KeyValueStore {
    private val map = mutableMapOf<String, String>()
    override fun get(key: String) = map[key]
    override fun put(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }
}

/** Tyypitetty näkymä sovelluksen asetuksiin ja tunnuksiin. */
class Settings(private val kv: KeyValueStore) {

    var withingsCredentials: WithingsCredentials
        get() = WithingsCredentials(
            kv.get("withings_client_id").orEmpty(),
            kv.get("withings_client_secret").orEmpty(),
            kv.get("withings_redirect_uri") ?: DEFAULT_REDIRECT_URI,
        )
        set(v) {
            kv.put("withings_client_id", v.clientId.trim())
            kv.put("withings_client_secret", v.clientSecret.trim())
            kv.put("withings_redirect_uri", v.redirectUri.trim())
        }

    var withingsTokens: WithingsTokens?
        get() {
            val access = kv.get("withings_access") ?: return null
            return WithingsTokens(
                access,
                kv.get("withings_refresh").orEmpty(),
                kv.get("withings_expires_at")?.toLongOrNull() ?: 0,
                kv.get("withings_userid").orEmpty(),
            )
        }
        set(v) {
            kv.put("withings_access", v?.accessToken)
            kv.put("withings_refresh", v?.refreshToken)
            kv.put("withings_expires_at", v?.expiresAt?.toString())
            kv.put("withings_userid", v?.userId)
        }

    var garminConsumer: GarminConsumer?
        get() {
            val key = kv.get("garmin_consumer_key") ?: return null
            return GarminConsumer(key, kv.get("garmin_consumer_secret").orEmpty())
        }
        set(v) {
            kv.put("garmin_consumer_key", v?.key)
            kv.put("garmin_consumer_secret", v?.secret)
        }

    var garminOAuth1: GarminOAuth1?
        get() {
            val token = kv.get("garmin_oauth1_token") ?: return null
            return GarminOAuth1(token, kv.get("garmin_oauth1_secret").orEmpty(), kv.get("garmin_mfa_token"))
        }
        set(v) {
            kv.put("garmin_oauth1_token", v?.token)
            kv.put("garmin_oauth1_secret", v?.secret)
            kv.put("garmin_mfa_token", v?.mfaToken)
        }

    var garminOAuth2: GarminOAuth2?
        get() {
            val token = kv.get("garmin_oauth2_access") ?: return null
            return GarminOAuth2(token, kv.get("garmin_oauth2_expires_at")?.toLongOrNull() ?: 0)
        }
        set(v) {
            kv.put("garmin_oauth2_access", v?.accessToken)
            kv.put("garmin_oauth2_expires_at", v?.expiresAt?.toString())
        }

    /** Pituus BMI:n laskemiseen, null = ei BMI:tä. */
    var heightCm: Double?
        get() = kv.get("height_cm")?.toDoubleOrNull()
        set(v) = kv.put("height_cm", v?.toString())

    /** Kuinka monen päivän historia haetaan ensimmäisellä synkronoinnilla. */
    var initialHistoryDays: Int
        get() = kv.get("history_days")?.toIntOrNull() ?: 30
        set(v) = kv.put("history_days", v.toString())

    var autoSync: Boolean
        get() = kv.get("auto_sync") == "true"
        set(v) = kv.put("auto_sync", v.toString())

    /** Withingsin lastupdate-parametri seuraavaa hakua varten (Unix s). */
    var lastUpdate: Long?
        get() = kv.get("last_update")?.toLongOrNull()
        set(v) = kv.put("last_update", v?.toString())

    /** Jo Garminiin lähetettyjen Withings-mittausryhmien tunnisteet. */
    var syncedIds: List<Long>
        get() = kv.get("synced_ids")?.split(",")?.mapNotNull { it.toLongOrNull() } ?: emptyList()
        set(v) = kv.put("synced_ids", v.takeLast(MAX_SYNCED_IDS).joinToString(","))

    var lastResult: String?
        get() = kv.get("last_result")
        set(v) = kv.put("last_result", v)

    fun resetSyncHistory() {
        lastUpdate = null
        kv.put("synced_ids", null)
    }

    fun logoutGarmin() {
        garminOAuth1 = null
        garminOAuth2 = null
    }

    companion object {
        const val DEFAULT_REDIRECT_URI = "https://localhost/weightbridge"
        private const val MAX_SYNCED_IDS = 1000
    }
}
