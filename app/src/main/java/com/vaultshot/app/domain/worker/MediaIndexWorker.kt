package com.vaultshot.app.domain.worker

import android.app.NotificationChannel
import android.app.NotificationManager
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
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.vaultshot.app.MainActivity
import com.vaultshot.app.R
import com.vaultshot.app.VaultShotApplication
import com.vaultshot.app.data.repository.IndexingProgress
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

data class BackgroundScanSnapshot(
    val workId: String? = null,
    val state: WorkInfo.State? = null,
    val indexedCount: Int = 0
)

/**
 * Single unique WorkManager foreground worker responsible for all fast bulk media indexing
 * (both user-triggered manual scans and scheduled periodic background scans).
 *
 * Strictly uses fast on-device ML Kit (OCR, Image Labeling, Barcode/QR), 64-bit dHash, and
 * lightweight local regex/heuristics. Never loads or runs LiteRT-LM during bulk indexing.
 */
class MediaIndexWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as? VaultShotApplication ?: return@withContext Result.failure()
        val isPeriodic = inputData.getBoolean(KEY_IS_PERIODIC, false)
        val settings = app.container.preferences.settingsFlow.first()

        if (isPeriodic && (!settings.hasCompletedInitialSetup || !settings.autoIndexEnabled)) {
            return@withContext Result.success()
        }

        cancelRequested = false
        ensureChannel(applicationContext)

        val initialLabel = "Scanning media library…"
        setProgress(
            workDataOf(
                KEY_CURRENT to 0,
                KEY_TOTAL to 0,
                KEY_LABEL to initialLabel
            )
        )
        runCatching {
            setForeground(createForegroundInfo(current = 0, total = 0, label = initialLabel))
        }.onFailure { err ->
            Log.d(TAG, "Foreground promotion skipped (likely background start restriction): ${err.message}")
        }

        val repo = app.container.repository
        var lastNotificationUpdateMs = 0L

        return@withContext try {
            val indexedCount = repo.scanAndIndexDeviceMediaFast(
                isCancelled = { isStopped || cancelRequested },
                onProgress = { current, total, label ->
                    setProgress(
                        workDataOf(
                            KEY_CURRENT to current,
                            KEY_TOTAL to total,
                            KEY_LABEL to label
                        )
                    )
                    val now = System.currentTimeMillis()
                    val shouldUpdateNotification =
                        current == 0 ||
                            (total > 0 && current >= total) ||
                            (now - lastNotificationUpdateMs >= NOTIFICATION_THROTTLE_MS)
                    if (shouldUpdateNotification) {
                        lastNotificationUpdateMs = now
                        runCatching {
                            setForeground(createForegroundInfo(current, total, label))
                        }
                    }
                }
            )
            repo.applyExpiredHandlingPolicy()
            if (app.container.preferences.settingsFlow.first().peopleGroupingEnabled) {
                PeopleClusterWorker.enqueueImmediate(applicationContext)
            }
            Result.success(
                workDataOf(
                    KEY_CURRENT to indexedCount,
                    KEY_TOTAL to indexedCount,
                    KEY_INDEXED_COUNT to indexedCount
                )
            )
        } catch (ce: CancellationException) {
            Log.i(TAG, "Media indexing stopped/cancelled by user")
            if (isPeriodic) {
                // Keep future periodic schedule intact when user stops an active periodic pass
                Result.success(workDataOf(KEY_INDEXED_COUNT to 0))
            } else {
                throw ce
            }
        } catch (e: Exception) {
            Log.w(TAG, "Media indexing encountered an error: ${e.message}", e)
            Result.retry()
        }
    }

    private fun createForegroundInfo(
        current: Int,
        total: Int,
        label: String
    ): ForegroundInfo {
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
            "Indexing VaultShot: $current / $total"
        } else {
            "Indexing VaultShot…"
        }
        val subtitle = label.ifBlank { "Fast on-device OCR & visual indexing" }

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(total.coerceAtLeast(0), current.coerceAtLeast(0), total <= 0)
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
        private const val TAG = "MediaIndexWorker"
        const val CHANNEL_ID = "vaultshot_media_indexing"
        const val UNIQUE_WORK_NAME = "vaultshot_media_index"
        const val PERIODIC_WORK_NAME = "vaultshot_periodic_index"
        private const val NOTIFICATION_ID = 4201
        private const val NOTIFICATION_THROTTLE_MS = 350L

        const val KEY_CURRENT = "current"
        const val KEY_TOTAL = "total"
        const val KEY_LABEL = "label"
        const val KEY_INDEXED_COUNT = "indexed_count"
        private const val KEY_IS_PERIODIC = "is_periodic"

        @Volatile
        private var cancelRequested: Boolean = false

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.indexing_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.indexing_channel_desc)
                    setShowBadge(false)
                }
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.createNotificationChannel(channel)
            }
        }

        /**
         * Enqueues a single unique immediate background indexing job with ExistingWorkPolicy.KEEP
         * by default so it continues running across app switches and never duplicates.
         * Pass [replaceExisting] = true when toggling media sources (e.g. All Pictures) so a fresh
         * scan starts immediately with the updated settings.
         */
        fun enqueueImmediate(context: Context, replaceExisting: Boolean = false) {
            ensureChannel(context)
            cancelRequested = false
            val request = OneTimeWorkRequestBuilder<MediaIndexWorker>()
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

            ensureChannel(context)
            val constraints = Constraints.Builder()
                .setRequiresCharging(requiresCharging)
                .setRequiresBatteryNotLow(requiresBatteryNotLow)
                .build()

            val interval = repeatIntervalMinutes.coerceAtLeast(15L)
            val request = PeriodicWorkRequestBuilder<MediaIndexWorker>(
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

        fun cancelIndexing(context: Context) {
            cancelRequested = true
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
        }

        /**
         * Observes WorkManager directly so UI progress stays live and accurate even after
         * switching apps or relaunching VaultShot.
         */
        fun observeIndexingProgress(context: Context): Flow<IndexingProgress> {
            val wm = WorkManager.getInstance(context)
            val immediateFlow = wm.getWorkInfosForUniqueWorkFlow(UNIQUE_WORK_NAME)
            val periodicFlow = wm.getWorkInfosForUniqueWorkFlow(PERIODIC_WORK_NAME)

            return combine(immediateFlow, periodicFlow) { immediateInfos, periodicInfos ->
                val activeImmediate = immediateInfos.firstOrNull {
                    it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED
                }
                val activePeriodic = periodicInfos.firstOrNull {
                    it.state == WorkInfo.State.RUNNING
                }
                val active = activeImmediate ?: activePeriodic
                if (active == null) {
                    IndexingProgress(isRunning = false)
                } else {
                    val current = active.progress.getInt(KEY_CURRENT, 0)
                    val total = active.progress.getInt(KEY_TOTAL, 0)
                    val rawLabel = active.progress.getString(KEY_LABEL).orEmpty()
                    val label = when {
                        rawLabel.isNotBlank() -> rawLabel
                        active.state == WorkInfo.State.ENQUEUED -> "Starting background scan…"
                        total > 0 -> "Indexing VaultShot: $current / $total"
                        else -> "Scanning media library…"
                    }
                    IndexingProgress(
                        isRunning = true,
                        label = label,
                        processed = current,
                        total = total
                    )
                }
            }
        }

        /**
         * Observes state transitions of the unique immediate scan so ViewModels can emit a
         * completion toast/snackbar once finished.
         */
        fun observeImmediateScanSnapshot(context: Context): Flow<BackgroundScanSnapshot> {
            return WorkManager.getInstance(context)
                .getWorkInfosForUniqueWorkFlow(UNIQUE_WORK_NAME)
                .map { infos ->
                    val info = infos.firstOrNull()
                    if (info == null) {
                        BackgroundScanSnapshot()
                    } else {
                        BackgroundScanSnapshot(
                            workId = info.id.toString(),
                            state = info.state,
                            indexedCount = info.outputData.getInt(KEY_INDEXED_COUNT, 0)
                        )
                    }
                }
        }
    }
}
