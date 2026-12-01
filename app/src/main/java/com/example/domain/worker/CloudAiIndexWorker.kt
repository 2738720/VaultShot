package com.example.domain.worker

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
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.MainActivity
import com.example.R
import com.example.VaultShotApplication
import com.example.domain.ai.CloudAiBatchItemInput
import com.example.domain.ai.CloudAiClient
import com.example.domain.ai.CloudAiRateLimitException
import com.example.domain.ai.toCloudAiConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

data class CloudAiIndexStatus(
    val workId: String? = null,
    val workState: WorkInfo.State? = null,
    val isRunning: Boolean = false,
    val indexedCount: Int = 0,
    val totalCount: Int = 0,
    val statusMessage: String = "",
    val rateLimitPaused: Boolean = false,
    val errorMessage: String? = null
)

object CloudAiIndexManager {

    const val CHANNEL_ID = "vaultshot_cloud_ai_indexing"
    const val WORK_NAME = "vaultshot_cloud_ai_batch_index"
    const val TAG_WORK = "vaultshot_cloud_ai_index"

    const val KEY_INDEXED_COUNT = "indexed_count"
    const val KEY_TOTAL_COUNT = "total_count"
    const val KEY_STATUS_MESSAGE = "status_message"
    const val KEY_RATE_LIMIT_PAUSED = "rate_limit_paused"
    const val KEY_ERROR = "error"
    const val KEY_ERROR_MESSAGE = "error_message"

    const val RATE_LIMIT_MESSAGE = "Daily free limit reached — tap Resume tomorrow"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Smart AI Indexing",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows progress while VaultShot indexes your gallery with your configured AI provider."
                setShowBadge(false)
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    fun start(context: Context) {
        ensureChannel(context)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<CloudAiIndexWorker>()
            .setConstraints(constraints)
            .addTag(TAG_WORK)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    fun observeStatus(context: Context): Flow<CloudAiIndexStatus> {
        return WorkManager.getInstance(context)
            .getWorkInfosForUniqueWorkFlow(WORK_NAME)
            .map { infos ->
                val active = infos.firstOrNull {
                    it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED
                }
                if (active != null) {
                    val indexed = active.progress.getInt(KEY_INDEXED_COUNT, 0)
                    val total = active.progress.getInt(KEY_TOTAL_COUNT, 0)
                    val msg = active.progress.getString(KEY_STATUS_MESSAGE)
                        ?: if (active.state == WorkInfo.State.ENQUEUED) {
                            "Waiting for connection…"
                        } else {
                            "Indexing photos with AI…"
                        }
                    CloudAiIndexStatus(
                        workId = active.id.toString(),
                        workState = active.state,
                        isRunning = true,
                        indexedCount = indexed,
                        totalCount = total,
                        statusMessage = msg
                    )
                } else {
                    val latest = infos.firstOrNull()
                    if (latest == null) {
                        CloudAiIndexStatus()
                    } else {
                        val rateLimited = latest.outputData.getBoolean(KEY_RATE_LIMIT_PAUSED, false)
                        val msg = latest.outputData.getString(KEY_STATUS_MESSAGE).orEmpty()
                        val err = if (latest.state == WorkInfo.State.FAILED) {
                            latest.outputData.getString(KEY_ERROR)
                                ?: latest.outputData.getString(KEY_ERROR_MESSAGE)
                                ?: "Smart AI Indexing failed."
                        } else {
                            null
                        }
                        CloudAiIndexStatus(
                            workId = latest.id.toString(),
                            workState = latest.state,
                            isRunning = false,
                            indexedCount = latest.outputData.getInt(KEY_INDEXED_COUNT, 0),
                            totalCount = latest.outputData.getInt(KEY_TOTAL_COUNT, 0),
                            statusMessage = msg,
                            rateLimitPaused = rateLimited,
                            errorMessage = err
                        )
                    }
                }
            }
    }
}

class CloudAiIndexWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        CloudAiIndexManager.ensureChannel(applicationContext)
        return createForegroundInfo(0, 0, "Starting Smart AI Indexing…")
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        var currentIndexed = 0
        var totalActive = 0
        try {
            val app = applicationContext as? VaultShotApplication
                ?: return@withContext Result.failure(
                    workDataOf(CloudAiIndexManager.KEY_ERROR to "Application context unavailable.")
                )
            val repo = app.container.repository
            val dao = app.container.database.screenshotDao()
            val cloudAiClient = app.container.cloudAiClient

            CloudAiIndexManager.ensureChannel(applicationContext)

            val settings = app.container.preferences.settingsFlow.first()
            val config = settings.toCloudAiConfig()
            if (!config.isConfigured) {
                return@withContext Result.failure(
                    workDataOf(CloudAiIndexManager.KEY_ERROR to "Cloud AI API key is not configured.")
                )
            }
            if (!settings.smartAiIndexingEnabled) {
                return@withContext Result.success(
                    Data.Builder()
                        .putString(CloudAiIndexManager.KEY_STATUS_MESSAGE, "Smart AI Indexing is turned off.")
                        .build()
                )
            }

            totalActive = dao.observeActiveCount().first()
            currentIndexed = dao.observeAiIndexedCount().first()

            publishProgress(
                indexed = currentIndexed,
                total = totalActive,
                message = "Starting Smart AI Indexing…"
            )

            while (!isStopped) {
                val liveSettings = app.container.preferences.settingsFlow.first()
                if (!liveSettings.smartAiIndexingEnabled || !liveSettings.isCloudAiConfigured) {
                    return@withContext Result.success(
                        Data.Builder()
                            .putInt(CloudAiIndexManager.KEY_INDEXED_COUNT, currentIndexed)
                            .putInt(CloudAiIndexManager.KEY_TOTAL_COUNT, totalActive)
                            .putString(CloudAiIndexManager.KEY_STATUS_MESSAGE, "Paused")
                            .build()
                    )
                }

                val batch = dao.getUnindexedActiveBatch(BATCH_SIZE)
                if (batch.isEmpty()) {
                    break
                }

                publishProgress(
                    indexed = currentIndexed,
                    total = totalActive,
                    message = "AI Indexed: $currentIndexed / $totalActive • Analyzing next ${batch.size}…"
                )

                val inputs = batch.mapIndexed { idx, entity ->
                    val jpeg = CloudAiClient.encodeCompressedJpeg(
                        context = applicationContext,
                        uriString = entity.previewUri,
                        maxDimensionPx = BATCH_MAX_THUMBNAIL_PX,
                        quality = 72
                    )
                    CloudAiBatchItemInput(
                        index = idx,
                        entityId = entity.id,
                        displayName = entity.displayName,
                        ocrSnippet = entity.ocrText.take(600),
                        jpegBytes = jpeg
                    )
                }

                val batchResult = executeWithRateLimitBackoff(
                    cloudAiClient = cloudAiClient,
                    config = liveSettings.toCloudAiConfig(),
                    inputs = inputs,
                    currentIndexed = currentIndexed,
                    totalActive = totalActive
                )

                if (batchResult == null) {
                    // Graceful pause on persistent 429 rate limit
                    return@withContext Result.success(
                        Data.Builder()
                            .putInt(CloudAiIndexManager.KEY_INDEXED_COUNT, currentIndexed)
                            .putInt(CloudAiIndexManager.KEY_TOTAL_COUNT, totalActive)
                            .putBoolean(CloudAiIndexManager.KEY_RATE_LIMIT_PAUSED, true)
                            .putString(
                                CloudAiIndexManager.KEY_STATUS_MESSAGE,
                                CloudAiIndexManager.RATE_LIMIT_MESSAGE
                            )
                            .build()
                    )
                }

                val results = batchResult.getOrElse { error ->
                    val errText = error.message?.takeIf { it.isNotBlank() } ?: error::class.java.simpleName
                    Log.w(TAG, "Cloud AI batch failed: $errText", error)
                    return@withContext Result.failure(
                        workDataOf(
                            CloudAiIndexManager.KEY_ERROR to errText,
                            CloudAiIndexManager.KEY_INDEXED_COUNT to currentIndexed,
                            CloudAiIndexManager.KEY_TOTAL_COUNT to totalActive
                        )
                    )
                }

                repo.applyCloudAiBatchResults(batch, results)
                currentIndexed = dao.observeAiIndexedCount().first()
                publishProgress(
                    indexed = currentIndexed,
                    total = totalActive,
                    message = "AI Indexed: $currentIndexed / $totalActive"
                )

                // Gentle spacing between batches to stay well within free-tier RPM limits
                delay(1_200L)
            }

            Result.success(
                Data.Builder()
                    .putInt(CloudAiIndexManager.KEY_INDEXED_COUNT, currentIndexed)
                    .putInt(CloudAiIndexManager.KEY_TOTAL_COUNT, totalActive)
                    .putString(
                        CloudAiIndexManager.KEY_STATUS_MESSAGE,
                        "All $currentIndexed photos indexed with AI"
                    )
                    .build()
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val errText = e.message?.takeIf { it.isNotBlank() } ?: e::class.java.simpleName
            Log.w(TAG, "CloudAiIndexWorker failed: $errText", e)
            Result.failure(
                workDataOf(
                    CloudAiIndexManager.KEY_ERROR to errText,
                    CloudAiIndexManager.KEY_INDEXED_COUNT to currentIndexed,
                    CloudAiIndexManager.KEY_TOTAL_COUNT to totalActive
                )
            )
        }
    }

    /**
     * Returns null when HTTP 429 persists after both backoff retries (15s, then 30s)
     * so the worker pauses gracefully without crashing.
     */
    private suspend fun executeWithRateLimitBackoff(
        cloudAiClient: CloudAiClient,
        config: com.example.domain.ai.CloudAiConfig,
        inputs: List<CloudAiBatchItemInput>,
        currentIndexed: Int,
        totalActive: Int
    ): kotlin.Result<List<com.example.domain.ai.CloudAiBatchItemResult>>? {
        val retryDelaysMs = longArrayOf(15_000L, 30_000L)
        var attempt = 0
        while (true) {
            if (isStopped) throw CancellationException("Cancelled by user")
            val result = cloudAiClient.indexImageBatch(config, inputs)
            val exception = result.exceptionOrNull()
            if (exception !is CloudAiRateLimitException) {
                return result
            }
            if (attempt >= retryDelaysMs.size) {
                Log.i(TAG, "Rate limit persisted after ${retryDelaysMs.size} retries; pausing gracefully.")
                return null
            }
            val waitMs = retryDelaysMs[attempt]
            attempt++
            val waitSec = (waitMs / 1000L).toInt()
            publishProgress(
                indexed = currentIndexed,
                total = totalActive,
                message = "Rate limit hit — waiting ${waitSec}s before retry $attempt/${retryDelaysMs.size}…"
            )
            delay(waitMs)
        }
    }

    private suspend fun publishProgress(indexed: Int, total: Int, message: String) {
        try {
            setProgress(
                Data.Builder()
                    .putInt(CloudAiIndexManager.KEY_INDEXED_COUNT, indexed)
                    .putInt(CloudAiIndexManager.KEY_TOTAL_COUNT, total)
                    .putString(CloudAiIndexManager.KEY_STATUS_MESSAGE, message)
                    .build()
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.w(TAG, "setProgress skipped: ${e.message}")
        }
        try {
            setForeground(createForegroundInfo(indexed, total, message))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            // If POST_NOTIFICATIONS is denied or OS restricts FGS promotion, keep running in background
            Log.w(TAG, "setForeground skipped; continuing in background: ${t.message}")
        }
    }

    private fun createForegroundInfo(indexed: Int, total: Int, message: String): ForegroundInfo {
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
            CloudAiIndexManager.CHANNEL_ID
        )
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Smart AI Indexing")
            .setContentText(message)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(total.coerceAtLeast(1), indexed.coerceIn(0, total.coerceAtLeast(1)), total <= 0)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Pause", cancelPending)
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
        private const val TAG = "CloudAiIndexWorker"
        private const val BATCH_SIZE = 5
        private const val BATCH_MAX_THUMBNAIL_PX = 384
        private const val NOTIFICATION_ID = 4301
    }
}
