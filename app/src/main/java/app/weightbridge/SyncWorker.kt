package app.weightbridge

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.weightbridge.core.AuthException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Taustasynkronointi WorkManagerilla. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val settings = AppGraph.settings(applicationContext)
        if (!HealthConnectSource.isAvailable(applicationContext)) return@withContext Result.success()
        val granted = runCatching { HealthConnectSource.grantedPermissions(applicationContext) }.getOrDefault(emptySet())
        if (!granted.containsAll(HealthConnectSource.READ_PERMISSIONS) || settings.garminOAuth1 == null) {
            return@withContext Result.success()
        }
        if (HealthConnectSource.BACKGROUND_PERMISSION !in granted) {
            // Puhelin ei salli lukemista taustalla: synkronointi tehdään kun sovellus avataan.
            return@withContext Result.success()
        }
        try {
            AppGraph.engine(applicationContext).run { Log.i(TAG, it) }
            Result.success()
        } catch (e: AuthException) {
            settings.lastResult = "Garmin-kirjautuminen vanhentui, kirjaudu uudelleen"
            Result.failure()
        } catch (e: IOException) {
            Log.w(TAG, "Synkronointi epäonnistui", e)
            Result.retry()
        } catch (e: Exception) {
            Log.w(TAG, "Synkronointi epäonnistui", e)
            settings.lastResult = "Virhe: ${e.message}"
            Result.failure()
        }
    }

    companion object { private const val TAG = "WeightBridge" }
}
