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
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.vaultshot.app.MainActivity
import com.vaultshot.app.R
import com.vaultshot.app.VaultShotApplication
import com.vaultshot.app.data.preferences.CloudBackupFrequency
import com.vaultshot.app.data.preferences.CloudBackupProviderType
import com.vaultshot.app.domain.backup.BackupMediaCompressor
import com.vaultshot.app.domain.backup.CloudBackupProviderFactory
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class CloudBackupWorkStatus(
    val workId: String? = null,
    val workState: WorkInfo.State? = null,
    val isRunning: Boolean = false,
    val processedCount: Int = 0,
    val totalCount: Int = 0,
    val uploadedCount: Int = 0,
    val skippedCount: Int = 0,
    val statusMessage: String = "",
    val errorMessage: String? = null
)

object CloudBackupManager {

    const val CHANNEL_ID = "vaultshot_cloud_backup"
    const val MANUAL_WORK_NAME = "vaultshot_cloud_backup_manual"
    const val PERIODIC_WORK_NAME = "vaultshot_cloud_backup_periodic"
    const val TAG_WORK = "vaultshot_cloud_backup"

    const val KEY_PROCESSED_COUNT = "processed_count"
    const val KEY_TOTAL_COUNT = "total_count"
    const val KEY_UPLOADED_COUNT = "uploaded_count"
    const val KEY_SKIPPED_COUNT = "skipped_count"
    const val KEY_STATUS_MESSAGE = "status_message"
    const val KEY_ERROR = "error"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.cloud_backup_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.cloud_backup_channel_desc)
                setShowBadge(false)
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    fun startManualBackup(
        context: Context,
        provider: CloudBackupProviderType
    ) {
        ensureChannel(context)
        val networkType = if (provider == CloudBackupProviderType.LOCAL_FOLDER) {
            NetworkType.NOT_REQUIRED
        } else {
            NetworkType.CONNECTED
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(networkType)
            .build()
        val request = OneTimeWorkRequestBuilder<CloudBackupWorker>()
            .setConstraints(constraints)
            .addTag(TAG_WORK)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            MANUAL_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun schedulePeriodic(
        context: Context,
        enabled: Boolean,
        provider: CloudBackupProviderType,
        frequency: CloudBackupFrequency,
        wifiOnly: Boolean,
        chargingOnly: Boolean
    ) {
        val workManager = WorkManager.getInstance(context)
        if (!enabled || frequency == CloudBackupFrequency.OFF || frequency.minutes <= 0L) {
            workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
            return
        }

        ensureChannel(context)
        val networkType = when {
            wifiOnly -> NetworkType.UNMETERED
            provider == CloudBackupProviderType.LOCAL_FOLDER -> NetworkType.NOT_REQUIRED
            else -> NetworkType.CONNECTED
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(networkType)
            .setRequiresCharging(chargingOnly)
            .build()

        val request = PeriodicWorkRequestBuilder<CloudBackupWorker>(
            frequency.minutes,
            TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .addTag(TAG_WORK)
            .build()

        workManager.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    fun cancelBackup(context: Context) {
        val workManager = WorkManager.getInstance(context)
        workManager.cancelUniqueWork(MANUAL_WORK_NAME)
        workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
    }

    fun observeStatus(context: Context): Flow<CloudBackupWorkStatus> {
        val wm = WorkManager.getInstance(context)
        return combine(
            wm.getWorkInfosForUniqueWorkFlow(MANUAL_WORK_NAME),
            wm.getWorkInfosForUniqueWorkFlow(PERIODIC_WORK_NAME)
        ) { manualInfos, periodicInfos ->
            val active = manualInfos.firstOrNull {
                it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED
            } ?: periodicInfos.firstOrNull {
                it.state == WorkInfo.State.RUNNING
            }

            if (active != null) {
                val processed = active.progress.getInt(KEY_PROCESSED_COUNT, 0)
                val total = active.progress.getInt(KEY_TOTAL_COUNT, 0)
                val uploaded = active.progress.getInt(KEY_UPLOADED_COUNT, 0)
                val skipped = active.progress.getInt(KEY_SKIPPED_COUNT, 0)
                val msg = active.progress.getString(KEY_STATUS_MESSAGE)
                    ?: if (total > 0) {
                        "Backing up $processed / $total items"
                    } else if (active.state == WorkInfo.State.ENQUEUED) {
                        "Waiting to start backup…"
                    } else {
                        "Preparing backup…"
                    }
                CloudBackupWorkStatus(
                    workId = active.id.toString(),
                    workState = active.state,
                    isRunning = true,
                    processedCount = processed,
                    totalCount = total,
                    uploadedCount = uploaded,
                    skippedCount = skipped,
                    statusMessage = msg
                )
            } else {
                val latestManual = manualInfos.firstOrNull()
                val latestPeriodic = periodicInfos.firstOrNull()
                val latest = latestManual ?: latestPeriodic
                if (latest == null) {
                    CloudBackupWorkStatus()
                } else {
                    val err = if (latest.state == WorkInfo.State.FAILED) {
                        latest.outputData.getString(KEY_ERROR) ?: "Cloud backup failed"
                    } else {
                        null
                    }
                    CloudBackupWorkStatus(
                        workId = latest.id.toString(),
                        workState = latest.state,
                        isRunning = false,
                        processedCount = latest.outputData.getInt(KEY_PROCESSED_COUNT, 0),
                        totalCount = latest.outputData.getInt(KEY_TOTAL_COUNT, 0),
                        uploadedCount = latest.outputData.getInt(KEY_UPLOADED_COUNT, 0),
                        skippedCount = latest.outputData.getInt(KEY_SKIPPED_COUNT, 0),
                        statusMessage = latest.outputData.getString(KEY_STATUS_MESSAGE).orEmpty(),
                        errorMessage = err
                    )
                }
            }
        }
    }

    fun formatRemotePath(capturedAtMillis: Long, fileName: String): String {
        val safeMillis = capturedAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
        val yearMonth = Instant.ofEpochMilli(safeMillis)
            .atZone(ZoneId.systemDefault())
            .format(YEAR_MONTH_FORMATTER)
        return "VaultShot/$yearMonth/$fileName"
    }

    private val YEAR_MONTH_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy/MM", Locale.US)
}

class CloudBackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        CloudBackupManager.ensureChannel(applicationContext)
        val app = applicationContext as VaultShotApplication
        val container = app.container
        val dao = container.database.screenshotDao()
        val preferences = container.preferences
        val settings = preferences.settingsFlow.first()

        if (!settings.cloudBackupConnected) {
            val msg = "No backup destination configured"
            return@withContext Result.failure(
                workDataOf(CloudBackupManager.KEY_ERROR to msg)
            )
        }

        val provider = CloudBackupProviderFactory.create(
            context = applicationContext,
            providerType = settings.cloudBackupProvider,
            credentialStore = container.cloudBackupCredentialStore,
            googleDriveOAuthManager = container.googleDriveOAuthManager
        )

        val pendingItems = dao.getPendingBackupItemsOnce(
            includeVideos = settings.cloudBackupIncludeVideos,
            excludeLockbox = settings.cloudBackupExcludeLockbox
        )

        if (pendingItems.isEmpty()) {
            val msg = "All eligible items are already backed up"
            return@withContext Result.success(
                workDataOf(
                    CloudBackupManager.KEY_PROCESSED_COUNT to 0,
                    CloudBackupManager.KEY_TOTAL_COUNT to 0,
                    CloudBackupManager.KEY_UPLOADED_COUNT to 0,
                    CloudBackupManager.KEY_SKIPPED_COUNT to 0,
                    CloudBackupManager.KEY_STATUS_MESSAGE to msg
                )
            )
        }

        val totalCount = pendingItems.size
        var processedCount = 0
        var uploadedCount = 0
        var skippedCount = 0
        val compressor = container.backupMediaCompressor

        publishProgress(
            processed = 0,
            total = totalCount,
            uploaded = 0,
            skipped = 0,
            message = "Backing up 0 / $totalCount items"
        )

        try {
            for (entity in pendingItems) {
                if (isStopped) throw CancellationException("Backup cancelled")

                publishProgress(
                    processed = processedCount,
                    total = totalCount,
                    uploaded = uploadedCount,
                    skipped = skippedCount,
                    message = "Backing up ${processedCount + 1} / $totalCount items"
                )

                val candidateNames = compressor.candidateRemoteFileNames(
                    entity = entity,
                    quality = settings.cloudBackupQuality
                )
                var alreadyRemote = false
                for (candidateName in candidateNames) {
                    val candidatePath = CloudBackupManager.formatRemotePath(
                        capturedAtMillis = entity.capturedAtMillis,
                        fileName = candidateName
                    )
                    val existsResult = provider.exists(candidatePath)
                    if (existsResult.getOrNull() == true) {
                        alreadyRemote = true
                        break
                    }
                }

                if (alreadyRemote) {
                    val now = System.currentTimeMillis()
                    dao.markBackedUp(entity.id, now)
                    skippedCount++
                    processedCount++
                    publishProgress(
                        processed = processedCount,
                        total = totalCount,
                        uploaded = uploadedCount,
                        skipped = skippedCount,
                        message = "Backing up $processedCount / $totalCount items"
                    )
                    continue
                }

                val prepared = try {
                    compressor.prepareForUpload(
                        entity = entity,
                        quality = settings.cloudBackupQuality
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    Log.w(TAG, "Skipping unreadable media id=${entity.id}: ${e.message}")
                    skippedCount++
                    processedCount++
                    continue
                }

                try {
                    val remotePath = CloudBackupManager.formatRemotePath(
                        capturedAtMillis = entity.capturedAtMillis,
                        fileName = prepared.remoteFileName
                    )
                    val uploadResult = provider.uploadFile(
                        localFile = prepared.file,
                        remotePath = remotePath,
                        mimeType = prepared.mimeType
                    )
                    uploadResult.getOrThrow()

                    val now = System.currentTimeMillis()
                    dao.markBackedUp(entity.id, now)
                    preferences.setLastCloudBackupMillis(now)
                    uploadedCount++
                } finally {
                    prepared.cleanup()
                }

                processedCount++
                publishProgress(
                    processed = processedCount,
                    total = totalCount,
                    uploaded = uploadedCount,
                    skipped = skippedCount,
                    message = "Backing up $processedCount / $totalCount items"
                )
            }

            val summary = buildString {
                append("Backed up $uploadedCount item")
                if (uploadedCount != 1) append("s")
                if (skippedCount > 0) {
                    append(" ($skippedCount already on cloud)")
                }
            }

            Result.success(
                workDataOf(
                    CloudBackupManager.KEY_PROCESSED_COUNT to processedCount,
                    CloudBackupManager.KEY_TOTAL_COUNT to totalCount,
                    CloudBackupManager.KEY_UPLOADED_COUNT to uploadedCount,
                    CloudBackupManager.KEY_SKIPPED_COUNT to skippedCount,
                    CloudBackupManager.KEY_STATUS_MESSAGE to summary
                )
            )
        } catch (ce: CancellationException) {
            compressor.cleanupStaleTempFiles()
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Cloud backup stopped with error", e)
            val errMsg = e.message?.takeIf { it.isNotBlank() } ?: "Cloud backup failed"
            Result.failure(
                workDataOf(
                    CloudBackupManager.KEY_PROCESSED_COUNT to processedCount,
                    CloudBackupManager.KEY_TOTAL_COUNT to totalCount,
                    CloudBackupManager.KEY_UPLOADED_COUNT to uploadedCount,
                    CloudBackupManager.KEY_SKIPPED_COUNT to skippedCount,
                    CloudBackupManager.KEY_ERROR to errMsg,
                    CloudBackupManager.KEY_STATUS_MESSAGE to "Backup paused: $errMsg"
                )
            )
        }
    }

    private suspend fun publishProgress(
        processed: Int,
        total: Int,
        uploaded: Int,
        skipped: Int,
        message: String
    ) {
        try {
            setProgress(
                Data.Builder()
                    .putInt(CloudBackupManager.KEY_PROCESSED_COUNT, processed)
                    .putInt(CloudBackupManager.KEY_TOTAL_COUNT, total)
                    .putInt(CloudBackupManager.KEY_UPLOADED_COUNT, uploaded)
                    .putInt(CloudBackupManager.KEY_SKIPPED_COUNT, skipped)
                    .putString(CloudBackupManager.KEY_STATUS_MESSAGE, message)
                    .build()
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.w(TAG, "setProgress skipped: ${e.message}")
        }

        try {
            setForeground(createForegroundInfo(processed, total, message))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "setForeground skipped; continuing in background: ${t.message}")
        }
    }

    private fun createForegroundInfo(processed: Int, total: Int, message: String): ForegroundInfo {
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            applicationContext,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelPending = WorkManager.getInstance(applicationContext)
            .createCancelPendingIntent(id)

        val notification = NotificationCompat.Builder(
            applicationContext,
            CloudBackupManager.CHANNEL_ID
        )
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(applicationContext.getString(R.string.cloud_backup_channel_name))
            .setContentText(message)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(total.coerceAtLeast(1), processed.coerceIn(0, total.coerceAtLeast(1)), total <= 0)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPending)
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
        private const val TAG = "CloudBackupWorker"
        private const val NOTIFICATION_ID = 4401
    }
}
