package com.vaultshot.app.domain.people

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import androidx.work.WorkManager
import com.vaultshot.app.data.local.MediaPersonCrossRef
import com.vaultshot.app.data.local.PersonClusterDao
import com.vaultshot.app.data.local.PersonClusterEntity
import com.vaultshot.app.data.local.VaultShotDatabase
import com.vaultshot.app.data.preferences.VaultPreferences
import com.vaultshot.app.domain.media.MediaStoreScreenshotScanner
import com.vaultshot.app.domain.worker.PeopleClusterProgress
import com.vaultshot.app.domain.worker.PeopleClusterWorker
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Result returned by a single pass of [PeopleScanEngine].
 */
data class PeopleScanRunResult(
    val scannedCount: Int = 0,
    val totalCount: Int = 0,
    val clusterCount: Int = 0,
    val errorMessage: String? = null
) {
    val isSuccess: Boolean get() = errorMessage == null
}

/**
 * Direct on-device People & Pets clustering engine shared between foreground UI scans
 * (launched directly in an app-scoped coroutine on [Dispatchers.Default] without blocking on
 * WorkManager's queue) and background periodic [PeopleClusterWorker] runs.
 *
 * Publishes step-by-step live status text (`"Loading model..."` -> `"Found X photos to scan..."` ->
 * `"Scanning 1 / X..."`), writes discovered clusters to Room incrementally per photo, and catches
 * all [Throwable]s (excluding [CancellationException]) so real errors (missing asset,
 * `UnsatisfiedLinkError`, `MediaPipeException`, ML Kit failures, etc.) stop the progress bar
 * immediately and surface their exact class name and message to the UI.
 */
object PeopleScanEngine {

    private const val TAG = "PeopleScanEngine"
    private const val BATCH_SIZE = 20
    private const val MAX_CONSECUTIVE_MLKIT_ERRORS = 3
    private const val FACE_CROP_PADDING = 0.15f
    private const val PET_CROP_PADDING = 0.08f

    private val scanMutex = Mutex()
    private val activeForegroundJob = AtomicReference<Job?>(null)

    private val _progress = MutableStateFlow(PeopleClusterProgress())
    val progress: StateFlow<PeopleClusterProgress> = _progress.asStateFlow()

    val isScanActive: Boolean
        get() = _progress.value.isRunning || activeForegroundJob.get()?.isActive == true

    /**
     * Launches a foreground scan directly on [Dispatchers.Default] inside [appScope], bypassing
     * WorkManager queueing entirely. Immediately cancels any stuck or pending WorkManager jobs
     * so they cannot stall or duplicate work.
     */
    fun startForegroundScan(
        context: Context,
        database: VaultShotDatabase,
        preferences: VaultPreferences,
        appScope: CoroutineScope,
        replaceRunning: Boolean = true,
        forceRescanIfEmpty: Boolean = false
    ) {
        // Cancel any stuck/pending WorkManager jobs immediately so foreground scan runs uncontested
        runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(PeopleClusterWorker.UNIQUE_WORK_NAME)
        }

        val existing = activeForegroundJob.get()
        if (existing != null && existing.isActive) {
            if (!replaceRunning) {
                return
            }
            existing.cancel()
        }

        // Immediately publish "Loading model..." so the UI responds on the very first frame
        _progress.value = PeopleClusterProgress(
            isRunning = true,
            statusMessage = "Loading model...",
            scannedCount = 0,
            totalCount = 0,
            clusterCount = _progress.value.clusterCount,
            errorMessage = null
        )

        val job = appScope.launch(Dispatchers.Default) {
            try {
                runScanLocked(
                    context = context.applicationContext,
                    database = database,
                    preferences = preferences,
                    forceRescanIfEmpty = forceRescanIfEmpty,
                    isStoppedCheck = { false },
                    onStepProgress = null
                )
            } catch (ce: CancellationException) {
                if (activeForegroundJob.get() === currentCoroutineContext()[Job]) {
                    _progress.value = PeopleClusterProgress(
                        isRunning = false,
                        statusMessage = "",
                        scannedCount = _progress.value.scannedCount,
                        totalCount = _progress.value.totalCount,
                        clusterCount = _progress.value.clusterCount,
                        errorMessage = null
                    )
                }
                throw ce
            } catch (t: Throwable) {
                val formatted = MediaPipeFaceEmbedder.formatError(t)
                Log.e(TAG, "Foreground People & Pets scan crashed: $formatted", t)
                _progress.value = PeopleClusterProgress(
                    isRunning = false,
                    statusMessage = "",
                    scannedCount = _progress.value.scannedCount,
                    totalCount = _progress.value.totalCount,
                    clusterCount = _progress.value.clusterCount,
                    errorMessage = formatted
                )
            }
        }
        activeForegroundJob.set(job)
    }

    /**
     * Stops any active foreground scan immediately and resets progress to idle.
     */
    fun stopForegroundScan(clearError: Boolean = true) {
        activeForegroundJob.getAndSet(null)?.cancel()
        val prev = _progress.value
        _progress.value = PeopleClusterProgress(
            isRunning = false,
            statusMessage = "",
            scannedCount = prev.scannedCount,
            totalCount = prev.totalCount,
            clusterCount = prev.clusterCount,
            errorMessage = if (clearError) null else prev.errorMessage
        )
    }

    /**
     * Runs a scan pass under [scanMutex]. Called both by [startForegroundScan] and by
     * [PeopleClusterWorker] for background periodic runs.
     */
    suspend fun runScanLocked(
        context: Context,
        database: VaultShotDatabase,
        preferences: VaultPreferences,
        forceRescanIfEmpty: Boolean = false,
        isStoppedCheck: () -> Boolean = { false },
        onStepProgress: (suspend (PeopleClusterProgress) -> Unit)? = null
    ): PeopleScanRunResult = scanMutex.withLock {
        val screenshotDao = database.screenshotDao()
        val clusterDao = database.personClusterDao()

        var scannedCount = 0
        var totalCount = 0
        var clusterCount = 0
        var embedder: MediaPipeFaceEmbedder? = null
        var detector: PeoplePetDetector? = null

        suspend fun emit(progress: PeopleClusterProgress) {
            _progress.value = progress
            onStepProgress?.invoke(progress)
        }

        try {
            val enabled = withContext(Dispatchers.IO) {
                preferences.settingsFlow.first().peopleGroupingEnabled
            }
            if (!enabled) {
                emit(PeopleClusterProgress(isRunning = false, statusMessage = ""))
                return PeopleScanRunResult()
            }

            // Step 1: Announce model loading immediately
            emit(
                PeopleClusterProgress(
                    isRunning = true,
                    statusMessage = "Loading model...",
                    scannedCount = 0,
                    totalCount = 0,
                    clusterCount = 0,
                    errorMessage = null
                )
            )

            // Step 2: Check photos to scan (optionally resetting scanned flags on explicit manual rescan when 0 clusters)
            val (initialPendingCount, initialClusters) = withContext(Dispatchers.IO) {
                var pending = screenshotDao.getUnscannedPeopleCountOnce()
                val existingClusters = clusterDao.getAllClustersOnce()
                if (forceRescanIfEmpty && pending == 0 && existingClusters.isEmpty()) {
                    screenshotDao.resetAllPeopleScanned()
                    pending = screenshotDao.getUnscannedPeopleCountOnce()
                }
                pending to existingClusters
            }

            totalCount = initialPendingCount
            clusterCount = initialClusters.size

            if (initialPendingCount == 0) {
                if (initialClusters.size >= 2) {
                    withContext(Dispatchers.IO) {
                        autoMergeUnnamedSimilarClusters(clusterDao)
                    }
                    clusterCount = withContext(Dispatchers.IO) {
                        clusterDao.getAllClustersOnce().size
                    }
                }
                emit(
                    PeopleClusterProgress(
                        isRunning = false,
                        statusMessage = "",
                        scannedCount = 0,
                        totalCount = 0,
                        clusterCount = clusterCount,
                        errorMessage = null
                    )
                )
                return PeopleScanRunResult(
                    scannedCount = 0,
                    totalCount = 0,
                    clusterCount = clusterCount,
                    errorMessage = null
                )
            }

            currentCoroutineContext().ensureActive()
            if (isStoppedCheck()) throw CancellationException("People scan stopped")

            // Step 3: Initialize MediaPipe ImageEmbedder + ML Kit detectors with full Throwable capture
            embedder = MediaPipeFaceEmbedder(context)
            val embedderInit = embedder.initialize()
            if (embedderInit.isFailure) {
                val err = embedderInit.exceptionOrNull()
                    ?: IllegalStateException(embedder.lastInitError ?: "ImageEmbedder initialization failed")
                throw err
            }

            detector = PeoplePetDetector(context)
            val detectorInit = detector.verifyInitialized()
            if (detectorInit.isFailure) {
                val err = detectorInit.exceptionOrNull()
                    ?: IllegalStateException("ML Kit detector initialization failed")
                throw err
            }

            // Step 4: Announce photo count immediately after model is ready
            emit(
                PeopleClusterProgress(
                    isRunning = true,
                    statusMessage = "Found $initialPendingCount photo${if (initialPendingCount == 1) "" else "s"} to scan...",
                    scannedCount = 0,
                    totalCount = initialPendingCount,
                    clusterCount = clusterCount,
                    errorMessage = null
                )
            )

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

            val screenshotBucketIds = withContext(Dispatchers.IO) {
                runCatching {
                    MediaStoreScreenshotScanner(context)
                        .queryDeviceFolders()
                        .filter { it.isScreenshotsFolder }
                        .map { it.bucketId }
                        .toSet()
                }.getOrDefault(emptySet())
            }

            var consecutiveMlKitErrors = 0

            // Step 5: Incremental per-photo scan loop on Dispatchers.Default
            while (!isStoppedCheck()) {
                currentCoroutineContext().ensureActive()
                val stillEnabled = withContext(Dispatchers.IO) {
                    preferences.settingsFlow.first().peopleGroupingEnabled
                }
                if (!stillEnabled) {
                    throw CancellationException("People & Pets grouping disabled in Settings")
                }

                val batch = withContext(Dispatchers.IO) {
                    screenshotDao.getUnscannedPeopleBatch(BATCH_SIZE)
                }
                if (batch.isEmpty()) break

                for (photo in batch) {
                    currentCoroutineContext().ensureActive()
                    if (isStoppedCheck()) throw CancellationException("People scan stopped")

                    val latest = withContext(Dispatchers.IO) {
                        screenshotDao.getById(photo.id)
                    }
                    if (latest == null || latest.isLocked || latest.peopleScanned) {
                        continue
                    }

                    val nextIndex = scannedCount + 1
                    val effectiveTotal = maxOf(initialPendingCount, nextIndex)
                    totalCount = effectiveTotal

                    // Skip Screenshots folder/category, memes, sports graphics, and text-heavy UI captures
                    if (PeoplePetDetector.shouldSkipForPeopleScan(latest, screenshotBucketIds)) {
                        withContext(Dispatchers.IO) {
                            screenshotDao.markPeopleScanned(latest.id)
                        }
                        scannedCount++
                        emit(
                            PeopleClusterProgress(
                                isRunning = true,
                                statusMessage = "Scanning $scannedCount / $totalCount...",
                                scannedCount = scannedCount,
                                totalCount = totalCount,
                                clusterCount = activeClusters.size,
                                errorMessage = null
                            )
                        )
                        continue
                    }

                    emit(
                        PeopleClusterProgress(
                            isRunning = true,
                            statusMessage = "Scanning $nextIndex / $effectiveTotal...",
                            scannedCount = scannedCount,
                            totalCount = effectiveTotal,
                            clusterCount = activeClusters.size,
                            errorMessage = null
                        )
                    )

                    val bitmap = withContext(Dispatchers.IO) {
                        detector.decodeUprightBitmap(latest.contentUri)
                    }
                    if (bitmap == null) {
                        withContext(Dispatchers.IO) {
                            screenshotDao.markPeopleScanned(latest.id)
                        }
                        scannedCount++
                        emit(
                            PeopleClusterProgress(
                                isRunning = true,
                                statusMessage = "Scanning $scannedCount / ${maxOf(initialPendingCount, scannedCount)}...",
                                scannedCount = scannedCount,
                                totalCount = maxOf(initialPendingCount, scannedCount),
                                clusterCount = activeClusters.size,
                                errorMessage = null
                            )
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
                                throw IllegalStateException(detection.mlKitError)
                            }
                            continue
                        } else {
                            consecutiveMlKitErrors = 0
                        }

                        val subjects = detection.subjects
                        if (subjects.isEmpty()) {
                            withContext(Dispatchers.IO) {
                                screenshotDao.markPeopleScanned(latest.id)
                            }
                        } else {
                            val (userExcludedClusterIds, existingClusterIds) = withContext(Dispatchers.IO) {
                                clusterDao.getExcludedClusterIdsForMediaOnce(latest.id).toSet() to
                                    clusterDao.getClusterIdsForMediaOnce(latest.id).toSet()
                            }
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
                                    excludedClusterIds = assignedClusterIds + userExcludedClusterIds
                                )

                                if (match != null) {
                                    val target = activeClusters.first { it.id == match.clusterId }
                                    assignedClusterIds.add(target.id)
                                    if (target.id in existingClusterIds) {
                                        // Photo is already linked to this cluster (e.g., preserved named cluster on Reset & Re-scan)
                                        continue
                                    }
                                    val updatedCentroid = EmbeddingMath.updateRunningCentroid(
                                        currentCentroid = target.centroid,
                                        currentCount = target.photoCount,
                                        newEmbedding = embedding
                                    )
                                    val updatedCount = target.photoCount + 1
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

                            withContext(Dispatchers.IO) {
                                database.withTransaction {
                                    val fresh = screenshotDao.getById(latest.id)
                                    if (fresh == null || fresh.isLocked) {
                                        return@withTransaction
                                    }
                                    val latestExcluded = clusterDao
                                        .getExcludedClusterIdsForMediaOnce(latest.id)
                                        .toSet()
                                    for (assignment in plannedAssignments) {
                                        when (assignment) {
                                            is PlannedClusterAssignment.AssignExisting -> {
                                                if (assignment.clusterId in latestExcluded) {
                                                    continue
                                                }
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
                            }

                            for (applied in appliedUpdates) {
                                activeClusters.firstOrNull { it.id == applied.clusterId }?.let { state ->
                                    state.centroid = applied.updatedCentroid
                                    state.photoCount = applied.updatedPhotoCount
                                }
                            }
                            activeClusters.addAll(createdStates)
                            clusterCount = activeClusters.size
                        }
                    } finally {
                        bitmap.recycle()
                    }

                    scannedCount++
                    totalCount = maxOf(initialPendingCount, scannedCount)
                    clusterCount = activeClusters.size
                    emit(
                        PeopleClusterProgress(
                            isRunning = true,
                            statusMessage = "Scanning $scannedCount / $totalCount...",
                            scannedCount = scannedCount,
                            totalCount = totalCount,
                            clusterCount = clusterCount,
                            errorMessage = null
                        )
                    )
                }
            }

            // Step 6: Post-scan auto-merge pass to consolidate similar unnamed clusters
            if (activeClusters.size >= 2) {
                emit(
                    PeopleClusterProgress(
                        isRunning = true,
                        statusMessage = "Merging similar groups...",
                        scannedCount = scannedCount,
                        totalCount = totalCount,
                        clusterCount = activeClusters.size,
                        errorMessage = null
                    )
                )
                withContext(Dispatchers.IO) {
                    autoMergeUnnamedSimilarClusters(clusterDao)
                }
                clusterCount = withContext(Dispatchers.IO) {
                    clusterDao.getAllClustersOnce().size
                }
            }

            emit(
                PeopleClusterProgress(
                    isRunning = false,
                    statusMessage = "",
                    scannedCount = scannedCount,
                    totalCount = totalCount,
                    clusterCount = clusterCount,
                    errorMessage = null
                )
            )
            return PeopleScanRunResult(
                scannedCount = scannedCount,
                totalCount = totalCount,
                clusterCount = clusterCount,
                errorMessage = null
            )
        } catch (ce: CancellationException) {
            Log.i(TAG, "People & Pets scan cancelled after $scannedCount/$totalCount photos")
            emit(
                PeopleClusterProgress(
                    isRunning = false,
                    statusMessage = "",
                    scannedCount = scannedCount,
                    totalCount = totalCount,
                    clusterCount = clusterCount,
                    errorMessage = null
                )
            )
            throw ce
        } catch (t: Throwable) {
            val formattedError = MediaPipeFaceEmbedder.formatError(t)
            Log.e(TAG, "People & Pets scan failed: $formattedError", t)
            emit(
                PeopleClusterProgress(
                    isRunning = false,
                    statusMessage = "",
                    scannedCount = scannedCount,
                    totalCount = totalCount,
                    clusterCount = clusterCount,
                    errorMessage = formattedError
                )
            )
            return PeopleScanRunResult(
                scannedCount = scannedCount,
                totalCount = totalCount,
                clusterCount = clusterCount,
                errorMessage = formattedError
            )
        } finally {
            runCatching { detector?.close() }
            runCatching { embedder?.close() }
        }
    }

    /**
     * Post-scan consolidation pass that automatically merges unnamed, non-hidden clusters of the
     * same type (`PERSON` or `PET`) whose L2-normalized centroids meet or exceed the type's
     * clustering similarity threshold. Named and hidden clusters are never auto-merged.
     */
    internal suspend fun autoMergeUnnamedSimilarClusters(clusterDao: PersonClusterDao): Int {
        data class MergeNode(
            val id: Long,
            val type: String,
            var centroid: FloatArray,
            var photoCount: Int
        )

        val nodes = clusterDao.getAllClustersOnce()
            .asSequence()
            .filter { entity ->
                entity.name.isNullOrBlank() && !entity.isHidden && entity.photoCount > 0
            }
            .mapNotNull { entity ->
                val vec = EmbeddingMath.bytesToFloatArray(entity.centroidEmbedding)
                if (vec.isEmpty()) {
                    null
                } else {
                    MergeNode(
                        id = entity.id,
                        type = entity.type,
                        centroid = EmbeddingMath.l2Normalize(vec),
                        photoCount = entity.photoCount.coerceAtLeast(1)
                    )
                }
            }
            .sortedWith(compareByDescending<MergeNode> { it.photoCount }.thenBy { it.id })
            .toMutableList()

        if (nodes.size < 2) return 0

        var mergeCount = 0
        while (nodes.size >= 2) {
            var bestTargetIdx = -1
            var bestSourceIdx = -1
            var bestSim = -1f

            for (i in 0 until nodes.size) {
                val nodeA = nodes[i]
                val threshold = EmbeddingMath.thresholdForType(nodeA.type)
                for (j in (i + 1) until nodes.size) {
                    val nodeB = nodes[j]
                    if (nodeA.type != nodeB.type) continue
                    val sim = EmbeddingMath.cosineSimilarity(nodeA.centroid, nodeB.centroid)
                    if (sim >= threshold && sim > bestSim) {
                        bestSim = sim
                        if (nodeA.photoCount > nodeB.photoCount ||
                            (nodeA.photoCount == nodeB.photoCount && nodeA.id < nodeB.id)
                        ) {
                            bestTargetIdx = i
                            bestSourceIdx = j
                        } else {
                            bestTargetIdx = j
                            bestSourceIdx = i
                        }
                    }
                }
            }

            if (bestTargetIdx < 0 || bestSourceIdx < 0) break

            val target = nodes[bestTargetIdx]
            val source = nodes[bestSourceIdx]
            val mergedCentroid = EmbeddingMath.mergeCentroids(
                centroidA = target.centroid,
                countA = target.photoCount,
                centroidB = source.centroid,
                countB = source.photoCount
            )
            val mergedBytes = EmbeddingMath.floatArrayToBytes(mergedCentroid)

            val merged = clusterDao.mergeClustersAtomic(
                targetClusterId = target.id,
                sourceClusterId = source.id,
                mergedCentroid = mergedBytes,
                resolvedName = null
            )
            if (merged) {
                val refreshedCount = clusterDao.getClusterById(target.id)?.photoCount
                    ?: (target.photoCount + source.photoCount)
                target.centroid = mergedCentroid
                target.photoCount = refreshedCount.coerceAtLeast(1)
                nodes.removeAt(bestSourceIdx)
                mergeCount++
            } else {
                break
            }
        }
        return mergeCount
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
}
