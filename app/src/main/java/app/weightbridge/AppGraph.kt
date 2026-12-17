package app.weightbridge

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.weightbridge.core.garmin.GarminClient
import app.weightbridge.core.sync.KeyValueStore
import app.weightbridge.core.sync.Settings
import app.weightbridge.core.sync.SyncEngine
import app.weightbridge.core.withings.WithingsClient
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Tallentaa asetukset sovelluksen yksityisiin SharedPreferences-tiedostoihin. */
class PrefsStore(context: Context) : KeyValueStore {
    private val prefs = context.applicationContext.getSharedPreferences("weightbridge", Context.MODE_PRIVATE)
    override fun get(key: String): String? = prefs.getString(key, null)
    override fun put(key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }
}

object AppGraph {
    private const val WORK_NAME = "withings-garmin-sync"

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }
    val withings by lazy { WithingsClient(http) }
    val garmin by lazy { GarminClient(http) }

    fun settings(context: Context) = Settings(PrefsStore(context))

    fun engine(context: Context) = SyncEngine(settings(context), withings, garmin)

    fun applySchedule(context: Context) {
        val wm = WorkManager.getInstance(context)
        if (settings(context).autoSync) {
            val request = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        } else {
            wm.cancelUniqueWork(WORK_NAME)
        }
    }
}
