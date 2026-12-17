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
        try {
            AppGraph.engine(applicationContext).run { Log.i(TAG, it) }
            Result.success()
        } catch (e: AuthException) {
            settings.lastResult = "Virhe: ${e.message}"
            Result.failure()
        } catch (e: IOException) {
            Log.w(TAG, "Synkronointi epäonnistui", e)
            settings.lastResult = "Verkkovirhe: ${e.message}"
            Result.retry()
        } catch (e: Exception) {
            settings.lastResult = "Virhe: ${e.message}"
            Result.failure()
        }
    }

    companion object { private const val TAG = "WeightBridge" }
}
