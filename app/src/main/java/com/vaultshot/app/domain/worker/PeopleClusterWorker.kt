package com.vaultshot.app.domain.worker

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.vaultshot.app.MainActivity
import com.vaultshot.app.R
import com.vaultshot.app.VaultShotApplication
import com.vaultshot.app.domain.people.MediaPipeFaceEmbedder
import com.vaultshot.app.domain.people.PeopleScanEngine
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class PeopleClusterProgress(
    val isRunning: Boolean = false,
    val statusMessage: String = "",
    val scannedCount: Int = 0,
    val totalCount: Int = 0,
    val clusterCount: Int = 0,
    val errorMessage: String? = null
)

/**
 * Background WorkManager wrapper around [PeopleScanEngine] used for periodic and background-index
 * clustering passes. Foreground user scans run directly via [PeopleScanEngine.startForegroundScan]
 * on [Dispatchers.Default] so they never block on WorkManager's queue.
 */
class PeopleClusterWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        MediaIndexWorker.ensureChannel(applicationContext)
        return createForegroundInfo(scanned = 0, total = 0)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.Default) {
        val app = applicationContext as? VaultShotApplication ?: return@withContext Result.failure(
            workDataOf(KEY_ERROR to "IllegalStateException: VaultShotApplication context unavailable")
        )
        val isPeriodic = inputData.getBoolean(KEY_IS_PERIODIC, false)
        val settings = app.container.preferences.settingsFlow.first()

        if (!settings.peopleGroupingEnabled) {
            return@withContext Result.success()
        }

        if (isPeriodic && (!settings.hasCompletedInitialSetup || !settings.autoIndexEnabled)) {
            return@withContext Result.success()
        }

        // If a direct foreground scan is already active, let it finish cleanly without duplicating
        if (PeopleScanEngine.isScanActive) {
            return@withContext Result.success()
        }

        return@withContext try {
            val outcome = PeopleScanEngine.runScanLocked(
                context = applicationContext,
                database = app.container.database,
                preferences = app.container.preferences,
                forceRescanIfEmpty = false,
                isStoppedCheck = { isStopped },
                onStepProgress = { progress ->
                    runCatching {
                        setProgress(
                            workDataOf(
                                KEY_SCANNED to progress.scannedCount,
                                KEY_TOTAL to progress.totalCount,
                                KEY_CLUSTER_COUNT to progress.clusterCount
                            )
                        )
                    }
                }
            )

            if (outcome.isSuccess) {
                Result.success(
                    workDataOf(
                        KEY_SCANNED to outcome.scannedCount,
                        KEY_TOTAL to outcome.totalCount,
                        KEY_CLUSTER_COUNT to outcome.clusterCount
                    )
                )
            } else {
                Result.failure(
                    workDataOf(
                        KEY_ERROR to (outcome.errorMessage ?: "People & Pets scan failed"),
                        KEY_SCANNED to outcome.scannedCount,
                        KEY_TOTAL to outcome.totalCount,
                        KEY_CLUSTER_COUNT to outcome.clusterCount
                    )
                )
            }
        } catch (ce: CancellationException) {
            Log.i(TAG, "Background People & Pets worker cancelled")
            if (isPeriodic) Result.success() else throw ce
        } catch (t: Throwable) {
            val formatted = MediaPipeFaceEmbedder.formatError(t)
            Log.e(TAG, "Background People & Pets worker failed: $formatted", t)
            Result.failure(workDataOf(KEY_ERROR to formatted))
        }
    }

    private fun createForegroundInfo(scanned: Int, total: Int): ForegroundInfo {
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            applicationContext,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelPendingIntent = WorkManager.getInstance(applicationContext)
            .createCancelPendingIntent(id)

        val title = if (total > 0) {
            "Grouping People & Pets ($scanned/$total)"
        } else {
            "Grouping People & Pets..."
        }

        val notification = NotificationCompat.Builder(applicationContext, MediaIndexWorker.CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText("100% on-device face & pet clustering")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(total.coerceAtLeast(0), scanned.coerceAtLeast(0), total <= 0)
            .setContentIntent(contentPendingIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Stop",
                cancelPendingIntent
            )
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val TAG = "PeopleClusterWorker"
        const val UNIQUE_WORK_NAME = "vaultshot_people_pet_clustering"
        const val PERIODIC_WORK_NAME = "vaultshot_people_pet_periodic_clustering"
        private const val NOTIFICATION_ID = 4208

        const val KEY_SCANNED = "people_scanned"
        const val KEY_TOTAL = "people_total"
        const val KEY_CLUSTER_COUNT = "people_cluster_count"
        const val KEY_ERROR = "people_error"
        private const val KEY_IS_PERIODIC = "is_periodic"

        /**
         * Enqueues a background People & Pets clustering pass using [ExistingWorkPolicy.REPLACE]
         * by default so stale/stuck jobs are always cleared cleanly.
         */
        fun enqueueImmediate(context: Context, replaceExisting: Boolean = true) {
            MediaIndexWorker.ensureChannel(context)

            val request = OneTimeWorkRequestBuilder<PeopleClusterWorker>()
                .setConstraints(Constraints.NONE)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setInputData(
                    Data.Builder()
                        .putBoolean(KEY_IS_PERIODIC, false)
                        .build()
                )
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                if (replaceExisting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                request
            )
        }

        fun schedulePeriodic(
            context: Context,
            enabled: Boolean,
            repeatIntervalMinutes: Long = 60L,
            requiresCharging: Boolean = false,
            requiresBatteryNotLow: Boolean = true
        ) {
            val manager = WorkManager.getInstance(context)
            if (!enabled) {
                manager.cancelUniqueWork(PERIODIC_WORK_NAME)
                return
            }

            val constraints = Constraints.Builder()
                .setRequiresCharging(requiresCharging)
                .setRequiresBatteryNotLow(requiresBatteryNotLow)
                .build()

            val interval = repeatIntervalMinutes.coerceAtLeast(15L)
            val request = PeriodicWorkRequestBuilder<PeopleClusterWorker>(
                repeatInterval = interval,
                repeatIntervalTimeUnit = TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .setInputData(
                    Data.Builder()
                        .putBoolean(KEY_IS_PERIODIC, true)
                        .build()
                )
                .build()

            manager.enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        /**
         * Stops any active foreground scan AND cancels immediate WorkManager work.
         */
        fun cancel(context: Context) {
            PeopleScanEngine.stopForegroundScan(clearError = true)
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
        }

        /**
         * Stops any active foreground scan AND cancels BOTH immediate and periodic WorkManager jobs.
         */
        fun cancelAll(context: Context) {
            PeopleScanEngine.stopForegroundScan(clearError = true)
            val wm = WorkManager.getInstance(context)
            wm.cancelUniqueWork(UNIQUE_WORK_NAME)
            wm.cancelUniqueWork(PERIODIC_WORK_NAME)
        }

        /**
         * Exposes [PeopleScanEngine.progress] directly — never blocks or hangs on WorkManager's
         * `ENQUEUED` queue state.
         */
        fun observeProgress(@Suppress("UNUSED_PARAMETER") context: Context): Flow<PeopleClusterProgress> =
            PeopleScanEngine.progress
    }
}
