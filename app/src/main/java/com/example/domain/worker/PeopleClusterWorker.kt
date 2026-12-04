package com.example.domain.worker

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class PeopleClusterProgress(
    val isRunning: Boolean = false,
    val scannedCount: Int = 0,
    val totalCount: Int = 0,
    val clusterCount: Int = 0
)

/**
 * On-device background worker that scans unscanned, non-Lockbox photos to detect human faces
 * (ML Kit Face Detection) and pets (ML Kit Object Detection + Image Labeling), computes
 * MediaPipe ImageEmbedder vectors (`mobilenet_v3_small.tflite`), and clusters them via strict
 * cosine similarity against running cluster centroids.
 */
class PeopleClusterWorker(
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

        val db = app.container.database
        val screenshotDao = db.screenshotDao()
        val clusterDao = db.personClusterDao()

        val initialPendingCount = screenshotDao.getUnscannedPeopleCountOnce()
        if (initialPendingCount == 0) {
            return@withContext Result.success(
                workDataOf(
                    KEY_SCANNED to 0,
                    KEY_TOTAL to 0,
                    KEY_CLUSTER_COUNT to clusterDao.getAllClustersOnce().size
                )
            )
        }

        val embedder = MediaPipeFaceEmbedder(applicationContext)
        if (!embedder.initialize()) {
            Log.e(TAG, "MediaPipe ImageEmbedder unavailable; deferring People & Pets clustering.")
            embedder.close()
            return@withContext Result.retry()
        }

        val detector = PeoplePetDetector(applicationContext)
        var scannedCount = 0

        return@withContext try {
            val activeClusters = clusterDao.getAllClustersOnce()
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

            setProgress(
                workDataOf(
                    KEY_SCANNED to 0,
                    KEY_TOTAL to initialPendingCount,
                    KEY_CLUSTER_COUNT to activeClusters.size
                )
            )

            while (!isStopped) {
                val batch = screenshotDao.getUnscannedPeopleBatch(BATCH_SIZE)
                if (batch.isEmpty()) break

                for (photo in batch) {
                    if (isStopped) throw CancellationException("People clustering stopped")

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
                        continue
                    }

                    try {
                        val subjects = detector.detect(
                            bitmap = bitmap,
                            existingVisualLabels = latest.visualLabelList
                        )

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

                            db.withTransaction {
                                // Final privacy guard inside transaction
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
                    if (scannedCount % PROGRESS_EMIT_INTERVAL == 0 || scannedCount >= initialPendingCount) {
                        setProgress(
                            workDataOf(
                                KEY_SCANNED to scannedCount,
                                KEY_TOTAL to maxOf(initialPendingCount, scannedCount),
                                KEY_CLUSTER_COUNT to activeClusters.size
                            )
                        )
                    }
                }
            }

            Result.success(
                workDataOf(
                    KEY_SCANNED to scannedCount,
                    KEY_TOTAL to maxOf(initialPendingCount, scannedCount),
                    KEY_CLUSTER_COUNT to activeClusters.size
                )
            )
        } catch (ce: CancellationException) {
            Log.i(TAG, "People & Pets clustering cancelled after $scannedCount photos")
            if (isPeriodic) {
                Result.success(workDataOf(KEY_SCANNED to scannedCount))
            } else {
                throw ce
            }
        } catch (e: Exception) {
            Log.w(TAG, "People & Pets clustering failed: ${e.message}", e)
            Result.retry()
        } finally {
            detector.close()
            embedder.close()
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

        const val KEY_SCANNED = "people_scanned"
        const val KEY_TOTAL = "people_total"
        const val KEY_CLUSTER_COUNT = "people_cluster_count"
        private const val KEY_IS_PERIODIC = "is_periodic"

        private const val BATCH_SIZE = 25
        private const val PROGRESS_EMIT_INTERVAL = 3
        private const val FACE_CROP_PADDING = 0.15f
        private const val PET_CROP_PADDING = 0.08f

        /**
         * Enqueues a single unique on-device People & Pets clustering pass.
         * Uses [ExistingWorkPolicy.KEEP] by default so repeated triggers from manual or
         * background indexing coalesce cleanly without duplicate runs.
         */
        fun enqueueImmediate(context: Context, replaceExisting: Boolean = false) {
            val request = OneTimeWorkRequestBuilder<PeopleClusterWorker>()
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

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
        }

        fun observeProgress(context: Context): Flow<PeopleClusterProgress> {
            val wm = WorkManager.getInstance(context)
            val immediateFlow = wm.getWorkInfosForUniqueWorkFlow(UNIQUE_WORK_NAME)
            val periodicFlow = wm.getWorkInfosForUniqueWorkFlow(PERIODIC_WORK_NAME)

            return combine(immediateFlow, periodicFlow) { immediateInfos, periodicInfos ->
                val active = immediateInfos.firstOrNull {
                    it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED
                } ?: periodicInfos.firstOrNull {
                    it.state == WorkInfo.State.RUNNING
                }

                if (active == null) {
                    PeopleClusterProgress(isRunning = false)
                } else {
                    PeopleClusterProgress(
                        isRunning = true,
                        scannedCount = active.progress.getInt(KEY_SCANNED, 0),
                        totalCount = active.progress.getInt(KEY_TOTAL, 0),
                        clusterCount = active.progress.getInt(KEY_CLUSTER_COUNT, 0)
                    )
                }
            }
        }
    }
}
