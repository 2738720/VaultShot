package com.example.domain.worker

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.MainActivity
import com.example.R
import com.example.VaultShotApplication
import com.example.data.local.MediaPersonCrossRef
import com.example.data.local.PersonClusterEntity
import com.example.domain.people.ClusterCandidate
import com.example.domain.people.EmbeddingMath
import com.example.domain.people.MediaPipeFaceEmbedder
import com.example.domain.people.PeoplePetDetector
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class PeopleClusterProgress(
    val isRunning: Boolean = false,
    val scannedCount: Int = 0,
    val totalCount: Int = 0,
    val clusterCount: Int = 0,
    val errorMessage: String? = null
)

/**
 * On-device background worker that scans unscanned, non-Lockbox photos to detect human faces
 * (ML Kit Face Detection) and pets (ML Kit Object Detection + Image Labeling), computes
 * MediaPipe ImageEmbedder vectors (`mobilenet_v3_small.tflite`), and clusters them via strict
 * cosine similarity against running cluster centroids.
 *
 * Writes discovered clusters to Room incrementally per photo and publishes real-time per-photo
 * progress (`Scanned X of Y photos`) so avatars appear in the UI immediately while scanning.
 */
class PeopleClusterWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        MediaIndexWorker.ensureChannel(applicationContext)
        return createForegroundInfo(scanned = 0, total = 0)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as? VaultShotApplication ?: return@withContext Result.failure(
            workDataOf(KEY_ERROR to "VaultShot application context unavailable.")
        )
        val isPeriodic = inputData.getBoolean(KEY_IS_PERIODIC, false)
        val settings = app.container.preferences.settingsFlow.first()

        if (!settings.peopleGroupingEnabled) {
            liveProgressFlow.value = null
            return@withContext Result.success()
        }

        if (isPeriodic && (!settings.hasCompletedInitialSetup || !settings.autoIndexEnabled)) {
            return@withContext Result.success()
        }

        cancelRequested = false
        val db = app.container.database
        val screenshotDao = db.screenshotDao()
        val clusterDao = db.personClusterDao()

        val initialPendingCount = screenshotDao.getUnscannedPeopleCountOnce()
        val initialClusters = clusterDao.getAllClustersOnce()
        if (initialPendingCount == 0) {
            liveProgressFlow.value = null
            lastErrorFlow.value = null
            return@withContext Result.success(
                workDataOf(
                    KEY_SCANNED to 0,
                    KEY_TOTAL to 0,
                    KEY_CLUSTER_COUNT to initialClusters.size
                )
            )
        }

        // Publish real total immediately so UI shows "Scanned 0 of Y photos" instead of spinning
        lastErrorFlow.value = null
        publishProgress(
            scanned = 0,
            total = initialPendingCount,
            clusterCount = initialClusters.size
        )

        val embedder = MediaPipeFaceEmbedder(applicationContext)
        val initResult = embedder.initialize()
        if (initResult.isFailure) {
            val errorMsg = initResult.exceptionOrNull()?.message
                ?: embedder.lastInitError
                ?: "Could not load on-device face & pet model."
            Log.e(TAG, "MediaPipe ImageEmbedder initialization failed: $errorMsg")
            embedder.close()
            liveProgressFlow.value = null
            lastErrorFlow.value = errorMsg
            return@withContext Result.failure(
                workDataOf(
                    KEY_ERROR to errorMsg,
                    KEY_SCANNED to 0,
                    KEY_TOTAL to initialPendingCount,
                    KEY_CLUSTER_COUNT to initialClusters.size
                )
            )
        }

        val detector = PeoplePetDetector(applicationContext)
        var scannedCount = 0
        var consecutiveMlKitErrors = 0

        return@withContext try {
            val activeClusters = initialClusters
                .mapNotNull { entity ->
                    val centroid = EmbeddingMath.bytesToFloatArray(entity.centroidEmbedding)
                    if (centroid.isEmpty()) {
                        null
                    } else {
                        MutableClusterState(
                            id = entity.id,
                            type = entity.type,
                            centroid = EmbeddingMath.l2Normalize(centroid),
                            photoCount = entity.photoCount.coerceAtLeast(1)
                        )
                    }
                }
                .toMutableList()

            while (!isStopped && !cancelRequested) {
                if (!app.container.preferences.settingsFlow.first().peopleGroupingEnabled) {
                    throw CancellationException("People & Pets grouping disabled in Settings")
                }

                val batch = screenshotDao.getUnscannedPeopleBatch(BATCH_SIZE)
                if (batch.isEmpty()) break

                for (photo in batch) {
                    if (isStopped || cancelRequested) {
                        throw CancellationException("People clustering stopped")
                    }

                    // Re-verify photo has not been moved into Lockbox while queued
                    val latest = screenshotDao.getById(photo.id)
                    if (latest == null || latest.isLocked || latest.peopleScanned) {
                        continue
                    }

                    val bitmap = detector.decodeUprightBitmap(latest.contentUri)
                    if (bitmap == null) {
                        // Missing or unreadable image — mark scanned so it does not stall future runs
                        screenshotDao.markPeopleScanned(latest.id)
                        scannedCount++
                        publishProgress(
                            scanned = scannedCount,
                            total = maxOf(initialPendingCount, scannedCount),
                            clusterCount = activeClusters.size
                        )
                        continue
                    }

                    try {
                        val detection = detector.detect(
                            bitmap = bitmap,
                            existingVisualLabels = latest.visualLabelList
                        )

                        if (detection.mlKitError != null && detection.subjects.isEmpty()) {
                            consecutiveMlKitErrors++
                            if (consecutiveMlKitErrors >= MAX_CONSECUTIVE_MLKIT_ERRORS) {
                                val errorMsg = "On-device face detection failed: ${detection.mlKitError}"
                                Log.e(TAG, errorMsg)
                                liveProgressFlow.value = null
                                lastErrorFlow.value = errorMsg
                                return@withContext Result.failure(
                                    workDataOf(
                                        KEY_ERROR to errorMsg,
                                        KEY_SCANNED to scannedCount,
                                        KEY_TOTAL to maxOf(initialPendingCount, scannedCount),
                                        KEY_CLUSTER_COUNT to activeClusters.size
                                    )
                                )
                            }
                            // Do not mark scanned on transient ML Kit failure
                            continue
                        } else {
                            consecutiveMlKitErrors = 0
                        }

                        val subjects = detection.subjects
                        if (subjects.isEmpty()) {
                            screenshotDao.markPeopleScanned(latest.id)
                        } else {
                            val assignedClusterIds = mutableSetOf<Long>()
                            val plannedAssignments = mutableListOf<PlannedClusterAssignment>()

                            for (subject in subjects) {
                                val padding = if (subject.type == PersonClusterEntity.TYPE_PERSON) {
                                    FACE_CROP_PADDING
                                } else {
                                    PET_CROP_PADDING
                                }
                                val embedding = embedder.embedCrop(bitmap, subject.box, padding)
                                    ?: continue

                                val match = EmbeddingMath.findBestMatchingCluster(
                                    embedding = embedding,
                                    type = subject.type,
                                    candidates = activeClusters.map { it.toCandidate() },
                                    threshold = EmbeddingMath.thresholdForType(subject.type),
                                    excludedClusterIds = assignedClusterIds
                                )

                                if (match != null) {
                                    val target = activeClusters.first { it.id == match.clusterId }
                                    val updatedCentroid = EmbeddingMath.updateRunningCentroid(
                                        currentCentroid = target.centroid,
                                        currentCount = target.photoCount,
                                        newEmbedding = embedding
                                    )
                                    val updatedCount = target.photoCount + 1
                                    assignedClusterIds.add(target.id)
                                    plannedAssignments.add(
                                        PlannedClusterAssignment.AssignExisting(
                                            clusterId = target.id,
                                            faceBox = subject.box.toStorageString(),
                                            updatedCentroid = updatedCentroid,
                                            updatedCentroidBytes = EmbeddingMath.floatArrayToBytes(updatedCentroid),
                                            updatedPhotoCount = updatedCount
                                        )
                                    )
                                } else {
                                    plannedAssignments.add(
                                        PlannedClusterAssignment.CreateNew(
                                            type = subject.type,
                                            faceBox = subject.box.toStorageString(),
                                            embedding = embedding
                                        )
                                    )
                                }
                            }

                            val createdStates = mutableListOf<MutableClusterState>()
                            val appliedUpdates = mutableListOf<PlannedClusterAssignment.AssignExisting>()

                            // Save discovered clusters incrementally to Room right after each photo
                            db.withTransaction {
                                val fresh = screenshotDao.getById(latest.id)
                                if (fresh == null || fresh.isLocked) {
                                    return@withTransaction
                                }
                                for (assignment in plannedAssignments) {
                                    when (assignment) {
                                        is PlannedClusterAssignment.AssignExisting -> {
                                            val rowId = clusterDao.insertCrossRef(
                                                MediaPersonCrossRef(
                                                    mediaId = latest.id,
                                                    clusterId = assignment.clusterId,
                                                    faceBox = assignment.faceBox
                                                )
                                            )
                                            if (rowId != -1L) {
                                                clusterDao.updateCentroidAndCount(
                                                    clusterId = assignment.clusterId,
                                                    centroidEmbedding = assignment.updatedCentroidBytes,
                                                    photoCount = assignment.updatedPhotoCount
                                                )
                                                appliedUpdates.add(assignment)
                                            }
                                        }
                                        is PlannedClusterAssignment.CreateNew -> {
                                            val newClusterId = clusterDao.insertCluster(
                                                PersonClusterEntity(
                                                    name = null,
                                                    type = assignment.type,
                                                    coverMediaId = latest.id,
                                                    coverFaceBox = assignment.faceBox,
                                                    centroidEmbedding = EmbeddingMath.floatArrayToBytes(assignment.embedding),
                                                    photoCount = 1,
                                                    isHidden = false
                                                )
                                            )
                                            clusterDao.insertCrossRef(
                                                MediaPersonCrossRef(
                                                    mediaId = latest.id,
                                                    clusterId = newClusterId,
                                                    faceBox = assignment.faceBox
                                                )
                                            )
                                            createdStates.add(
                                                MutableClusterState(
                                                    id = newClusterId,
                                                    type = assignment.type,
                                                    centroid = assignment.embedding,
                                                    photoCount = 1
                                                )
                                            )
                                        }
                                    }
                                }
                                screenshotDao.markPeopleScanned(latest.id)
                            }

                            // Sync in-memory centroid cache only after transaction commits
                            for (applied in appliedUpdates) {
                                activeClusters.firstOrNull { it.id == applied.clusterId }?.let { state ->
                                    state.centroid = applied.updatedCentroid
                                    state.photoCount = applied.updatedPhotoCount
                                }
                            }
                            activeClusters.addAll(createdStates)
                        }
                    } finally {
                        bitmap.recycle()
                    }

                    scannedCount++
                    publishProgress(
                        scanned = scannedCount,
                        total = maxOf(initialPendingCount, scannedCount),
                        clusterCount = activeClusters.size
                    )
                }
            }

            liveProgressFlow.value = null
            lastErrorFlow.value = null
            Result.success(
                workDataOf(
                    KEY_SCANNED to scannedCount,
                    KEY_TOTAL to maxOf(initialPendingCount, scannedCount),
                    KEY_CLUSTER_COUNT to activeClusters.size
                )
            )
        } catch (ce: CancellationException) {
            Log.i(TAG, "People & Pets clustering stopped after $scannedCount photos")
            liveProgressFlow.value = null
            if (isPeriodic) {
                Result.success(workDataOf(KEY_SCANNED to scannedCount))
            } else {
                throw ce
            }
        } catch (t: Throwable) {
            val errorMsg = t.localizedMessage?.takeIf { it.isNotBlank() }
                ?: "People & Pets scan encountered an unexpected error (${t.javaClass.simpleName})."
            Log.e(TAG, "People & Pets clustering failed: $errorMsg", t)
            liveProgressFlow.value = null
            lastErrorFlow.value = errorMsg
            Result.failure(
                workDataOf(
                    KEY_ERROR to errorMsg,
                    KEY_SCANNED to scannedCount,
                    KEY_TOTAL to maxOf(initialPendingCount, scannedCount)
                )
            )
        } finally {
            detector.close()
            embedder.close()
        }
    }

    private suspend fun publishProgress(scanned: Int, total: Int, clusterCount: Int) {
        liveProgressFlow.value = PeopleClusterProgress(
            isRunning = true,
            scannedCount = scanned,
            totalCount = total,
            clusterCount = clusterCount,
            errorMessage = null
        )
        runCatching {
            setProgress(
                workDataOf(
                    KEY_SCANNED to scanned,
                    KEY_TOTAL to total,
                    KEY_CLUSTER_COUNT to clusterCount
                )
            )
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
            "Grouping People & Pets…"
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

    private data class MutableClusterState(
        val id: Long,
        val type: String,
        var centroid: FloatArray,
        var photoCount: Int
    ) {
        fun toCandidate(): ClusterCandidate = ClusterCandidate(
            id = id,
            type = type,
            centroid = centroid,
            photoCount = photoCount
        )
    }

    private sealed class PlannedClusterAssignment {
        data class AssignExisting(
            val clusterId: Long,
            val faceBox: String,
            val updatedCentroid: FloatArray,
            val updatedCentroidBytes: ByteArray,
            val updatedPhotoCount: Int
        ) : PlannedClusterAssignment()

        data class CreateNew(
            val type: String,
            val faceBox: String,
            val embedding: FloatArray
        ) : PlannedClusterAssignment()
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

        private const val BATCH_SIZE = 20
        private const val MAX_CONSECUTIVE_MLKIT_ERRORS = 3
        private const val FACE_CROP_PADDING = 0.15f
        private const val PET_CROP_PADDING = 0.08f

        @Volatile
        private var cancelRequested: Boolean = false

        private val liveProgressFlow = MutableStateFlow<PeopleClusterProgress?>(null)
        private val lastErrorFlow = MutableStateFlow<String?>(null)

        /**
         * Enqueues an immediate, unconstrained on-device People & Pets clustering pass.
         * Uses [Constraints.NONE] and expedited scheduling so scanning starts immediately when
         * the user opens People & Pets or taps Scan Now.
         */
        fun enqueueImmediate(context: Context, replaceExisting: Boolean = false) {
            cancelRequested = false
            lastErrorFlow.value = null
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
         * Stops any active immediate People & Pets scan cleanly without clearing the periodic schedule.
         */
        fun cancel(context: Context) {
            cancelRequested = true
            liveProgressFlow.value = null
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
        }

        /**
         * Stops BOTH immediate and periodic People & Pets workers (used when disabled in Settings).
         */
        fun cancelAll(context: Context) {
            cancelRequested = true
            liveProgressFlow.value = null
            lastErrorFlow.value = null
            val wm = WorkManager.getInstance(context)
            wm.cancelUniqueWork(UNIQUE_WORK_NAME)
            wm.cancelUniqueWork(PERIODIC_WORK_NAME)
        }

        fun clearError() {
            lastErrorFlow.value = null
        }

        fun observeProgress(context: Context): Flow<PeopleClusterProgress> {
            val wm = WorkManager.getInstance(context)
            val immediateFlow = wm.getWorkInfosForUniqueWorkFlow(UNIQUE_WORK_NAME)
            val periodicFlow = wm.getWorkInfosForUniqueWorkFlow(PERIODIC_WORK_NAME)

            return combine(
                immediateFlow,
                periodicFlow,
                liveProgressFlow,
                lastErrorFlow
            ) { immediateInfos, periodicInfos, live, lastErr ->
                if (live != null && live.isRunning) {
                    return@combine live
                }

                val active = immediateInfos.firstOrNull {
                    it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED
                } ?: periodicInfos.firstOrNull {
                    it.state == WorkInfo.State.RUNNING
                }

                if (active != null) {
                    PeopleClusterProgress(
                        isRunning = true,
                        scannedCount = active.progress.getInt(KEY_SCANNED, 0),
                        totalCount = active.progress.getInt(KEY_TOTAL, 0),
                        clusterCount = active.progress.getInt(KEY_CLUSTER_COUNT, 0),
                        errorMessage = null
                    )
                } else {
                    val failed = immediateInfos.firstOrNull { it.state == WorkInfo.State.FAILED }
                        ?: periodicInfos.firstOrNull { it.state == WorkInfo.State.FAILED }
                    val errorMsg = lastErr
                        ?: failed?.outputData?.getString(KEY_ERROR)?.takeIf { it.isNotBlank() }
                    PeopleClusterProgress(
                        isRunning = false,
                        scannedCount = failed?.outputData?.getInt(KEY_SCANNED, 0) ?: 0,
                        totalCount = failed?.outputData?.getInt(KEY_TOTAL, 0) ?: 0,
                        clusterCount = failed?.outputData?.getInt(KEY_CLUSTER_COUNT, 0) ?: 0,
                        errorMessage = errorMsg
                    )
                }
            }
        }
    }
}
