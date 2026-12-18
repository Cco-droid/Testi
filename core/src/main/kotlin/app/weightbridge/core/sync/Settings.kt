package app.weightbridge.core.sync

import app.weightbridge.core.garmin.GarminConsumer
import app.weightbridge.core.garmin.GarminOAuth1
import app.weightbridge.core.garmin.GarminOAuth2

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

    /** Kuinka monen päivän historia haetaan ensimmäisellä synkronoinnilla. */
    var initialHistoryDays: Int
        get() = kv.get("history_days")?.toIntOrNull() ?: 30
        set(v) = kv.put("history_days", v.toString())

    /** Oletuksena päällä. */
    var autoSync: Boolean
        get() = kv.get("auto_sync") != "false"
        set(v) = kv.put("auto_sync", v.toString())

    /** Edellisen onnistuneen synkronoinnin aika (Unix s). */
    var lastSyncTime: Long?
        get() = kv.get("last_sync_time")?.toLongOrNull()
        set(v) = kv.put("last_sync_time", v?.toString())

    /** Jo Garminiin lähetettyjen mittausten tunnisteet. */
    var syncedIds: List<String>
        get() = kv.get("synced_ids")?.split("\n")?.filter { it.isNotBlank() } ?: emptyList()
        set(v) = kv.put("synced_ids", v.takeLast(MAX_SYNCED_IDS).joinToString("\n"))

    /** Tiedostosta tuotujen ja Garminiin lähetettyjen punnitusten ajat (Unix s). */
    var importedTimestamps: Set<Long>
        get() = kv.get("imported_ts")?.split(",")?.mapNotNull { it.toLongOrNull() }?.toSet() ?: emptySet()
        set(v) = kv.put("imported_ts", v.sorted().joinToString(","))

    var lastResult: String?
        get() = kv.get("last_result")
        set(v) = kv.put("last_result", v)

    fun resetSyncHistory() {
        lastSyncTime = null
        kv.put("synced_ids", null)
    }

    fun logoutGarmin() {
        garminOAuth1 = null
        garminOAuth2 = null
    }

    companion object {
        private const val MAX_SYNCED_IDS = 1000
    }
}
