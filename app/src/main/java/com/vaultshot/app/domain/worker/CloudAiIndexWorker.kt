package com.vaultshot.app.domain.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.util.Log
import java.io.File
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
import com.vaultshot.app.MainActivity
import com.vaultshot.app.R
import com.vaultshot.app.VaultShotApplication
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.domain.ai.CloudAiBatchItemInput
import com.vaultshot.app.domain.ai.CloudAiClient
import com.vaultshot.app.domain.ai.CloudAiConfig
import com.vaultshot.app.domain.ai.CloudAiHttpException
import com.vaultshot.app.domain.ai.CloudAiRateLimitException
import com.vaultshot.app.domain.ai.toCloudAiConfig
import com.vaultshot.app.domain.media.VideoKeyframeExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

data class CloudAiIndexStatus(
    val workId: String? = null,
    val workState: WorkInfo.State? = null,
    val isRunning: Boolean = false,
    val indexedCount: Int = 0,
    val totalCount: Int = 0,
    val skippedCount: Int = 0,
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
    const val KEY_SKIPPED_COUNT = "skipped_count"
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
                            skippedCount = latest.outputData.getInt(KEY_SKIPPED_COUNT, 0),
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

            val initialCounts = computeEligibleCounts(dao, settings)
            currentIndexed = initialCounts.first
            totalActive = initialCounts.second

            var activeBatchSize = config.effectiveIndexingBatchSize
            var lastConfigSignature = configSignature(config)
            val skippedParseIds = mutableSetOf<Long>()
            var safetySkippedCount = 0

            publishProgress(
                indexed = currentIndexed,
                total = totalActive,
                message = "Starting Smart AI Indexing ($activeBatchSize/batch)…"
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

                val liveConfig = liveSettings.toCloudAiConfig()
                val liveSignature = configSignature(liveConfig)
                if (liveSignature != lastConfigSignature) {
                    activeBatchSize = liveConfig.effectiveIndexingBatchSize
                    lastConfigSignature = liveSignature
                }

                val liveEligibleItems = dao.getAllActiveOnce().filter {
                    liveSettings.isEligibleForAiIndexing(it)
                }
                totalActive = liveEligibleItems.size
                currentIndexed = liveEligibleItems.count { it.aiIndexed }
                val fetchedBatch = liveEligibleItems
                    .filter { !it.aiIndexed && it.id !in skippedParseIds }
                    .take(activeBatchSize)
                if (fetchedBatch.isEmpty()) {
                    break
                }

                val keyframeExtractor = VideoKeyframeExtractor(applicationContext)
                val videoItems = fetchedBatch.filter { it.isVideo && !it.isLocked }
                val photoItems = fetchedBatch.filterNot { it.isVideo }

                for (videoEntity in videoItems) {
                    if (isStopped) break
                    publishProgress(
                        indexed = currentIndexed,
                        total = totalActive,
                        message = "AI Indexed: $currentIndexed / $totalActive • Analyzing video frames…"
                    )

                    val contactSheet = keyframeExtractor.extractContactSheet(
                        contentUri = videoEntity.effectiveMediaUri,
                        knownDurationMillis = videoEntity.durationMillis,
                        saveThumbnailIfMissing = videoEntity.thumbnailUri.isNullOrBlank()
                    )
                    if (contactSheet == null) {
                        Log.w(
                            TAG,
                            "Video id=${videoEntity.id} (${videoEntity.displayName}) failed keyframe extraction; marking ai_indexed = 1 so it won't stall indexing."
                        )
                        dao.markAiIndexed(videoEntity.id)
                        val updatedCounts = computeEligibleCounts(dao, liveSettings)
                        currentIndexed = updatedCounts.first
                        totalActive = updatedCounts.second
                        publishProgress(
                            indexed = currentIndexed,
                            total = totalActive,
                            message = "AI Indexed: $currentIndexed / $totalActive"
                        )
                        continue
                    }

                    var videoMalformedRetries = 0
                    while (!isStopped) {
                        val videoResult = executeCallWithRateLimitBackoff(
                            currentIndexed = currentIndexed,
                            totalActive = totalActive
                        ) {
                            cloudAiClient.analyzeVideoContactSheet(
                                config = liveConfig,
                                displayName = videoEntity.displayName,
                                contactSheetJpegBytes = contactSheet.jpegBytes,
                                frameTimestampsMs = contactSheet.frameTimestampsMs,
                                durationMillis = contactSheet.durationMillis
                            )
                        }

                        if (videoResult == null) {
                            return@withContext Result.success(
                                Data.Builder()
                                    .putInt(CloudAiIndexManager.KEY_INDEXED_COUNT, currentIndexed)
                                    .putInt(CloudAiIndexManager.KEY_TOTAL_COUNT, totalActive)
                                    .putInt(CloudAiIndexManager.KEY_SKIPPED_COUNT, safetySkippedCount)
                                    .putBoolean(CloudAiIndexManager.KEY_RATE_LIMIT_PAUSED, true)
                                    .putString(
                                        CloudAiIndexManager.KEY_STATUS_MESSAGE,
                                        CloudAiIndexManager.RATE_LIMIT_MESSAGE
                                    )
                                    .build()
                            )
                        }

                        val videoErr = videoResult.exceptionOrNull()
                        if (videoErr == null) {
                            val moments = videoResult.getOrThrow()
                            repo.applyVideoMomentsResult(
                                entity = videoEntity,
                                contactSheet = contactSheet,
                                moments = moments
                            )
                            currentIndexed = computeEligibleCounts(dao, liveSettings).first
                            publishProgress(
                                indexed = currentIndexed,
                                total = totalActive,
                                message = "AI Indexed: $currentIndexed / $totalActive"
                            )
                            break
                        }

                        if (isContentPolicyOrSafetyError(videoErr)) {
                            Log.w(
                                TAG,
                                "Video id=${videoEntity.id} blocked by provider safety filter; marking indexed."
                            )
                            dao.markAiIndexed(videoEntity.id)
                            safetySkippedCount++
                            currentIndexed = computeEligibleCounts(dao, liveSettings).first
                            publishProgress(
                                indexed = currentIndexed,
                                total = totalActive,
                                message = "AI Indexed: $currentIndexed / $totalActive"
                            )
                            break
                        }

                        if (isMalformedJsonError(videoErr)) {
                            if (videoMalformedRetries < 1) {
                                videoMalformedRetries++
                                Log.w(
                                    TAG,
                                    "Malformed JSON from AI for video id=${videoEntity.id}; retrying once.",
                                    videoErr
                                )
                                delay(600L)
                                continue
                            }
                            Log.w(
                                TAG,
                                "Skipping video id=${videoEntity.id} after 2 malformed JSON responses; marking indexed: ${videoErr.message}"
                            )
                            dao.markAiIndexed(videoEntity.id)
                            skippedParseIds.add(videoEntity.id)
                            currentIndexed = computeEligibleCounts(dao, liveSettings).first
                            break
                        }

                        val errText = videoErr.message?.takeIf { it.isNotBlank() } ?: videoErr::class.java.simpleName
                        Log.w(TAG, "Cloud AI video indexing failed: $errText", videoErr)
                        return@withContext Result.failure(
                            workDataOf(
                                CloudAiIndexManager.KEY_ERROR to errText,
                                CloudAiIndexManager.KEY_INDEXED_COUNT to currentIndexed,
                                CloudAiIndexManager.KEY_TOTAL_COUNT to totalActive,
                                CloudAiIndexManager.KEY_SKIPPED_COUNT to safetySkippedCount
                            )
                        )
                    }

                    delay(800L)
                }

                if (photoItems.isEmpty()) {
                    continue
                }

                val validPairs = mutableListOf<Pair<ScreenshotEntity, CloudAiBatchItemInput>>()
                var markedUnreadable = false
                for (entity in photoItems) {
                    val jpeg = decodeIndexableThumbnail(entity)
                    if (jpeg == null) {
                        Log.w(
                            TAG,
                            "Item id=${entity.id} (${entity.displayName}) is missing, 0 bytes, or failed to decode; marking ai_indexed = 1 so it won't stall indexing."
                        )
                        dao.markAiIndexed(entity.id)
                        markedUnreadable = true
                        continue
                    }
                    validPairs += entity to CloudAiBatchItemInput(
                        index = validPairs.size,
                        entityId = entity.id,
                        displayName = entity.displayName,
                        ocrSnippet = entity.ocrText.take(600),
                        jpegBytes = jpeg
                    )
                }

                if (markedUnreadable) {
                    val updatedCounts = computeEligibleCounts(dao, liveSettings)
                    currentIndexed = updatedCounts.first
                    totalActive = updatedCounts.second
                    publishProgress(
                        indexed = currentIndexed,
                        total = totalActive,
                        message = "AI Indexed: $currentIndexed / $totalActive"
                    )
                }

                if (validPairs.isEmpty()) {
                    continue
                }

                var currentBatch = validPairs.map { it.first }
                var currentInputs = validPairs.map { it.second }
                var resolvedResults: List<com.vaultshot.app.domain.ai.CloudAiBatchItemResult>? = null
                var malformedJsonRetries = 0
                var handledViaFallback = false

                while (!isStopped) {
                    publishProgress(
                        indexed = currentIndexed,
                        total = totalActive,
                        message = "AI Indexed: $currentIndexed / $totalActive • Analyzing next ${currentBatch.size}…"
                    )

                    val batchResult = executeWithRateLimitBackoff(
                        cloudAiClient = cloudAiClient,
                        config = liveConfig,
                        inputs = currentInputs,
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

                    val error = batchResult.exceptionOrNull()
                    if (error == null) {
                        resolvedResults = batchResult.getOrThrow()
                        break
                    }

                    val loweredBatchSize = if (isTooManyImagesHttp400(error)) {
                        nextLowerBatchSize(currentBatch.size.coerceAtMost(activeBatchSize))
                    } else {
                        null
                    }

                    if (loweredBatchSize != null) {
                        Log.i(
                            TAG,
                            "Provider image-limit HTTP 400 detected; lowering batch size from $activeBatchSize to $loweredBatchSize and retrying immediately."
                        )
                        activeBatchSize = loweredBatchSize
                        currentBatch = currentBatch.take(loweredBatchSize)
                        currentInputs = currentInputs
                            .take(loweredBatchSize)
                            .mapIndexed { idx, item -> item.copy(index = idx) }
                        malformedJsonRetries = 0
                        publishProgress(
                            indexed = currentIndexed,
                            total = totalActive,
                            message = "Model image limit hit — switching to $loweredBatchSize/batch and retrying…"
                        )
                        continue
                    }

                    if (isContentPolicyOrSafetyError(error)) {
                        if (currentBatch.size > 1) {
                            Log.w(
                                TAG,
                                "Batch of ${currentBatch.size} hit provider safety/content-policy filter; falling back to 1-by-1 indexing: ${error.message}"
                            )
                            publishProgress(
                                indexed = currentIndexed,
                                total = totalActive,
                                message = "Provider filter hit — checking ${currentBatch.size} photos individually…"
                            )
                            for ((entity, input) in currentBatch.zip(currentInputs)) {
                                if (isStopped) break
                                val singleInput = listOf(input.copy(index = 0))
                                val singleResult = executeWithRateLimitBackoff(
                                    cloudAiClient = cloudAiClient,
                                    config = liveConfig,
                                    inputs = singleInput,
                                    currentIndexed = currentIndexed,
                                    totalActive = totalActive
                                )
                                if (singleResult == null) {
                                    return@withContext Result.success(
                                        Data.Builder()
                                            .putInt(CloudAiIndexManager.KEY_INDEXED_COUNT, currentIndexed)
                                            .putInt(CloudAiIndexManager.KEY_TOTAL_COUNT, totalActive)
                                            .putInt(CloudAiIndexManager.KEY_SKIPPED_COUNT, safetySkippedCount)
                                            .putBoolean(CloudAiIndexManager.KEY_RATE_LIMIT_PAUSED, true)
                                            .putString(
                                                CloudAiIndexManager.KEY_STATUS_MESSAGE,
                                                CloudAiIndexManager.RATE_LIMIT_MESSAGE
                                            )
                                            .build()
                                    )
                                }
                                val singleError = singleResult.exceptionOrNull()
                                when {
                                    singleError == null -> {
                                        repo.applyCloudAiBatchResults(listOf(entity), singleResult.getOrThrow())
                                        currentIndexed = computeEligibleCounts(dao, liveSettings).first
                                        publishProgress(
                                            indexed = currentIndexed,
                                            total = totalActive,
                                            message = "AI Indexed: $currentIndexed / $totalActive"
                                        )
                                    }
                                    isContentPolicyOrSafetyError(singleError) -> {
                                        Log.w(
                                            TAG,
                                            "Photo id=${entity.id} blocked by provider safety filter; keeping on-device metadata and marking indexed."
                                        )
                                        dao.markAiIndexed(entity.id)
                                        safetySkippedCount++
                                        currentIndexed = computeEligibleCounts(dao, liveSettings).first
                                        publishProgress(
                                            indexed = currentIndexed,
                                            total = totalActive,
                                            message = "AI Indexed: $currentIndexed / $totalActive"
                                        )
                                    }
                                    isMalformedJsonError(singleError) -> {
                                        Log.w(
                                            TAG,
                                            "Skipping photo id=${entity.id} after malformed JSON in 1-by-1 safety fallback; marking indexed: ${singleError.message}"
                                        )
                                        dao.markAiIndexed(entity.id)
                                        skippedParseIds.add(entity.id)
                                        currentIndexed = computeEligibleCounts(dao, liveSettings).first
                                    }
                                    else -> {
                                        val errText = singleError.message?.takeIf { it.isNotBlank() }
                                            ?: singleError::class.java.simpleName
                                        Log.w(TAG, "Cloud AI 1-by-1 safety fallback failed: $errText", singleError)
                                        return@withContext Result.failure(
                                            workDataOf(
                                                CloudAiIndexManager.KEY_ERROR to errText,
                                                CloudAiIndexManager.KEY_INDEXED_COUNT to currentIndexed,
                                                CloudAiIndexManager.KEY_TOTAL_COUNT to totalActive,
                                                CloudAiIndexManager.KEY_SKIPPED_COUNT to safetySkippedCount
                                            )
                                        )
                                    }
                                }
                                delay(400L)
                            }
                        } else {
                            val blockedItem = currentBatch.first()
                            Log.w(
                                TAG,
                                "Photo id=${blockedItem.id} blocked by provider safety filter; keeping on-device metadata and marking indexed."
                            )
                            dao.markAiIndexed(blockedItem.id)
                            safetySkippedCount++
                            currentIndexed = computeEligibleCounts(dao, liveSettings).first
                            publishProgress(
                                indexed = currentIndexed,
                                total = totalActive,
                                message = "AI Indexed: $currentIndexed / $totalActive"
                            )
                        }
                        handledViaFallback = true
                        break
                    }

                    if (isMalformedJsonError(error)) {
                        if (malformedJsonRetries < 1) {
                            malformedJsonRetries++
                            Log.w(
                                TAG,
                                "Malformed JSON from AI on batch of ${currentBatch.size}; retrying batch once.",
                                error
                            )
                            publishProgress(
                                indexed = currentIndexed,
                                total = totalActive,
                                message = "Malformed AI response — retrying batch…"
                            )
                            delay(600L)
                            continue
                        }

                        // Second malformed JSON failure: fall back to 1-by-1 indexing (or skip failed single item)
                        if (currentBatch.size > 1) {
                            Log.w(
                                TAG,
                                "Batch of ${currentBatch.size} failed JSON parsing twice; falling back to 1-by-1 indexing.",
                                error
                            )
                            publishProgress(
                                indexed = currentIndexed,
                                total = totalActive,
                                message = "AI JSON retry failed — indexing ${currentBatch.size} photos 1-by-1…"
                            )
                            for ((entity, input) in currentBatch.zip(currentInputs)) {
                                if (isStopped) break
                                val singleInput = listOf(input.copy(index = 0))
                                val singleResult = executeWithRateLimitBackoff(
                                    cloudAiClient = cloudAiClient,
                                    config = liveConfig,
                                    inputs = singleInput,
                                    currentIndexed = currentIndexed,
                                    totalActive = totalActive
                                )
                                if (singleResult == null) {
                                    return@withContext Result.success(
                                        Data.Builder()
                                            .putInt(CloudAiIndexManager.KEY_INDEXED_COUNT, currentIndexed)
                                            .putInt(CloudAiIndexManager.KEY_TOTAL_COUNT, totalActive)
                                            .putInt(CloudAiIndexManager.KEY_SKIPPED_COUNT, safetySkippedCount)
                                            .putBoolean(CloudAiIndexManager.KEY_RATE_LIMIT_PAUSED, true)
                                            .putString(
                                                CloudAiIndexManager.KEY_STATUS_MESSAGE,
                                                CloudAiIndexManager.RATE_LIMIT_MESSAGE
                                            )
                                            .build()
                                    )
                                }
                                val singleError = singleResult.exceptionOrNull()
                                when {
                                    singleError == null -> {
                                        repo.applyCloudAiBatchResults(listOf(entity), singleResult.getOrThrow())
                                        currentIndexed = computeEligibleCounts(dao, liveSettings).first
                                        publishProgress(
                                            indexed = currentIndexed,
                                            total = totalActive,
                                            message = "AI Indexed: $currentIndexed / $totalActive"
                                        )
                                    }
                                    isContentPolicyOrSafetyError(singleError) -> {
                                        Log.w(
                                            TAG,
                                            "Photo id=${entity.id} blocked by provider safety filter during 1-by-1 fallback; marking indexed."
                                        )
                                        dao.markAiIndexed(entity.id)
                                        safetySkippedCount++
                                        currentIndexed = computeEligibleCounts(dao, liveSettings).first
                                        publishProgress(
                                            indexed = currentIndexed,
                                            total = totalActive,
                                            message = "AI Indexed: $currentIndexed / $totalActive"
                                        )
                                    }
                                    isMalformedJsonError(singleError) -> {
                                        Log.w(
                                            TAG,
                                            "Skipping photo id=${entity.id} after malformed JSON in 1-by-1 fallback; marking indexed: ${singleError.message}"
                                        )
                                        dao.markAiIndexed(entity.id)
                                        skippedParseIds.add(entity.id)
                                        currentIndexed = computeEligibleCounts(dao, liveSettings).first
                                    }
                                    else -> {
                                        val errText = singleError.message?.takeIf { it.isNotBlank() }
                                            ?: singleError::class.java.simpleName
                                        Log.w(TAG, "Cloud AI 1-by-1 fallback failed: $errText", singleError)
                                        return@withContext Result.failure(
                                            workDataOf(
                                                CloudAiIndexManager.KEY_ERROR to errText,
                                                CloudAiIndexManager.KEY_INDEXED_COUNT to currentIndexed,
                                                CloudAiIndexManager.KEY_TOTAL_COUNT to totalActive,
                                                CloudAiIndexManager.KEY_SKIPPED_COUNT to safetySkippedCount
                                            )
                                        )
                                    }
                                }
                                delay(400L)
                            }
                        } else {
                            val failedItem = currentBatch.first()
                            Log.w(
                                TAG,
                                "Skipping photo id=${failedItem.id} after 2 malformed JSON responses; marking indexed: ${error.message}"
                            )
                            dao.markAiIndexed(failedItem.id)
                            skippedParseIds.add(failedItem.id)
                            currentIndexed = computeEligibleCounts(dao, liveSettings).first
                        }
                        handledViaFallback = true
                        break
                    }

                    val errText = error.message?.takeIf { it.isNotBlank() } ?: error::class.java.simpleName
                    Log.w(TAG, "Cloud AI batch failed: $errText", error)
                    return@withContext Result.failure(
                        workDataOf(
                            CloudAiIndexManager.KEY_ERROR to errText,
                            CloudAiIndexManager.KEY_INDEXED_COUNT to currentIndexed,
                            CloudAiIndexManager.KEY_TOTAL_COUNT to totalActive,
                            CloudAiIndexManager.KEY_SKIPPED_COUNT to safetySkippedCount
                        )
                    )
                }

                if (!handledViaFallback) {
                    val results = resolvedResults ?: break
                    repo.applyCloudAiBatchResults(currentBatch, results)
                    currentIndexed = computeEligibleCounts(dao, liveSettings).first
                    publishProgress(
                        indexed = currentIndexed,
                        total = totalActive,
                        message = "AI Indexed: $currentIndexed / $totalActive"
                    )
                }

                // Gentle spacing between batches to stay well within free-tier RPM/TPM limits
                delay(1_200L)
            }

            val finalMessage = when {
                safetySkippedCount > 0 && skippedParseIds.isEmpty() ->
                    "Indexed $currentIndexed photos • $safetySkippedCount skipped by provider filter"
                safetySkippedCount > 0 && skippedParseIds.isNotEmpty() ->
                    "Indexed $currentIndexed photos • $safetySkippedCount skipped by provider filter"
                skippedParseIds.isNotEmpty() ->
                    "Indexed $currentIndexed / $totalActive (${skippedParseIds.size} skipped on response error)"
                else ->
                    "Indexed $currentIndexed photos"
            }

            Result.success(
                Data.Builder()
                    .putInt(CloudAiIndexManager.KEY_INDEXED_COUNT, currentIndexed)
                    .putInt(CloudAiIndexManager.KEY_TOTAL_COUNT, totalActive)
                    .putInt(CloudAiIndexManager.KEY_SKIPPED_COUNT, safetySkippedCount)
                    .putString(
                        CloudAiIndexManager.KEY_STATUS_MESSAGE,
                        finalMessage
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

    private suspend fun computeEligibleCounts(
        dao: com.vaultshot.app.data.local.ScreenshotDao,
        settings: com.vaultshot.app.data.preferences.VaultSettingsState
    ): Pair<Int, Int> {
        val eligible = dao.getAllActiveOnce().filter { settings.isEligibleForAiIndexing(it) }
        val total = eligible.size
        val indexed = eligible.count { it.aiIndexed }
        return indexed to total
    }

    /**
     * Verifies the underlying file/URI exists, is non-empty (> 0 bytes), and decodes cleanly into
     * a compressed JPEG thumbnail. Returns null if the media is missing from MediaStore, 0 bytes,
     * or fails to decode (including any thrown exception).
     */
    private fun decodeIndexableThumbnail(entity: ScreenshotEntity): ByteArray? {
        val uriString = entity.previewUri
        if (uriString.isBlank()) return null

        val isReadableNonEmpty = runCatching {
            val uri = Uri.parse(uriString)
            when (uri.scheme) {
                "file" -> {
                    val path = uri.path ?: return@runCatching false
                    val file = File(path)
                    file.exists() && file.length() > 0L
                }
                else -> {
                    applicationContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                        afd.length != 0L
                    } ?: false
                }
            }
        }.getOrDefault(false)

        if (!isReadableNonEmpty) return null

        return runCatching {
            CloudAiClient.encodeCompressedJpeg(
                context = applicationContext,
                uriString = uriString,
                maxDimensionPx = BATCH_MAX_THUMBNAIL_PX,
                quality = 72
            )
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private fun configSignature(config: CloudAiConfig): String {
        return listOf(
            config.mode.name,
            config.otherPreset.name,
            config.effectiveBaseUrl,
            config.effectiveIndexingModel,
            config.indexingBatchSizeOverride.toString()
        ).joinToString("|")
    }

    private fun isTooManyImagesHttp400(error: Throwable): Boolean {
        val statusCode = (error as? CloudAiHttpException)?.statusCode
        val msg = error.message.orEmpty().lowercase()
        val isHttp400 = statusCode == 400 || msg.startsWith("http 400:")
        if (!isHttp400) return false
        return msg.contains("too many images") ||
            msg.contains("maximum") ||
            msg.contains("up to")
    }

    private fun isContentPolicyOrSafetyError(error: Throwable): Boolean {
        val statusCode = (error as? CloudAiHttpException)?.statusCode
        val combinedMessage = buildString {
            var current: Throwable? = error
            while (current != null) {
                current.message?.let { append(it).append(' ') }
                current = current.cause
            }
        }.lowercase()

        val hasSafetyKeyword = combinedMessage.contains("content policy") ||
            combinedMessage.contains("policy violation") ||
            combinedMessage.contains("safety") ||
            combinedMessage.contains("moderation") ||
            combinedMessage.contains("blocked") ||
            combinedMessage.contains("prohibited") ||
            combinedMessage.contains("inappropriate") ||
            combinedMessage.contains("nsfw") ||
            combinedMessage.contains("harmful") ||
            combinedMessage.contains("sensitive content")

        if (hasSafetyKeyword) return true
        // Some OpenRouter / upstream vision providers return HTTP 502 with generic image processing failure on policy blocks
        if (statusCode == 502 && combinedMessage.contains("image")) return true
        return false
    }

    private fun isMalformedJsonError(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is SerializationException) return true
            current = current.cause
        }
        return false
    }

    private fun nextLowerBatchSize(current: Int): Int? = when {
        current > 3 -> 3
        current == 3 -> 2
        current == 2 -> 1
        else -> null
    }

    /**
     * Waits for the provider's Retry-After duration (or 15 seconds default) on HTTP 429 and
     * automatically retries so per-minute rate/token limits don't abort indexing.
     * Returns null only if HTTP 429 persists across all consecutive retries (e.g. daily quota exhausted).
     */
    private suspend fun executeWithRateLimitBackoff(
        cloudAiClient: CloudAiClient,
        config: CloudAiConfig,
        inputs: List<CloudAiBatchItemInput>,
        currentIndexed: Int,
        totalActive: Int
    ): kotlin.Result<List<com.vaultshot.app.domain.ai.CloudAiBatchItemResult>>? {
        return executeCallWithRateLimitBackoff(
            currentIndexed = currentIndexed,
            totalActive = totalActive
        ) {
            cloudAiClient.indexImageBatch(config, inputs)
        }
    }

    private suspend fun <T> executeCallWithRateLimitBackoff(
        currentIndexed: Int,
        totalActive: Int,
        block: suspend () -> kotlin.Result<T>
    ): kotlin.Result<T>? {
        var attempt = 0
        while (true) {
            if (isStopped) throw CancellationException("Cancelled by user")
            val result = block()
            val exception = result.exceptionOrNull()
            if (exception !is CloudAiRateLimitException) {
                return result
            }
            if (attempt >= MAX_RATE_LIMIT_RETRIES) {
                Log.i(TAG, "Rate limit persisted after $MAX_RATE_LIMIT_RETRIES retries; pausing gracefully.")
                return null
            }
            attempt++
            val waitSec = (exception.retryAfterSeconds ?: DEFAULT_RATE_LIMIT_RETRY_SECONDS)
                .coerceIn(1L, 120L)
            publishProgress(
                indexed = currentIndexed,
                total = totalActive,
                message = "Rate limit hit — waiting ${waitSec}s before retry $attempt/$MAX_RATE_LIMIT_RETRIES…"
            )
            delay(waitSec * 1_000L)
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
        private const val DEFAULT_RATE_LIMIT_RETRY_SECONDS = 15L
        private const val MAX_RATE_LIMIT_RETRIES = 6
        private const val BATCH_MAX_THUMBNAIL_PX = 512
        private const val NOTIFICATION_ID = 4301
    }
}
