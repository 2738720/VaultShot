package com.vaultshot.app.data.repository

import android.content.Context
import android.database.ContentObserver
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.room.withTransaction
import com.vaultshot.app.data.local.CollectionMediaCrossRef
import com.vaultshot.app.data.local.CustomCollectionDao
import com.vaultshot.app.data.local.CustomCollectionEntity
import com.vaultshot.app.data.local.ExcludedCollectionMediaEntity
import com.vaultshot.app.data.local.PersonClusterDao
import com.vaultshot.app.data.local.PersonClusterEntity
import com.vaultshot.app.data.local.PersonClusterWithCover
import com.vaultshot.app.data.local.ScreenshotDao
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.local.VaultShotDatabase
import com.vaultshot.app.data.local.VideoMomentDao
import com.vaultshot.app.data.local.VideoMomentEntity
import com.vaultshot.app.data.model.ScreenshotCategory
import com.vaultshot.app.data.preferences.AiProviderMode
import com.vaultshot.app.data.preferences.BackgroundIndexFrequency
import com.vaultshot.app.data.preferences.CloudBackupFrequency
import com.vaultshot.app.data.preferences.CloudBackupProviderType
import com.vaultshot.app.data.preferences.CloudBackupQuality
import com.vaultshot.app.data.preferences.OtherAiProviderPreset
import com.vaultshot.app.data.preferences.VaultGridLayout
import com.vaultshot.app.data.preferences.VaultPreferences
import com.vaultshot.app.data.preferences.VaultSettingsState
import android.content.IntentSender
import com.vaultshot.app.domain.ai.AskImagePromptBuilder
import com.vaultshot.app.domain.ai.CloudAiBatchItemResult
import com.vaultshot.app.domain.ai.CloudAiClient
import com.vaultshot.app.domain.ai.CloudAiConfig
import com.vaultshot.app.domain.ai.CloudAiVideoMoment
import com.vaultshot.app.domain.ai.HeuristicScreenshotAnalyzer
import com.vaultshot.app.domain.ai.toCloudAiConfig
import com.vaultshot.app.domain.cleanup.BatchDeletePreparation
import com.vaultshot.app.domain.cleanup.ItemLifespan
import com.vaultshot.app.domain.cleanup.LifespanClassifier
import com.vaultshot.app.domain.cleanup.MediaCleanupManager
import com.vaultshot.app.domain.cleanup.PerceptualHasher
import com.vaultshot.app.domain.cleanup.SmartCleanupDetector
import com.vaultshot.app.domain.cleanup.SmartCleanupResult
import com.vaultshot.app.domain.live.BarcodePassScanner
import com.vaultshot.app.domain.live.DetectedBarcodeSummary
import com.vaultshot.app.domain.lockbox.LockboxStorageManager
import com.vaultshot.app.domain.lockbox.SensitiveContentClassifier
import com.vaultshot.app.domain.media.DeviceMediaFolder
import com.vaultshot.app.domain.media.MediaStoreScreenshotScanner
import com.vaultshot.app.domain.media.VideoContactSheetResult
import com.vaultshot.app.domain.media.VideoKeyframeExtractor
import com.vaultshot.app.domain.ocr.MlKitImageLabeler
import com.vaultshot.app.domain.ocr.MlKitOcrEngine
import com.vaultshot.app.domain.people.EmbeddingMath
import com.vaultshot.app.domain.people.PeopleScanEngine
import com.vaultshot.app.domain.redaction.RedactionRenderer
import com.vaultshot.app.domain.search.PeopleSearchQueryParser
import com.vaultshot.app.domain.search.SemanticSearchRanker
import com.vaultshot.app.domain.worker.BackgroundScanSnapshot
import com.vaultshot.app.domain.worker.CloudAiIndexManager
import com.vaultshot.app.domain.worker.CloudAiIndexStatus
import com.vaultshot.app.domain.worker.CloudBackupManager
import com.vaultshot.app.domain.worker.CloudBackupWorkStatus
import com.vaultshot.app.domain.worker.MediaIndexWorker
import com.vaultshot.app.domain.worker.PeopleClusterProgress
import com.vaultshot.app.domain.worker.PeopleClusterWorker
import com.vaultshot.app.widget.VaultShotWidgetUpdater
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class IndexingProgress(
    val isRunning: Boolean = false,
    val label: String = "",
    val processed: Int = 0,
    val total: Int = 0
)

data class OcrExtractionResult(
    val text: String,
    val usedAi: Boolean,
    val engineLabel: String
)

data class MediaSyncResult(
    val addedCount: Int = 0,
    val prunedCount: Int = 0
)

data class AiSearchExpansionResult(
    val expandedTerms: List<String> = emptyList(),
    val expandedMatches: List<ScreenshotEntity> = emptyList()
)

class ScreenshotRepository(
    private val context: Context,
    private val dao: ScreenshotDao,
    private val collectionDao: CustomCollectionDao,
    private val personClusterDao: PersonClusterDao,
    private val videoMomentDao: VideoMomentDao,
    private val preferences: VaultPreferences,
    private val ocrEngine: MlKitOcrEngine,
    private val imageLabeler: MlKitImageLabeler,
    private val heuristicAnalyzer: HeuristicScreenshotAnalyzer,
    private val cloudAiClient: CloudAiClient,
    private val mediaScanner: MediaStoreScreenshotScanner,
    private val appScope: CoroutineScope
) {
    val activeScreenshots: Flow<List<ScreenshotEntity>> = dao.observeActiveScreenshots()
    val activeVideoMoments: Flow<List<VideoMomentEntity>> = videoMomentDao.observeAllActiveMoments()
    val archivedScreenshots: Flow<List<ScreenshotEntity>> = dao.observeArchivedScreenshots()
    val trashedScreenshots: Flow<List<ScreenshotEntity>> = dao.observeTrashedScreenshots()
    val trashedCount: Flow<Int> = dao.observeTrashedCount()
    val lockedScreenshots: Flow<List<ScreenshotEntity>> = dao.observeLockedScreenshots()
    val lockedCount: Flow<Int> = dao.observeLockedCount()
    val nonLockedMedia: Flow<List<ScreenshotEntity>> = dao.observeNonLockedMedia()
    val settings: Flow<VaultSettingsState> = preferences.settingsFlow
    val activeMediaCount: Flow<Int> = combine(activeScreenshots, settings) { items, currentSettings ->
        items.count { currentSettings.isShownInGallery(it) }
    }
    val aiIndexableTotalCount: Flow<Int> = combine(activeScreenshots, settings) { items, currentSettings ->
        items.count { currentSettings.isEligibleForAiIndexing(it) }
    }
    val aiIndexedCount: Flow<Int> = combine(activeScreenshots, settings) { items, currentSettings ->
        items.count { it.aiIndexed && currentSettings.isEligibleForAiIndexing(it) }
    }
    val unindexedAiCount: Flow<Int> = combine(activeScreenshots, settings) { items, currentSettings ->
        items.count { !it.aiIndexed && currentSettings.isEligibleForAiIndexing(it) }
    }
    val customCollections: Flow<List<CustomCollectionEntity>> = collectionDao.observeAllCollections()
    val collectionCrossRefs: Flow<List<CollectionMediaCrossRef>> = collectionDao.observeAllCrossRefs()
    val personClusters: Flow<List<PersonClusterEntity>> = personClusterDao.observeVisibleClusters()
    val allPersonClusters: Flow<List<PersonClusterEntity>> = personClusterDao.observeAllClusters()
    val visiblePersonClustersWithCover: Flow<List<PersonClusterWithCover>> =
        personClusterDao.observeVisibleClustersWithCover()
    val allPersonClustersWithCover: Flow<List<PersonClusterWithCover>> =
        personClusterDao.observeAllClustersWithCover()
    val unscannedPeopleCount: Flow<Int> = dao.observeUnscannedPeopleCount()
    val mediaIdsWithPeopleOrPets: Flow<List<Long>> = personClusterDao.observeMediaIdsWithPeopleOrPets()

    private val lockboxStorage = LockboxStorageManager(context)
    private val cleanupManager = MediaCleanupManager(context)
    private val instantSyncMutex = Mutex()
    private val sha256Cache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val expandedQueryCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
    @Volatile
    private var mediaObserverRegistered = false
    private var observerDebounceJob: Job? = null

    val indexingProgress: Flow<IndexingProgress> =
        MediaIndexWorker.observeIndexingProgress(context)

    val cloudAiIndexStatus: Flow<CloudAiIndexStatus> =
        CloudAiIndexManager.observeStatus(context)

    val cloudBackupWorkStatus: Flow<CloudBackupWorkStatus> =
        CloudBackupManager.observeStatus(context)

    val peopleClusterProgress: Flow<PeopleClusterProgress> =
        PeopleClusterWorker.observeProgress(context)

    val backgroundScanSnapshots: Flow<BackgroundScanSnapshot> =
        MediaIndexWorker.observeImmediateScanSnapshot(context)

    private val _detailBrowseIds = MutableStateFlow<List<Long>>(emptyList())
    val detailBrowseIds: StateFlow<List<Long>> = _detailBrowseIds.asStateFlow()

    private val _transientExternalItem = MutableStateFlow<ScreenshotEntity?>(null)
    val transientExternalItem: StateFlow<ScreenshotEntity?> = _transientExternalItem.asStateFlow()

    /**
     * Registers a lightweight MediaStore ContentObserver so newly taken photos or
     * screenshots appear in the gallery grid within ~1 second without waiting for
     * OCR or Cloud AI indexing.
     */
    fun startMediaStoreObserver() {
        if (mediaObserverRegistered) return
        mediaObserverRegistered = true
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                super.onChange(selfChange)
                scheduleDebouncedInstantSync()
            }

            override fun onChange(selfChange: Boolean, uri: Uri?) {
                super.onChange(selfChange, uri)
                scheduleDebouncedInstantSync()
            }
        }
        runCatching {
            context.contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                true,
                observer
            )
            context.contentResolver.registerContentObserver(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                true,
                observer
            )
        }
    }

    private fun scheduleDebouncedInstantSync() {
        observerDebounceJob?.cancel()
        observerDebounceJob = appScope.launch {
            delay(350L)
            syncNewMediaInstant()
        }
    }

    fun triggerInstantMediaSync() {
        appScope.launch {
            syncNewMediaInstant()
        }
    }

    /**
     * Fast, decoupled MediaStore diff sync:
     * 1. Prunes deleted/trashed/missing non-Lockbox "ghost" entries from Room & FTS.
     * 2. Inserts newly captured photos/screenshots/videos directly into Room with aiIndexed = false
     *    so they appear in the grid immediately.
     */
    suspend fun syncNewMediaInstant(): Int = syncAndPruneMediaStoreNow().addedCount

    /**
     * Runs a full, mutex-protected MediaStore sync + ghost-image pruning pass.
     * Used on app launch/resume, MediaStore ContentObserver changes, and Vault pull-to-refresh.
     */
    suspend fun syncAndPruneMediaStoreNow(): MediaSyncResult = withContext(Dispatchers.IO) {
        instantSyncMutex.withLock {
            val currentSettings = preferences.settingsFlow.first()
            val anySourceEnabled = if (currentSettings.useMonitoredFolders) {
                currentSettings.monitoredBucketIds.isNotEmpty()
            } else {
                currentSettings.indexScreenshots ||
                    currentSettings.indexAllPhotos ||
                    currentSettings.indexVideos
            }
            if (!anySourceEnabled || !mediaScanner.hasPermissionForEnabledSources(currentSettings)) {
                return@withLock MediaSyncResult()
            }

            // Sync trashed MediaStore items (QUERY_ARG_MATCH_TRASHED = MATCH_ONLY) first
            // so items trashed in MediaStore are marked is_trashed=1 in Room rather than pruned as ghosts
            syncTrashedMediaStoreItemsLocked(currentSettings)
            val prunedCount = pruneDeletedGhostItemsLocked()
            purgeExpiredTrashLocked()

            val existingUris = dao.getAllContentUris().toSet()
            // Keep onboarding card visible until initial setup is completed on a brand-new empty vault
            if (!currentSettings.hasCompletedInitialSetup && existingUris.isEmpty()) {
                return@withLock MediaSyncResult(addedCount = 0, prunedCount = prunedCount)
            }

            val allowedBucketIds = if (currentSettings.useMonitoredFolders) {
                currentSettings.monitoredBucketIds
            } else {
                null
            }
            val newItems = mediaScanner.scanNewMedia(
                alreadyIndexedUris = existingUris,
                includeScreenshots = currentSettings.indexScreenshots,
                includeAllPhotos = currentSettings.indexAllPhotos,
                includeVideos = currentSettings.indexVideos,
                allowedBucketIds = allowedBucketIds
            )
            if (newItems.isEmpty()) {
                return@withLock MediaSyncResult(addedCount = 0, prunedCount = prunedCount)
            }

            val now = System.currentTimeMillis()
            val entities = newItems.map { item ->
                val cleanTitle = item.displayName
                    .substringBeforeLast('.')
                    .replace('_', ' ')
                    .replace('-', ' ')
                    .trim()
                val looksLikeScreenshot = item.displayName.contains("screenshot", ignoreCase = true) ||
                    item.displayName.contains("screen_", ignoreCase = true)
                val initialCategory = when {
                    item.isVideo -> "Videos"
                    looksLikeScreenshot -> "Screenshots"
                    else -> ""
                }
                ScreenshotEntity(
                    contentUri = item.contentUri,
                    displayName = item.displayName,
                    capturedAtMillis = item.capturedAtMillis,
                    indexedAtMillis = now,
                    ocrText = "",
                    aiSummary = cleanTitle.ifBlank { if (item.isVideo) "Video" else "Photo" },
                    category = initialCategory,
                    tags = if (item.isVideo) "video" else "",
                    expirationDateMillis = null,
                    expirationLabel = null,
                    reminderEnabled = false,
                    reminderLeadHours = 24,
                    isArchived = false,
                    analyzedByLlm = false,
                    width = item.width,
                    height = item.height,
                    mediaType = if (item.isVideo) ScreenshotEntity.MEDIA_TYPE_VIDEO else ScreenshotEntity.MEDIA_TYPE_IMAGE,
                    durationMillis = item.durationMillis,
                    thumbnailUri = null,
                    isSensitive = false,
                    lifespanType = ItemLifespan.PERMANENT.name,
                    selfDestructAtMillis = null,
                    fileSizeBytes = item.fileSizeBytes,
                    visualLabels = "",
                    perceptualHash = null,
                    bucketId = item.bucketId,
                    aiIndexed = false
                )
            }

            dao.insertAllIgnore(entities)
            if (entities.any { !it.isVideo } && preferences.settingsFlow.first().peopleGroupingEnabled) {
                PeopleClusterWorker.enqueueImmediate(context)
            }
            VaultShotWidgetUpdater.requestRefreshAll(context)
            MediaSyncResult(addedCount = entities.size, prunedCount = prunedCount)
        }
    }

    /**
     * Prunes any non-Lockbox Room entries whose MediaStore URI/ID no longer exists (or was
     * trashed) or whose underlying file is missing/unreadable. Strictly skips Lockbox items.
     */
    suspend fun pruneDeletedGhostItems(): Int = withContext(Dispatchers.IO) {
        instantSyncMutex.withLock {
            pruneDeletedGhostItemsLocked()
        }
    }

    private suspend fun pruneDeletedGhostItemsLocked(): Int {
        val nonLockedRefs = dao.getAllNonLockedRefsOnce()
        if (nonLockedRefs.isEmpty()) return 0

        val snapshot = mediaScanner.queryActiveMediaStoreSnapshot()
        val ghostRefs = mutableListOf<com.vaultshot.app.data.local.NonLockedMediaRef>()

        for (ref in nonLockedRefs) {
            val isVideo = ref.mediaType == ScreenshotEntity.MEDIA_TYPE_VIDEO
            val presentInMediaStore = snapshot.isMediaStoreUriPresent(
                uriString = ref.contentUri,
                isVideoHint = isVideo
            )
            when (presentInMediaStore) {
                false -> ghostRefs.add(ref)
                true -> Unit
                null -> {
                    val parsed = runCatching { Uri.parse(ref.contentUri) }.getOrNull()
                    val isMediaStoreUri = parsed != null &&
                        parsed.scheme.equals("content", ignoreCase = true) &&
                        parsed.authority == "media"
                    // Only check direct accessibility for non-MediaStore URIs (e.g. file:// or
                    // external FileProvider). If it IS a MediaStore URI and snapshot returned null,
                    // that collection's permission wasn't granted or its query failed — skip safely.
                    if (!isMediaStoreUri && !mediaScanner.isMediaUriAccessible(ref.contentUri, isVideo)) {
                        ghostRefs.add(ref)
                    }
                }
            }
        }

        if (ghostRefs.isEmpty()) return 0

        val keyframeExtractor = VideoKeyframeExtractor(context)
        ghostRefs.forEach { ref ->
            keyframeExtractor.deleteCachedThumbnail(ref.thumbnailUri)
        }
        // Delete in chunks to stay safely below SQLite's bind-variable limit;
        // Room's FTS4 BEFORE DELETE trigger and collection cross-ref CASCADE clean up automatically.
        ghostRefs.map { it.id }.chunked(400).forEach { chunk ->
            dao.deleteByIds(chunk)
        }
        reconcilePersonClusters()
        VaultShotWidgetUpdater.requestRefreshAll(context)
        return ghostRefs.size
    }

    /**
     * Queries MediaStore with [MediaStore.QUERY_ARG_MATCH_TRASHED] = [MediaStore.MATCH_ONLY]
     * and synchronizes system-trashed photos/videos with Room metadata so the Trash screen
     * always displays trashed items reliably.
     */
    suspend fun syncTrashedMediaStoreItems() = withContext(Dispatchers.IO) {
        instantSyncMutex.withLock {
            val currentSettings = preferences.settingsFlow.first()
            syncTrashedMediaStoreItemsLocked(currentSettings)
        }
    }

    private suspend fun syncTrashedMediaStoreItemsLocked(currentSettings: VaultSettingsState) {
        if (!mediaScanner.hasImagePermission() && !mediaScanner.hasVideoPermission()) return
        val trashedMediaStoreItems = mediaScanner.queryTrashedMediaStoreItems()
        val trashedByUri = trashedMediaStoreItems.associateBy { it.contentUri }
        val activeSnapshot = mediaScanner.queryActiveMediaStoreSnapshot()

        // 1. Reconcile existing Room trashed items against MediaStore
        val currentRoomTrashed = dao.getTrashedOnce()
        val toRestoreIds = mutableListOf<Long>()
        val toDeleteMissingIds = mutableListOf<Long>()

        for (roomItem in currentRoomTrashed) {
            val parsed = runCatching { Uri.parse(roomItem.contentUri) }.getOrNull()
            val isMediaStoreUri = parsed != null &&
                parsed.scheme.equals("content", ignoreCase = true) &&
                parsed.authority == MediaStore.AUTHORITY
            if (isMediaStoreUri) {
                if (roomItem.contentUri in trashedByUri) {
                    // Still in MediaStore Trash
                    continue
                }
                val isActiveNow = activeSnapshot.isMediaStoreUriPresent(
                    uriString = roomItem.contentUri,
                    isVideoHint = roomItem.isVideo
                )
                when (isActiveNow) {
                    true -> toRestoreIds.add(roomItem.id)
                    false -> toDeleteMissingIds.add(roomItem.id)
                    null -> Unit
                }
            } else if (!mediaScanner.isMediaUriAccessible(roomItem.contentUri, roomItem.isVideo, includeTrashed = true)) {
                toDeleteMissingIds.add(roomItem.id)
            }
        }

        if (toRestoreIds.isNotEmpty()) {
            dao.restoreFromTrash(toRestoreIds)
        }
        if (toDeleteMissingIds.isNotEmpty()) {
            toDeleteMissingIds.chunked(400).forEach { chunk ->
                dao.deleteByIds(chunk)
            }
        }

        // 2. Ensure every MediaStore MATCH_ONLY trashed item exists in Room with isTrashed = true
        if (trashedMediaStoreItems.isEmpty()) return

        val allowedBucketIds = if (currentSettings.useMonitoredFolders) {
            currentSettings.monitoredBucketIds
        } else {
            null
        }
        val now = System.currentTimeMillis()
        val newTrashedEntities = mutableListOf<ScreenshotEntity>()
        val newlyTrashedExistingIds = mutableListOf<Pair<Long, Long>>()

        for (item in trashedMediaStoreItems) {
            val existing = dao.getByContentUri(item.contentUri)
            if (existing != null) {
                if (!existing.isLocked && !existing.isTrashed) {
                    newlyTrashedExistingIds.add(existing.id to item.trashedAtMillis)
                }
            } else {
                val matchesScope = when {
                    allowedBucketIds != null -> item.bucketId == null || item.bucketId in allowedBucketIds
                    currentSettings.indexAllPhotos -> !item.isVideo || currentSettings.indexVideos
                    else -> {
                        if (item.isVideo) {
                            currentSettings.indexVideos
                        } else {
                            currentSettings.indexScreenshots
                        }
                    }
                }
                if (matchesScope) {
                    val cleanTitle = item.displayName
                        .substringBeforeLast('.')
                        .replace('_', ' ')
                        .replace('-', ' ')
                        .trim()
                    val looksLikeScreenshot = item.displayName.contains("screenshot", ignoreCase = true) ||
                        item.displayName.contains("screen_", ignoreCase = true)
                    val initialCategory = when {
                        item.isVideo -> "Videos"
                        looksLikeScreenshot -> "Screenshots"
                        else -> ""
                    }
                    newTrashedEntities.add(
                        ScreenshotEntity(
                            contentUri = item.contentUri,
                            displayName = item.displayName,
                            capturedAtMillis = item.capturedAtMillis,
                            indexedAtMillis = now,
                            ocrText = "",
                            aiSummary = cleanTitle.ifBlank { if (item.isVideo) "Video" else "Photo" },
                            category = initialCategory,
                            tags = if (item.isVideo) "video" else "",
                            width = item.width,
                            height = item.height,
                            mediaType = if (item.isVideo) {
                                ScreenshotEntity.MEDIA_TYPE_VIDEO
                            } else {
                                ScreenshotEntity.MEDIA_TYPE_IMAGE
                            },
                            durationMillis = item.durationMillis,
                            fileSizeBytes = item.fileSizeBytes,
                            bucketId = item.bucketId,
                            isTrashed = true,
                            trashedAt = item.trashedAtMillis
                        )
                    )
                }
            }
        }

        for ((id, trashedAt) in newlyTrashedExistingIds) {
            dao.markTrashed(listOf(id), trashedAt)
        }
        if (newTrashedEntities.isNotEmpty()) {
            dao.insertAllIgnore(newTrashedEntities)
        }
    }

    /**
     * Lightweight fallback triggered if a gallery thumbnail fails with FileNotFoundException:
     * verifies the underlying non-Lockbox URI on IO and prunes the Room/FTS entry if missing.
     */
    suspend fun pruneItemIfMissing(id: Long): Boolean = withContext(Dispatchers.IO) {
        val entity = dao.getById(id) ?: return@withContext false
        if (entity.isLocked) return@withContext false

        if (mediaScanner.isMediaUriAccessible(
                uriString = entity.contentUri,
                isVideoHint = entity.isVideo,
                includeTrashed = entity.isTrashed
            )
        ) {
            // If only a cached video thumbnail disappeared, clear stale thumbnailUri so Coil uses contentUri
            val thumb = entity.thumbnailUri
            if (!thumb.isNullOrBlank() && !mediaScanner.isMediaUriAccessible(thumb, false)) {
                dao.update(entity.copy(thumbnailUri = null))
            }
            return@withContext false
        }

        VideoKeyframeExtractor(context).deleteCachedThumbnail(entity.thumbnailUri)
        dao.deleteById(id)
        reconcilePersonClusters()
        VaultShotWidgetUpdater.requestRefreshAll(context)
        true
    }

    /**
     * Computes SHA-256 content hashes lazily ONLY for items sharing an identical
     * non-zero file size with at least one other item, enabling 100% accurate
     * byte-identical duplicate detection without unnecessary disk I/O.
     */
    suspend fun computeExactHashesForSameSizeItems(items: List<ScreenshotEntity>): Map<Long, String> =
        withContext(Dispatchers.IO) {
            val sizeGroups = items
                .filter { !it.isLocked && !it.isArchived && it.fileSizeBytes > 0L }
                .groupBy { it.fileSizeBytes }
                .values
                .filter { it.size >= 2 }

            if (sizeGroups.isEmpty()) return@withContext emptyMap()

            val result = HashMap<Long, String>()
            sizeGroups.forEach { group ->
                group.forEach { item ->
                    val cacheKey = "${item.id}:${item.fileSizeBytes}:${item.effectiveMediaUri}"
                    val sha = sha256Cache[cacheKey]
                        ?: PerceptualHasher.computeSha256(context, item.effectiveMediaUri)?.also {
                            sha256Cache[cacheKey] = it
                        }
                    if (!sha.isNullOrBlank()) {
                        result[item.id] = sha
                    }
                }
            }
            result
        }

    val smartCleanupResult: Flow<SmartCleanupResult> = combine(
        activeScreenshots,
        mediaIdsWithPeopleOrPets
    ) { activeItems, peopleIds ->
        evaluateSmartCleanupLocked(
            items = activeItems,
            peopleIds = peopleIds.toSet(),
            backfillSizes = false
        )
    }.flowOn(Dispatchers.IO)

    suspend fun scanSmartCleanupNow(backfillSizes: Boolean = true): SmartCleanupResult =
        withContext(Dispatchers.IO) {
            val activeItems = dao.getAllActiveOnce()
            val peopleIds = personClusterDao.getMediaIdsWithPeopleOrPetsOnce().toSet()
            evaluateSmartCleanupLocked(
                items = activeItems,
                peopleIds = peopleIds,
                backfillSizes = backfillSizes
            )
        }

    suspend fun dismissSmartCleanupItem(id: Long) = withContext(Dispatchers.IO) {
        dao.updateCleanupDismissed(id, true)
    }

    private suspend fun evaluateSmartCleanupLocked(
        items: List<ScreenshotEntity>,
        peopleIds: Set<Long>,
        backfillSizes: Boolean
    ): SmartCleanupResult {
        if (items.isEmpty()) return SmartCleanupResult()
        if (backfillSizes) {
            val missingSize = items.filter {
                it.fileSizeBytes <= 0L && it.mediaType == ScreenshotEntity.MEDIA_TYPE_IMAGE
            }
            if (missingSize.isNotEmpty()) {
                backfillMissingFileSizes(missingSize)
            }
        }
        val effectiveItems = if (backfillSizes) dao.getAllActiveOnce() else items
        val mediaPaths = runCatching { mediaScanner.queryImagePathsByContentUri() }
            .getOrDefault(emptyMap())
        val exactHashes = computeExactHashesForSameSizeItems(effectiveItems)
        return SmartCleanupDetector.detect(
            items = effectiveItems,
            mediaIdsWithPeopleOrPets = peopleIds,
            exactContentHashes = exactHashes,
            mediaPathsByUri = mediaPaths
        )
    }

    fun setDetailBrowseIds(ids: List<Long>) {
        _detailBrowseIds.value = ids
    }

    fun clearTransientExternalItem() {
        _transientExternalItem.value = null
    }

    fun observeById(id: Long): Flow<ScreenshotEntity?> {
        return if (id == EXTERNAL_VIEW_ITEM_ID) {
            transientExternalItem
        } else {
            dao.observeById(id)
        }
    }

    suspend fun indexEditedMediaCopy(
        savedUri: Uri,
        displayName: String,
        width: Int,
        height: Int,
        fileSizeBytes: Long,
        sourceItem: ScreenshotEntity?
    ): Long = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val uriString = savedUri.toString()
        val existing = dao.getByContentUri(uriString)
        if (existing != null) return@withContext existing.id

        val fastBitmap = RedactionRenderer.loadNormalizedBitmap(
            context = context,
            contentUri = uriString,
            maxDimension = FAST_INDEX_MAX_DIMENSION
        )
        var ocrText = ""
        var visualLabelList = emptyList<String>()
        var barcodeSummary = DetectedBarcodeSummary()
        var perceptualHash: Long? = null
        if (fastBitmap != null) {
            try {
                ocrText = ocrEngine.extractText(fastBitmap)
                visualLabelList = imageLabeler.extractLabels(fastBitmap)
                barcodeSummary = BarcodePassScanner.detectSummary(fastBitmap)
                perceptualHash = PerceptualHasher.computeDHash(fastBitmap)
            } finally {
                if (!fastBitmap.isRecycled) fastBitmap.recycle()
            }
        }

        val combinedOcr = buildString {
            if (ocrText.isNotBlank()) append(ocrText)
            if (barcodeSummary.detectedText.isNotBlank() &&
                !ocrText.contains(barcodeSummary.detectedText, ignoreCase = true)
            ) {
                if (isNotEmpty()) append('\n')
                append(barcodeSummary.detectedText)
            }
        }
        val analysis = heuristicAnalyzer.analyze(
            ocrText = combinedOcr,
            displayName = displayName,
            capturedAtMillis = now
        )
        val summary = when {
            combinedOcr.isNotBlank() -> analysis.summary
            visualLabelList.isNotEmpty() ->
                "Edited photo showing ${visualLabelList.take(4).joinToString(", ")}"
            sourceItem != null && sourceItem.aiSummary.isNotBlank() -> "Edited: ${sourceItem.aiSummary}"
            else -> "Edited in Pro Photo Studio"
        }
        val mergedTags = buildList {
            add("edited")
            addAll(barcodeSummary.tags)
            addAll(analysis.tags)
            addAll(visualLabelList.take(4))
        }.distinct().take(10)
        val sensitive = SensitiveContentClassifier.evaluate(
            ocrText = combinedOcr,
            displayName = displayName,
            summary = summary
        ).isSensitive

        val entity = ScreenshotEntity(
            contentUri = uriString,
            displayName = displayName,
            capturedAtMillis = now,
            indexedAtMillis = now,
            ocrText = combinedOcr,
            aiSummary = summary,
            category = sourceItem?.category ?: analysis.category.name,
            tags = mergedTags.joinToString(", "),
            expirationDateMillis = analysis.expirationDateMillis,
            expirationLabel = analysis.expirationLabel,
            reminderEnabled = false,
            reminderLeadHours = 24,
            isArchived = false,
            analyzedByLlm = false,
            width = width.coerceAtLeast(1),
            height = height.coerceAtLeast(1),
            mediaType = ScreenshotEntity.MEDIA_TYPE_IMAGE,
            isSensitive = sensitive,
            fileSizeBytes = fileSizeBytes,
            visualLabels = visualLabelList.joinToString(", "),
            perceptualHash = perceptualHash,
            userNote = sourceItem?.userNote,
            searchKeywords = sourceItem?.searchKeywords.orEmpty()
        )
        val insertedId = dao.upsert(entity)
        if (insertedId > 0L) {
            val activeCollections = collectionDao.getAllCollectionsOnce()
            autoSortItemIntoCollections(insertedId, entity, activeCollections)
        }
        insertedId
    }

    suspend fun indexEditedVideoCopy(
        savedUri: Uri,
        displayName: String,
        durationMillis: Long,
        fileSizeBytes: Long,
        sourceItem: ScreenshotEntity?
    ): Long = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val uriString = savedUri.toString()
        val existing = dao.getByContentUri(uriString)
        if (existing != null) return@withContext existing.id

        val keyframeExtractor = VideoKeyframeExtractor(context)
        val keyframe = keyframeExtractor.extractKeyframe(uriString, null)
        var ocrText = ""
        var visualLabelList = emptyList<String>()
        var barcodeSummary = DetectedBarcodeSummary()
        var perceptualHash: Long? = null
        if (keyframe != null) {
            try {
                ocrText = ocrEngine.extractText(keyframe.bitmap)
                visualLabelList = imageLabeler.extractLabels(keyframe.bitmap)
                barcodeSummary = BarcodePassScanner.detectSummary(keyframe.bitmap)
                perceptualHash = PerceptualHasher.computeDHash(keyframe.bitmap)
            } finally {
                if (!keyframe.bitmap.isRecycled) keyframe.bitmap.recycle()
            }
        }

        val resolvedDuration = durationMillis.takeIf { it > 0L } ?: (keyframe?.durationMillis ?: 0L)
        val combinedOcr = buildString {
            if (ocrText.isNotBlank()) append(ocrText)
            if (barcodeSummary.detectedText.isNotBlank() &&
                !ocrText.contains(barcodeSummary.detectedText, ignoreCase = true)
            ) {
                if (isNotEmpty()) append('\n')
                append(barcodeSummary.detectedText)
            }
        }
        val analysis = heuristicAnalyzer.analyze(
            ocrText = combinedOcr.ifBlank { displayName },
            displayName = displayName,
            capturedAtMillis = now
        )
        val summary = when {
            combinedOcr.isNotBlank() -> analysis.summary
            visualLabelList.isNotEmpty() ->
                "Edited video showing ${visualLabelList.take(3).joinToString(", ")}"
            sourceItem != null && sourceItem.aiSummary.isNotBlank() -> "Edited: ${sourceItem.aiSummary}"
            else -> "Edited in Pro Video Studio"
        }
        val mergedTags = buildList {
            add("video")
            add("edited")
            addAll(barcodeSummary.tags)
            addAll(analysis.tags)
            addAll(visualLabelList.take(4))
        }.distinct().take(10)
        val sensitive = SensitiveContentClassifier.evaluate(
            ocrText = combinedOcr,
            displayName = displayName,
            summary = summary
        ).isSensitive

        val entity = ScreenshotEntity(
            contentUri = uriString,
            displayName = displayName,
            capturedAtMillis = now,
            indexedAtMillis = now,
            ocrText = combinedOcr,
            aiSummary = summary,
            category = sourceItem?.category ?: analysis.category.name,
            tags = mergedTags.joinToString(", "),
            expirationDateMillis = analysis.expirationDateMillis,
            expirationLabel = analysis.expirationLabel,
            reminderEnabled = false,
            reminderLeadHours = 24,
            isArchived = false,
            analyzedByLlm = false,
            width = keyframe?.width ?: 1080,
            height = keyframe?.height ?: 1920,
            mediaType = ScreenshotEntity.MEDIA_TYPE_VIDEO,
            durationMillis = resolvedDuration,
            thumbnailUri = keyframe?.thumbnailUri,
            isSensitive = sensitive,
            fileSizeBytes = fileSizeBytes,
            visualLabels = visualLabelList.joinToString(", "),
            perceptualHash = perceptualHash,
            userNote = sourceItem?.userNote,
            searchKeywords = sourceItem?.searchKeywords.orEmpty()
        )
        val insertedId = dao.upsert(entity)
        if (insertedId > 0L) {
            val activeCollections = collectionDao.getAllCollectionsOnce()
            autoSortItemIntoCollections(insertedId, entity, activeCollections)
        }
        insertedId
    }

    suspend fun refreshOverwrittenMedia(
        item: ScreenshotEntity,
        width: Int,
        height: Int,
        fileSizeBytes: Long
    ) = withContext(Dispatchers.IO) {
        if (item.id == EXTERNAL_VIEW_ITEM_ID) return@withContext
        val fastBitmap = RedactionRenderer.loadNormalizedBitmap(
            context = context,
            contentUri = item.effectiveMediaUri,
            maxDimension = FAST_INDEX_MAX_DIMENSION
        )
        var ocrText = item.ocrText
        var visualLabels = item.visualLabels
        var perceptualHash = item.perceptualHash
        if (fastBitmap != null) {
            try {
                ocrText = ocrEngine.extractText(fastBitmap)
                val labels = imageLabeler.extractLabels(fastBitmap)
                if (labels.isNotEmpty()) {
                    visualLabels = labels.joinToString(", ")
                }
                perceptualHash = PerceptualHasher.computeDHash(fastBitmap)
            } finally {
                if (!fastBitmap.isRecycled) fastBitmap.recycle()
            }
        }
        val updated = item.copy(
            width = width.coerceAtLeast(1),
            height = height.coerceAtLeast(1),
            fileSizeBytes = fileSizeBytes.takeIf { it > 0L } ?: item.fileSizeBytes,
            indexedAtMillis = System.currentTimeMillis(),
            ocrText = ocrText,
            visualLabels = visualLabels,
            perceptualHash = perceptualHash
        )
        dao.update(updated)
    }

    suspend fun resolveOrCreateExternalViewItem(
        uri: Uri,
        mimeType: String?
    ): ScreenshotEntity = withContext(Dispatchers.IO) {
        val uriString = uri.toString()
        val existing = dao.getByContentUri(uriString)
        if (existing != null) {
            _transientExternalItem.value = null
            return@withContext existing
        }

        val resolvedMime = mimeType?.takeIf { it.isNotBlank() && !it.endsWith("/*") }
            ?: runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val displayName = resolveDisplayName(uri) ?: "External Media"
        val isVideo = isVideoMedia(uri, resolvedMime, displayName)
        val fileSize = resolveFileSize(uri)
        val now = System.currentTimeMillis()

        var width = 1080
        var height = 1920
        var durationMillis: Long? = null

        if (isVideo) {
            val retriever = MediaMetadataRetriever()
            runCatching {
                retriever.setDataSource(context, uri)
                durationMillis = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: width
                height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: height
            }
            runCatching { retriever.release() }
        } else {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeStream(stream, null, opts)
                    if (opts.outWidth > 0 && opts.outHeight > 0) {
                        width = opts.outWidth
                        height = opts.outHeight
                    }
                }
            }
        }

        val transient = ScreenshotEntity(
            id = EXTERNAL_VIEW_ITEM_ID,
            contentUri = uriString,
            displayName = displayName,
            capturedAtMillis = now,
            indexedAtMillis = now,
            ocrText = "",
            aiSummary = if (isVideo) "Opened video: $displayName" else "Opened image: $displayName",
            category = ScreenshotCategory.OTHER.name,
            tags = if (isVideo) "video, external" else "external",
            mediaType = if (isVideo) ScreenshotEntity.MEDIA_TYPE_VIDEO else ScreenshotEntity.MEDIA_TYPE_IMAGE,
            durationMillis = durationMillis,
            width = width,
            height = height,
            fileSizeBytes = fileSize
        )
        _transientExternalItem.value = transient
        transient
    }

    /**
     * Copies incoming shared URI(s) into app-private persistent storage (shared_media/),
     * runs fast on-device ML Kit OCR + Image Labeling + Barcode/QR + dHash + heuristics,
     * applies the user's chosen category and optional note, and saves them directly into Room.
     */
    suspend fun saveSharedMediaToVault(
        uris: List<Uri>,
        category: ScreenshotCategory = ScreenshotCategory.OTHER,
        customNote: String,
        categoryLabel: String? = null,
        collectionIds: Set<Long> = emptySet()
    ): List<Long> = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext emptyList()
        val sharedDir = sharedMediaDirectory()
        val keyframeExtractor = VideoKeyframeExtractor(context)
        val activeCollections = collectionDao.getAllCollectionsOnce()
        val savedIds = mutableListOf<Long>()

        uris.forEachIndexed { index, incomingUri ->
            val resolvedMime = runCatching { context.contentResolver.getType(incomingUri) }.getOrNull()
            val rawName = resolveDisplayName(incomingUri)
            val isVideo = isVideoMedia(incomingUri, resolvedMime, rawName)
            val ext = resolveExtension(rawName, resolvedMime, isVideo)
            val cleanBase = (rawName?.substringBeforeLast('.') ?: "shared_${System.currentTimeMillis()}")
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .take(48)
                .ifBlank { "shared_media" }
            val uniqueFileName = "${cleanBase}_${System.currentTimeMillis()}_$index.$ext"
            val destFile = File(sharedDir, uniqueFileName)

            val copied = runCatching {
                context.contentResolver.openInputStream(incomingUri)?.use { input ->
                    FileOutputStream(destFile).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                } != null && destFile.exists() && destFile.length() > 0L
            }.getOrDefault(false)

            if (!copied) {
                if (destFile.exists()) destFile.delete()
                return@forEachIndexed
            }

            val persistedUri = Uri.fromFile(destFile).toString()
            val displayName = rawName?.takeIf { it.isNotBlank() } ?: uniqueFileName
            val now = System.currentTimeMillis()
            val fileSize = destFile.length()
            val trimmedNote = customNote.trim()

            if (isVideo) {
                val keyframe = keyframeExtractor.extractKeyframe(persistedUri, null)
                var ocrText = ""
                var visualLabelList = emptyList<String>()
                var barcodeSummary = DetectedBarcodeSummary()
                var perceptualHash: Long? = null
                if (keyframe != null) {
                    try {
                        ocrText = ocrEngine.extractText(keyframe.bitmap)
                        visualLabelList = imageLabeler.extractLabels(keyframe.bitmap)
                        barcodeSummary = BarcodePassScanner.detectSummary(keyframe.bitmap)
                        perceptualHash = PerceptualHasher.computeDHash(keyframe.bitmap)
                    } finally {
                        keyframe.bitmap.recycle()
                    }
                }
                val resolvedDuration = keyframe?.durationMillis ?: 0L
                val combinedOcr = buildString {
                    if (ocrText.isNotBlank()) append(ocrText)
                    if (barcodeSummary.detectedText.isNotBlank() &&
                        !ocrText.contains(barcodeSummary.detectedText, ignoreCase = true)
                    ) {
                        if (isNotEmpty()) append('\n')
                        append(barcodeSummary.detectedText)
                    }
                }
                val analysis = heuristicAnalyzer.analyze(
                    ocrText = combinedOcr.ifBlank { trimmedNote.ifBlank { displayName } },
                    displayName = displayName,
                    capturedAtMillis = now
                )
                val summary = when {
                    trimmedNote.isNotBlank() -> trimmedNote
                    combinedOcr.isNotBlank() -> analysis.summary
                    visualLabelList.isNotEmpty() ->
                        "Shared video — ${visualLabelList.take(3).joinToString(", ")}"
                    else -> "Shared video: $displayName"
                }
                val mergedTags = buildList {
                    add("video")
                    add("shared")
                    addAll(barcodeSummary.tags)
                    addAll(analysis.tags)
                    addAll(visualLabelList.take(4))
                }.distinct().take(10)
                val sensitive = SensitiveContentClassifier.evaluate(
                    ocrText = combinedOcr,
                    displayName = displayName,
                    summary = summary
                ).isSensitive

                val entity = ScreenshotEntity(
                    contentUri = persistedUri,
                    displayName = displayName,
                    capturedAtMillis = now,
                    indexedAtMillis = now,
                    ocrText = combinedOcr,
                    aiSummary = summary,
                    category = categoryLabel?.trim()?.takeIf { it.isNotEmpty() } ?: category.name,
                    tags = mergedTags.joinToString(", "),
                    expirationDateMillis = analysis.expirationDateMillis,
                    expirationLabel = analysis.expirationLabel,
                    reminderEnabled = false,
                    reminderLeadHours = 24,
                    isArchived = false,
                    analyzedByLlm = false,
                    width = keyframe?.width ?: 1080,
                    height = keyframe?.height ?: 1920,
                    mediaType = ScreenshotEntity.MEDIA_TYPE_VIDEO,
                    durationMillis = resolvedDuration,
                    thumbnailUri = keyframe?.thumbnailUri,
                    isSensitive = sensitive,
                    lifespanType = ItemLifespan.PERMANENT.name,
                    selfDestructAtMillis = null,
                    fileSizeBytes = fileSize,
                    visualLabels = visualLabelList.joinToString(", "),
                    perceptualHash = perceptualHash,
                    userNote = trimmedNote.ifBlank { null }
                )
                val insertedId = dao.upsert(entity)
                if (insertedId > 0L) {
                    savedIds.add(insertedId)
                    autoSortItemIntoCollections(insertedId, entity, activeCollections)
                    collectionIds.forEach { colId ->
                        collectionDao.addMediaToCollection(
                            CollectionMediaCrossRef(collectionId = colId, screenshotId = insertedId)
                        )
                    }
                }
            } else {
                var width = 1080
                var height = 1920
                runCatching {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(destFile.absolutePath, opts)
                    if (opts.outWidth > 0 && opts.outHeight > 0) {
                        width = opts.outWidth
                        height = opts.outHeight
                    }
                }

                val fastBitmap = RedactionRenderer.loadNormalizedBitmap(
                    context = context,
                    contentUri = persistedUri,
                    maxDimension = FAST_INDEX_MAX_DIMENSION
                )
                var ocrText = ""
                var visualLabelList = emptyList<String>()
                var barcodeSummary = DetectedBarcodeSummary()
                var perceptualHash: Long? = null
                if (fastBitmap != null) {
                    try {
                        ocrText = ocrEngine.extractText(fastBitmap)
                        visualLabelList = imageLabeler.extractLabels(fastBitmap)
                        barcodeSummary = BarcodePassScanner.detectSummary(fastBitmap)
                        perceptualHash = PerceptualHasher.computeDHash(fastBitmap)
                    } finally {
                        if (!fastBitmap.isRecycled) fastBitmap.recycle()
                    }
                }

                val combinedOcr = buildString {
                    if (ocrText.isNotBlank()) append(ocrText)
                    if (barcodeSummary.detectedText.isNotBlank() &&
                        !ocrText.contains(barcodeSummary.detectedText, ignoreCase = true)
                    ) {
                        if (isNotEmpty()) append('\n')
                        append(barcodeSummary.detectedText)
                    }
                }
                val analysis = heuristicAnalyzer.analyze(
                    ocrText = combinedOcr.ifBlank { trimmedNote },
                    displayName = displayName,
                    capturedAtMillis = now
                )
                val summary = when {
                    trimmedNote.isNotBlank() -> trimmedNote
                    combinedOcr.isBlank() && visualLabelList.isNotEmpty() ->
                        "Shared photo showing ${visualLabelList.take(4).joinToString(", ")}"
                    else -> analysis.summary
                }
                val mergedTags = buildList {
                    add("shared")
                    addAll(barcodeSummary.tags)
                    addAll(analysis.tags)
                    addAll(visualLabelList.take(4))
                }.distinct().take(10)
                val sensitive = SensitiveContentClassifier.evaluate(
                    ocrText = combinedOcr,
                    displayName = displayName,
                    summary = summary
                ).isSensitive

                val entity = ScreenshotEntity(
                    contentUri = persistedUri,
                    displayName = displayName,
                    capturedAtMillis = now,
                    indexedAtMillis = now,
                    ocrText = combinedOcr,
                    aiSummary = summary,
                    category = categoryLabel?.trim()?.takeIf { it.isNotEmpty() } ?: category.name,
                    tags = mergedTags.joinToString(", "),
                    expirationDateMillis = analysis.expirationDateMillis,
                    expirationLabel = analysis.expirationLabel,
                    reminderEnabled = false,
                    reminderLeadHours = 24,
                    isArchived = false,
                    analyzedByLlm = false,
                    width = width,
                    height = height,
                    mediaType = ScreenshotEntity.MEDIA_TYPE_IMAGE,
                    durationMillis = null,
                    thumbnailUri = null,
                    isSensitive = sensitive,
                    lifespanType = ItemLifespan.PERMANENT.name,
                    selfDestructAtMillis = null,
                    fileSizeBytes = fileSize,
                    visualLabels = visualLabelList.joinToString(", "),
                    perceptualHash = perceptualHash,
                    userNote = trimmedNote.ifBlank { null }
                )
                val insertedId = dao.upsert(entity)
                if (insertedId > 0L) {
                    savedIds.add(insertedId)
                    autoSortItemIntoCollections(insertedId, entity, activeCollections)
                    collectionIds.forEach { colId ->
                        collectionDao.addMediaToCollection(
                            CollectionMediaCrossRef(collectionId = colId, screenshotId = insertedId)
                        )
                    }
                }
            }
        }

        if (savedIds.isNotEmpty()) {
            VaultShotWidgetUpdater.requestRefreshAll(context)
        }
        savedIds
    }

    suspend fun getScreenshotsByIds(ids: List<Long>): List<ScreenshotEntity> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptyList()
        val fetched = dao.getByIds(ids).associateBy { it.id }
        ids.mapNotNull { fetched[it] }
    }

    fun hasMediaPermission(): Boolean = mediaScanner.hasMediaPermission()

    fun hasVideoPermission(): Boolean = mediaScanner.hasVideoPermission()

    fun hasPermissionForEnabledSources(settings: VaultSettingsState): Boolean =
        mediaScanner.hasPermissionForEnabledSources(settings)

    suspend fun searchActive(query: String): List<ScreenshotEntity> = withContext(Dispatchers.IO) {
        val allActive = dao.getAllActiveOnce()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext allActive

        val peopleGroupingEnabled = preferences.settingsFlow.first().peopleGroupingEnabled
        val namedClusters = if (peopleGroupingEnabled) {
            personClusterDao.getNamedVisibleClustersOnce()
        } else {
            emptyList()
        }
        val parsed = PeopleSearchQueryParser.parse(trimmed, namedClusters)

        val momentsByMediaId = videoMomentDao.getAllActiveMomentsOnce().groupBy { it.mediaId }

        if (parsed.hasMatchedPeople) {
            val clusterIds = parsed.matchedClusterIds
            val matchedMediaIds = personClusterDao
                .getMediaIdsForAllClusters(clusterIds, clusterIds.size)
                .toHashSet()
            if (matchedMediaIds.isEmpty()) return@withContext emptyList()

            val remaining = parsed.remainingQuery.trim()
            if (remaining.isEmpty()) {
                return@withContext allActive
                    .filter { it.id in matchedMediaIds }
                    .sortedByDescending { it.capturedAtMillis }
            }

            val ftsQuery = SemanticSearchRanker.buildFtsQuery(remaining)
            val exactPhrase = remaining.lowercase(java.util.Locale.US)
            val ftsCandidates = if (ftsQuery.isNotEmpty()) {
                runCatching { dao.searchFtsOnce(ftsQuery, exactPhrase) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val keywordMatches = SemanticSearchRanker.rank(
                rawQuery = remaining,
                ftsCandidates = ftsCandidates,
                allActive = allActive,
                momentsByMediaId = momentsByMediaId
            )
            return@withContext keywordMatches.filter { it.id in matchedMediaIds }
        }

        val ftsQuery = SemanticSearchRanker.buildFtsQuery(trimmed)
        val exactPhrase = trimmed.lowercase(java.util.Locale.US)
        val ftsCandidates = if (ftsQuery.isNotEmpty()) {
            runCatching { dao.searchFtsOnce(ftsQuery, exactPhrase) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        SemanticSearchRanker.rank(
            rawQuery = trimmed,
            ftsCandidates = ftsCandidates,
            allActive = allActive,
            momentsByMediaId = momentsByMediaId
        )
    }

    /**
     * Sends a lightweight text-only query expansion request to the configured Cloud AI provider
     * (with session caching and silent offline fallback), runs local FTS4 on the expanded terms,
     * and returns deduplicated expanded-only matches ranked by keyword hits.
     *
     * When named People/Pets are detected in [query], expansion runs strictly on the remaining
     * non-name keywords and intersects results with photos containing all matched clusters.
     */
    suspend fun expandSearchQueryAndFindMatches(
        query: String,
        directMatches: List<ScreenshotEntity>
    ): AiSearchExpansionResult = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext AiSearchExpansionResult()

        val peopleGroupingEnabled = preferences.settingsFlow.first().peopleGroupingEnabled
        val namedClusters = if (peopleGroupingEnabled) {
            personClusterDao.getNamedVisibleClustersOnce()
        } else {
            emptyList()
        }
        val parsed = PeopleSearchQueryParser.parse(trimmed, namedClusters)

        val allowedMediaIds: Set<Long>? = if (parsed.hasMatchedPeople) {
            if (parsed.remainingQuery.isBlank()) {
                // Pure People/Pets query is answered strictly offline via Room intersection.
                return@withContext AiSearchExpansionResult()
            }
            val clusterIds = parsed.matchedClusterIds
            val ids = personClusterDao
                .getMediaIdsForAllClusters(clusterIds, clusterIds.size)
                .toHashSet()
            if (ids.isEmpty()) return@withContext AiSearchExpansionResult()
            ids
        } else {
            null
        }

        val effectiveKeywordQuery = if (parsed.hasMatchedPeople) {
            parsed.remainingQuery.trim()
        } else {
            trimmed
        }
        if (effectiveKeywordQuery.isEmpty()) {
            return@withContext AiSearchExpansionResult()
        }

        val config = preferences.settingsFlow.first().toCloudAiConfig()
        if (!config.isConfigured || !isDeviceOnline()) {
            return@withContext AiSearchExpansionResult()
        }

        val normalizedQuery = effectiveKeywordQuery.lowercase(java.util.Locale.US)
        val cacheKey = "${config.mode.name}:${config.effectiveIndexingModel}:$normalizedQuery"
        val expandedTerms = expandedQueryCache[cacheKey] ?: run {
            val fetched = cloudAiClient.expandSearchQuery(config, effectiveKeywordQuery)
                .getOrDefault(emptyList())
            if (fetched.isNotEmpty()) {
                if (expandedQueryCache.size >= MAX_EXPANDED_QUERY_CACHE) {
                    expandedQueryCache.clear()
                }
                expandedQueryCache[cacheKey] = fetched
            }
            fetched
        }

        if (expandedTerms.isEmpty()) {
            return@withContext AiSearchExpansionResult()
        }

        val expandedFtsQuery = SemanticSearchRanker.buildFtsQueryFromTerms(expandedTerms)
        val ftsCandidates = if (expandedFtsQuery.isNotEmpty()) {
            runCatching { dao.searchFtsOnce(expandedFtsQuery, "") }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val allActive = dao.getAllActiveOnce()
        val momentsByMediaId = videoMomentDao.getAllActiveMomentsOnce().groupBy { it.mediaId }
        val expandedOnly = SemanticSearchRanker.rankExpandedOnly(
            expandedTerms = expandedTerms,
            directMatches = directMatches,
            ftsCandidates = ftsCandidates,
            allActive = allActive,
            momentsByMediaId = momentsByMediaId
        ).let { matches ->
            if (allowedMediaIds != null) {
                matches.filter { it.id in allowedMediaIds }
            } else {
                matches
            }
        }
        AiSearchExpansionResult(
            expandedTerms = expandedTerms,
            expandedMatches = expandedOnly
        )
    }

    /**
     * Enqueues a single unique WorkManager foreground scan (ExistingWorkPolicy.KEEP by default)
     * so indexing runs smoothly in the background across app switches without duplicating.
     * Pass [replaceExisting] = true when media source toggles change to start a fresh scan right away.
     */
    fun enqueueBackgroundScan(replaceExisting: Boolean = false) {
        MediaIndexWorker.enqueueImmediate(context, replaceExisting = replaceExisting)
        appScope.launch {
            if (preferences.settingsFlow.first().peopleGroupingEnabled) {
                PeopleClusterWorker.enqueueImmediate(context)
            }
        }
    }

    /**
     * Enqueues a background WorkManager People & Pets scan using [ExistingWorkPolicy.REPLACE]
     * by default so stale/stuck jobs are replaced cleanly.
     */
    fun enqueuePeopleClustering(replaceExisting: Boolean = true) {
        appScope.launch {
            if (preferences.settingsFlow.first().peopleGroupingEnabled) {
                PeopleClusterWorker.enqueueImmediate(context, replaceExisting = replaceExisting)
            }
        }
    }

    /**
     * Runs a foreground People & Pets scan directly in [appScope] on `Dispatchers.Default`,
     * cancelling any pending/stuck WorkManager jobs immediately so the UI gets instant
     * step-by-step live progress without blocking on WorkManager's queue.
     */
    suspend fun startForegroundPeopleScan(
        replaceRunning: Boolean = false,
        forceRescanIfEmpty: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        if (!preferences.settingsFlow.first().peopleGroupingEnabled) {
            return@withContext false
        }
        PeopleScanEngine.startForegroundScan(
            context = context,
            database = VaultShotDatabase.getInstance(context),
            preferences = preferences,
            appScope = appScope,
            replaceRunning = replaceRunning,
            forceRescanIfEmpty = forceRescanIfEmpty
        )
        true
    }

    /**
     * User-initiated "Scan Now" action inside People & Pets. Cancels any stuck/pending WorkManager
     * jobs and runs the scan directly in [appScope] on `Dispatchers.Default`.
     */
    suspend fun triggerManualPeopleScan(): Boolean =
        startForegroundPeopleScan(replaceRunning = true, forceRescanIfEmpty = true)

    /**
     * Clears all unnamed People & Pets clusters, resets the `people_scanned` flag on all
     * non-Lockbox photos (keeping explicitly named groups intact), and immediately re-runs
     * the foreground scanner from scratch with the tightened filters.
     */
    suspend fun resetUnnamedPeopleAndRescan(): Boolean = withContext(Dispatchers.IO) {
        if (!preferences.settingsFlow.first().peopleGroupingEnabled) {
            return@withContext false
        }
        PeopleScanEngine.stopForegroundScan(clearError = true)
        PeopleClusterWorker.cancel(context)

        val db = VaultShotDatabase.getInstance(context)
        db.withTransaction {
            personClusterDao.deleteAllUnnamedClusters()
            dao.resetAllPeopleScanned()
        }
        reconcilePersonClusters()

        PeopleScanEngine.startForegroundScan(
            context = context,
            database = db,
            preferences = preferences,
            appScope = appScope,
            replaceRunning = true,
            forceRescanIfEmpty = false
        )
        true
    }

    /**
     * Stops any active foreground or immediate WorkManager People & Pets scan cleanly.
     */
    fun cancelPeopleClustering() {
        PeopleClusterWorker.cancel(context)
    }

    /**
     * Cancels any active background media indexing job.
     */
    fun cancelIndexing() {
        MediaIndexWorker.cancelIndexing(context)
        PeopleClusterWorker.cancel(context)
    }

    fun observeMediaForCluster(clusterId: Long): Flow<List<ScreenshotEntity>> =
        personClusterDao.observeMediaForCluster(clusterId)

    fun observePersonClusterWithCover(clusterId: Long): Flow<PersonClusterWithCover?> =
        personClusterDao.observeClusterWithCoverById(clusterId)

    fun observeClustersForMedia(mediaId: Long): Flow<List<PersonClusterWithCover>> =
        personClusterDao.observeClustersForMedia(mediaId)

    suspend fun renamePersonCluster(clusterId: Long, name: String?) = withContext(Dispatchers.IO) {
        personClusterDao.updateClusterName(clusterId, name?.trim()?.takeIf { it.isNotEmpty() })
    }

    suspend fun setPersonClusterHidden(clusterId: Long, hidden: Boolean) = withContext(Dispatchers.IO) {
        personClusterDao.updateClusterHidden(clusterId, hidden)
    }

    suspend fun removePhotosFromCluster(
        clusterId: Long,
        mediaIds: List<Long>
    ): Int = withContext(Dispatchers.IO) {
        personClusterDao.removeMediaFromClusterAtomic(clusterId, mediaIds)
    }

    suspend fun addPhotosToCluster(
        clusterId: Long,
        mediaIds: List<Long>
    ): Int = withContext(Dispatchers.IO) {
        personClusterDao.addMediaToClusterAtomic(clusterId, mediaIds)
    }

    suspend fun deletePersonCluster(clusterId: Long): Boolean = withContext(Dispatchers.IO) {
        personClusterDao.deleteClusterAtomic(clusterId)
    }

    /**
     * Combines all [com.vaultshot.app.data.local.MediaPersonCrossRef] rows from [sourceClusterId] into
     * [targetClusterId], updates the target's weighted centroid and photo count, and deletes
     * [sourceClusterId].
     */
    suspend fun mergePersonClusters(
        targetClusterId: Long,
        sourceClusterId: Long
    ): Boolean = withContext(Dispatchers.IO) {
        if (targetClusterId == sourceClusterId) return@withContext false
        val target = personClusterDao.getClusterById(targetClusterId) ?: return@withContext false
        val source = personClusterDao.getClusterById(sourceClusterId) ?: return@withContext false

        val targetVec = EmbeddingMath.bytesToFloatArray(target.centroidEmbedding)
        val sourceVec = EmbeddingMath.bytesToFloatArray(source.centroidEmbedding)
        val mergedVec = EmbeddingMath.mergeCentroids(
            centroidA = targetVec,
            countA = target.photoCount,
            centroidB = sourceVec,
            countB = source.photoCount
        )
        val mergedBytes = if (mergedVec.isNotEmpty()) {
            EmbeddingMath.floatArrayToBytes(mergedVec)
        } else {
            target.centroidEmbedding
        }
        val targetName = target.name?.trim()?.takeIf { it.isNotEmpty() }
        val sourceName = source.name?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedName = if (targetName == null && sourceName != null) sourceName else null

        personClusterDao.mergeClustersAtomic(
            targetClusterId = targetClusterId,
            sourceClusterId = sourceClusterId,
            mergedCentroid = mergedBytes,
            resolvedName = resolvedName
        )
    }

    /**
     * Reconciles cluster photo counts and cover photos after photos are deleted or moved into Lockbox.
     */
    suspend fun reconcilePersonClusters(clusterIds: Collection<Long>? = null) = withContext(Dispatchers.IO) {
        val clustersToCheck = if (clusterIds != null) {
            clusterIds.distinct().mapNotNull { personClusterDao.getClusterById(it) }
        } else {
            personClusterDao.getAllClustersOnce()
        }
        for (cluster in clustersToCheck) {
            val remainingCount = personClusterDao.countNonLockedPhotosInCluster(cluster.id)
            if (remainingCount <= 0) {
                personClusterDao.deleteClusterById(cluster.id)
            } else {
                if (remainingCount != cluster.photoCount) {
                    personClusterDao.updatePhotoCount(cluster.id, remainingCount)
                }
                val coverStillPresent = dao.getById(cluster.coverMediaId)?.let { !it.isLocked && !it.isTrashed } == true
                if (!coverStillPresent) {
                    val replacement = personClusterDao.getLatestNonLockedCrossRefForCluster(cluster.id)
                    if (replacement != null) {
                        personClusterDao.updateCover(
                            clusterId = cluster.id,
                            coverMediaId = replacement.mediaId,
                            coverFaceBox = replacement.faceBox
                        )
                    }
                }
            }
        }
    }

    /**
     * Fast-only bulk media indexing pipeline called by [MediaIndexWorker].
     *
     * Runs strictly fast on-device ML Kit (Text Recognition OCR, Image Labeling, Barcode/QR),
     * 64-bit dHash, and lightweight local regex/heuristics. Never invokes Cloud AI during bulk scanning.
     */
    suspend fun scanAndIndexDeviceMediaFast(
        isCancelled: () -> Boolean = { false },
        onProgress: suspend (current: Int, total: Int, label: String) -> Unit = { _, _, _ -> }
    ): Int = withContext(Dispatchers.IO) {
        val currentSettings = preferences.settingsFlow.first()
        val anySourceEnabled = if (currentSettings.useMonitoredFolders) {
            currentSettings.monitoredBucketIds.isNotEmpty()
        } else {
            currentSettings.indexScreenshots ||
                currentSettings.indexAllPhotos ||
                currentSettings.indexVideos
        }
        if (!anySourceEnabled || !mediaScanner.hasPermissionForEnabledSources(currentSettings)) {
            return@withContext 0
        }

        val scanLabel = when {
            currentSettings.useMonitoredFolders -> {
                val count = currentSettings.monitoredBucketIds.size
                if (count == 1) {
                    val singleName = currentSettings.monitoredFolderNames.firstOrNull() ?: "selected folder"
                    "Scanning $singleName…"
                } else {
                    "Scanning $count monitored folders…"
                }
            }
            currentSettings.indexAllPhotos && currentSettings.indexVideos -> "Scanning photos & videos…"
            currentSettings.indexAllPhotos -> "Scanning photo library…"
            currentSettings.indexVideos && !currentSettings.indexScreenshots -> "Scanning videos…"
            currentSettings.indexVideos -> "Scanning screenshots & videos…"
            else -> "Scanning Screenshots folder…"
        }

        onProgress(0, 0, scanLabel)

        val keyframeExtractor = VideoKeyframeExtractor(context)
        var indexedCount = 0
        try {
            if (isCancelled()) throw CancellationException("Indexing cancelled")

            pruneDeletedGhostItems()
            backfillMissingBucketIds()
            val existingUris = dao.getAllContentUris().toSet()
            val allowedBucketIds = if (currentSettings.useMonitoredFolders) {
                currentSettings.monitoredBucketIds
            } else {
                null
            }
            val newItems = mediaScanner.scanNewMedia(
                alreadyIndexedUris = existingUris,
                includeScreenshots = currentSettings.indexScreenshots,
                includeAllPhotos = currentSettings.indexAllPhotos,
                includeVideos = currentSettings.indexVideos,
                allowedBucketIds = allowedBucketIds
            )
            val total = newItems.size
            if (total == 0) {
                preferences.setLastScanMillis(System.currentTimeMillis())
                return@withContext 0
            }

            val activeCollections = collectionDao.getAllCollectionsOnce()

            newItems.forEachIndexed { index, item ->
                if (isCancelled()) {
                    throw CancellationException("Indexing cancelled by user")
                }

                val itemKind = if (item.isVideo) "video" else "item"
                onProgress(
                    index,
                    total,
                    "Indexing $itemKind ${index + 1} of $total…"
                )

                if (item.isVideo) {
                    val keyframe = keyframeExtractor.extractKeyframe(item.contentUri, item.durationMillis)
                    var ocrText = ""
                    var visualLabelList = emptyList<String>()
                    var barcodeSummary = DetectedBarcodeSummary()
                    var perceptualHash: Long? = null
                    if (keyframe != null) {
                        try {
                            ocrText = ocrEngine.extractText(keyframe.bitmap)
                            visualLabelList = imageLabeler.extractLabels(keyframe.bitmap)
                            barcodeSummary = BarcodePassScanner.detectSummary(keyframe.bitmap)
                            perceptualHash = PerceptualHasher.computeDHash(keyframe.bitmap)
                        } finally {
                            keyframe.bitmap.recycle()
                        }
                    }

                    val resolvedDuration = keyframe?.durationMillis ?: item.durationMillis ?: 0L
                    val durationFormatted = com.vaultshot.app.ui.util.DateFormatters.formatDuration(resolvedDuration)
                    val dateFormatted = com.vaultshot.app.ui.util.DateFormatters.formatShortDate(item.capturedAtMillis)
                    val cleanTitle = item.displayName.substringBeforeLast('.')
                        .replace('_', ' ')
                        .replace('-', ' ')
                        .trim()

                    val combinedOcr = buildString {
                        if (ocrText.isNotBlank()) append(ocrText)
                        if (barcodeSummary.detectedText.isNotBlank() &&
                            !ocrText.contains(barcodeSummary.detectedText, ignoreCase = true)
                        ) {
                            if (isNotEmpty()) append('\n')
                            append(barcodeSummary.detectedText)
                        }
                    }

                    val heuristicInput = combinedOcr.ifBlank {
                        val labelsHint = visualLabelList.take(5).joinToString(", ")
                        if (labelsHint.isNotEmpty()) {
                            "Video $cleanTitle ($durationFormatted) showing $labelsHint recorded $dateFormatted"
                        } else {
                            "Video $cleanTitle ($durationFormatted) recorded $dateFormatted"
                        }
                    }

                    // Fast-only local heuristics — never calls Cloud AI during bulk scanning
                    val analysis = heuristicAnalyzer.analyze(
                        ocrText = heuristicInput,
                        displayName = item.displayName,
                        capturedAtMillis = item.capturedAtMillis
                    )

                    val resolvedCategory = if (
                        barcodeSummary.hasQrOrPass && analysis.category == ScreenshotCategory.OTHER
                    ) {
                        ScreenshotCategory.TICKETS_EVENTS
                    } else {
                        analysis.category
                    }

                    val summary = if (combinedOcr.isNotBlank()) {
                        analysis.summary
                    } else if (visualLabelList.isNotEmpty()) {
                        "Video ($durationFormatted) — ${visualLabelList.take(3).joinToString(", ")} • $dateFormatted"
                    } else {
                        "Video ($durationFormatted) — ${cleanTitle.ifBlank { item.displayName }} • $dateFormatted"
                    }

                    val mergedTags = buildList {
                        add("video")
                        addAll(barcodeSummary.tags)
                        addAll(analysis.tags)
                        addAll(visualLabelList.take(4))
                        cleanTitle.split(" ")
                            .map { it.lowercase().filter(Char::isLetterOrDigit) }
                            .filter { it.length >= 3 }
                            .take(3)
                            .forEach { add(it) }
                    }.distinct().take(10)

                    val sensitive = SensitiveContentClassifier.evaluate(
                        ocrText = combinedOcr,
                        displayName = item.displayName,
                        summary = summary
                    ).isSensitive

                    val lifespan = LifespanClassifier.classify(
                        ocrText = combinedOcr,
                        displayName = item.displayName,
                        summary = summary,
                        category = resolvedCategory,
                        detectedExpirationMillis = analysis.expirationDateMillis,
                        capturedAtMillis = item.capturedAtMillis
                    )

                    val entity = ScreenshotEntity(
                        contentUri = item.contentUri,
                        displayName = item.displayName,
                        capturedAtMillis = item.capturedAtMillis,
                        indexedAtMillis = System.currentTimeMillis(),
                        ocrText = combinedOcr,
                        aiSummary = summary,
                        category = resolvedCategory.name,
                        tags = mergedTags.joinToString(", "),
                        expirationDateMillis = analysis.expirationDateMillis,
                        expirationLabel = analysis.expirationLabel,
                        reminderEnabled = false,
                        reminderLeadHours = 24,
                        isArchived = false,
                        analyzedByLlm = false,
                        width = keyframe?.width ?: item.width,
                        height = keyframe?.height ?: item.height,
                        mediaType = ScreenshotEntity.MEDIA_TYPE_VIDEO,
                        durationMillis = resolvedDuration,
                        thumbnailUri = keyframe?.thumbnailUri,
                        isSensitive = sensitive,
                        lifespanType = lifespan.lifespan.name,
                        selfDestructAtMillis = lifespan.selfDestructAtMillis,
                        fileSizeBytes = item.fileSizeBytes,
                        visualLabels = visualLabelList.joinToString(", "),
                        perceptualHash = perceptualHash,
                        bucketId = item.bucketId
                    )
                    val insertedId = dao.upsert(entity)
                    val resolvedId = if (insertedId > 0L) {
                        insertedId
                    } else {
                        dao.getByContentUri(entity.contentUri)?.id ?: 0L
                    }
                    if (resolvedId > 0L && activeCollections.isNotEmpty()) {
                        autoSortItemIntoCollections(resolvedId, entity, activeCollections)
                    }
                } else {
                    // Single-pass bitmap decode for OCR + Image Labeling + Barcode/QR + 64-bit dHash
                    val fastBitmap = RedactionRenderer.loadNormalizedBitmap(
                        context = context,
                        contentUri = item.contentUri,
                        maxDimension = FAST_INDEX_MAX_DIMENSION
                    )
                    var ocrText = ""
                    var visualLabelList = emptyList<String>()
                    var barcodeSummary = DetectedBarcodeSummary()
                    var perceptualHash: Long? = null

                    if (fastBitmap != null) {
                        try {
                            ocrText = ocrEngine.extractText(fastBitmap)
                            visualLabelList = imageLabeler.extractLabels(fastBitmap)
                            barcodeSummary = BarcodePassScanner.detectSummary(fastBitmap)
                            perceptualHash = PerceptualHasher.computeDHash(fastBitmap)
                        } finally {
                            if (!fastBitmap.isRecycled) {
                                fastBitmap.recycle()
                            }
                        }
                    } else {
                        ocrText = ocrEngine.extractText(item.contentUri)
                        visualLabelList = imageLabeler.extractLabels(item.contentUri)
                        perceptualHash = PerceptualHasher.computeDHash(context, item.contentUri)
                    }

                    val combinedOcr = buildString {
                        if (ocrText.isNotBlank()) append(ocrText)
                        if (barcodeSummary.detectedText.isNotBlank() &&
                            !ocrText.contains(barcodeSummary.detectedText, ignoreCase = true)
                        ) {
                            if (isNotEmpty()) append('\n')
                            append(barcodeSummary.detectedText)
                        }
                    }

                    // Fast-only local heuristics — never calls Cloud AI during bulk scanning
                    val analysis = heuristicAnalyzer.analyze(
                        ocrText = combinedOcr,
                        displayName = item.displayName,
                        capturedAtMillis = item.capturedAtMillis
                    )

                    val resolvedCategory = if (
                        barcodeSummary.hasQrOrPass && analysis.category == ScreenshotCategory.OTHER
                    ) {
                        ScreenshotCategory.TICKETS_EVENTS
                    } else {
                        analysis.category
                    }

                    val mergedTags = buildList {
                        addAll(barcodeSummary.tags)
                        addAll(analysis.tags)
                        addAll(visualLabelList.take(4))
                    }.distinct().take(10)

                    val summary = when {
                        combinedOcr.isBlank() && barcodeSummary.hasQrOrPass ->
                            "QR / Pass image" + if (visualLabelList.isNotEmpty()) {
                                " — ${visualLabelList.take(3).joinToString(", ")}"
                            } else {
                                ""
                            }
                        combinedOcr.isBlank() && visualLabelList.isNotEmpty() ->
                            "Photo showing ${visualLabelList.take(4).joinToString(", ")}"
                        else -> analysis.summary
                    }

                    val sensitive = SensitiveContentClassifier.evaluate(
                        ocrText = combinedOcr,
                        displayName = item.displayName,
                        summary = summary
                    ).isSensitive

                    val lifespan = LifespanClassifier.classify(
                        ocrText = combinedOcr,
                        displayName = item.displayName,
                        summary = summary,
                        category = resolvedCategory,
                        detectedExpirationMillis = analysis.expirationDateMillis,
                        capturedAtMillis = item.capturedAtMillis
                    )

                    val entity = ScreenshotEntity(
                        contentUri = item.contentUri,
                        displayName = item.displayName,
                        capturedAtMillis = item.capturedAtMillis,
                        indexedAtMillis = System.currentTimeMillis(),
                        ocrText = combinedOcr,
                        aiSummary = summary,
                        category = resolvedCategory.name,
                        tags = mergedTags.joinToString(", "),
                        expirationDateMillis = analysis.expirationDateMillis,
                        expirationLabel = analysis.expirationLabel,
                        reminderEnabled = false,
                        reminderLeadHours = 24,
                        isArchived = false,
                        analyzedByLlm = false,
                        width = item.width,
                        height = item.height,
                        mediaType = ScreenshotEntity.MEDIA_TYPE_IMAGE,
                        durationMillis = null,
                        thumbnailUri = null,
                        isSensitive = sensitive,
                        lifespanType = lifespan.lifespan.name,
                        selfDestructAtMillis = lifespan.selfDestructAtMillis,
                        fileSizeBytes = item.fileSizeBytes,
                        visualLabels = visualLabelList.joinToString(", "),
                        perceptualHash = perceptualHash,
                        bucketId = item.bucketId
                    )
                    val insertedId = dao.upsert(entity)
                    val resolvedId = if (insertedId > 0L) {
                        insertedId
                    } else {
                        dao.getByContentUri(entity.contentUri)?.id ?: 0L
                    }
                    if (resolvedId > 0L && activeCollections.isNotEmpty()) {
                        autoSortItemIntoCollections(resolvedId, entity, activeCollections)
                    }
                }

                indexedCount++
                onProgress(
                    indexedCount,
                    total,
                    "Indexed $indexedCount of $total…"
                )
            }

            preferences.setLastScanMillis(System.currentTimeMillis())
            indexedCount
        } finally {
            if (indexedCount > 0) {
                preferences.setLastScanMillis(System.currentTimeMillis())
                VaultShotWidgetUpdater.requestRefreshAll(context)
            }
        }
    }

    suspend fun updateCategory(id: Long, newCategory: ScreenshotCategory) = withContext(Dispatchers.IO) {
        val current = dao.getById(id) ?: return@withContext
        dao.update(current.copy(category = newCategory.name))
        VaultShotWidgetUpdater.requestRefreshAll(context)
    }

    suspend fun updateCategoryLabel(id: Long, categoryLabel: String) = withContext(Dispatchers.IO) {
        val current = dao.getById(id) ?: return@withContext
        val normalized = com.vaultshot.app.data.model.DynamicCategoryHelper.normalizeDisplayCategory(categoryLabel)
            ?: ScreenshotCategory.OTHER.name
        dao.update(current.copy(category = normalized))
        VaultShotWidgetUpdater.requestRefreshAll(context)
    }

    suspend fun updateCategoryLabelBatch(ids: List<Long>, categoryLabel: String) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        val normalized = com.vaultshot.app.data.model.DynamicCategoryHelper.normalizeDisplayCategory(categoryLabel)
            ?: ScreenshotCategory.OTHER.name
        val items = dao.getByIds(ids)
        items.forEach { current ->
            dao.update(current.copy(category = normalized))
        }
        VaultShotWidgetUpdater.requestRefreshAll(context)
    }

    suspend fun updateSummary(id: Long, newSummary: String) = withContext(Dispatchers.IO) {
        val current = dao.getById(id) ?: return@withContext
        if (newSummary.isNotBlank()) {
            dao.update(current.copy(aiSummary = newSummary.trim()))
            VaultShotWidgetUpdater.requestRefreshAll(context)
        }
    }

    suspend fun updateUserNote(id: Long, note: String?) = withContext(Dispatchers.IO) {
        if (id == EXTERNAL_VIEW_ITEM_ID) return@withContext
        val normalized = note?.trim()?.takeIf { it.isNotEmpty() }
        dao.updateUserNote(id, normalized)
    }

    suspend fun queryDeviceFolders(): List<DeviceMediaFolder> = mediaScanner.queryDeviceFolders()

    suspend fun backfillMissingBucketIds() = withContext(Dispatchers.IO) {
        val allActive = dao.getAllActiveOnce()
        val missing = allActive.filter { it.bucketId == null && it.contentUri.startsWith("content://") }
        if (missing.isEmpty()) return@withContext
        val uriToBucket = mediaScanner.queryBucketIdsByContentUri()
        if (uriToBucket.isEmpty()) return@withContext
        missing.forEach { entity ->
            val bucketId = uriToBucket[entity.contentUri]
            if (bucketId != null) {
                dao.updateBucketId(entity.id, bucketId)
            }
        }
    }

    suspend fun updateMonitoredFolders(
        useCustomFilter: Boolean,
        bucketIds: Set<String>,
        folderNames: Set<String>,
        triggerScan: Boolean = true
    ) = withContext(Dispatchers.IO) {
        preferences.setMonitoredFolders(
            useCustomFilter = useCustomFilter,
            bucketIds = bucketIds,
            folderNames = folderNames
        )
        if (useCustomFilter) {
            backfillMissingBucketIds()
            if (triggerScan && bucketIds.isNotEmpty()) {
                val current = preferences.settingsFlow.first()
                if (!current.hasCompletedInitialSetup) {
                    completeInitialSetup()
                }
                enqueueBackgroundScan(replaceExisting = true)
            }
        } else if (triggerScan) {
            enqueueBackgroundScan(replaceExisting = true)
        }
    }

    suspend fun updateFoldersAndAiAnalysis(
        useCustomGalleryFilter: Boolean,
        galleryBucketIds: Set<String>,
        galleryFolderNames: Set<String>,
        useCustomAiFilter: Boolean,
        aiAnalyzedBucketIds: Set<String>,
        triggerScan: Boolean = true
    ) = withContext(Dispatchers.IO) {
        preferences.setFoldersAndAiAnalysis(
            useCustomGalleryFilter = useCustomGalleryFilter,
            galleryBucketIds = galleryBucketIds,
            galleryFolderNames = galleryFolderNames,
            useCustomAiFilter = useCustomAiFilter,
            aiAnalyzedBucketIds = aiAnalyzedBucketIds
        )
        if (useCustomGalleryFilter || useCustomAiFilter) {
            backfillMissingBucketIds()
        }
        if (triggerScan && (!useCustomGalleryFilter || galleryBucketIds.isNotEmpty())) {
            val current = preferences.settingsFlow.first()
            if (!current.hasCompletedInitialSetup) {
                completeInitialSetup()
            }
            enqueueBackgroundScan(replaceExisting = true)
            if (current.smartAiIndexingEnabled && current.isCloudAiConfigured) {
                CloudAiIndexManager.start(context)
            }
        }
    }

    fun observeCollectionIdsForMedia(screenshotId: Long): Flow<List<Long>> =
        collectionDao.observeCollectionIdsForMedia(screenshotId)

    suspend fun createCollection(
        name: String,
        iconKey: String,
        colorHex: Long,
        autoSortKeywords: String,
        applyToExisting: Boolean = true
    ): Pair<Long, Int> = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Collection name cannot be empty" }
        val entity = CustomCollectionEntity(
            name = cleanName,
            iconKey = iconKey,
            colorHex = colorHex,
            autoSortKeywords = normalizeKeywordsCsv(autoSortKeywords)
        )
        val id = collectionDao.insertCollection(entity)
        val created = entity.copy(id = id)
        val matchedCount = if (applyToExisting && created.keywordList.isNotEmpty()) {
            applyCollectionAutoSortToExisting(created)
        } else {
            0
        }
        id to matchedCount
    }

    suspend fun updateCollection(
        collection: CustomCollectionEntity,
        applyToExisting: Boolean = true
    ): Int = withContext(Dispatchers.IO) {
        val cleaned = collection.copy(
            name = collection.name.trim(),
            autoSortKeywords = normalizeKeywordsCsv(collection.autoSortKeywords)
        )
        collectionDao.updateCollection(cleaned)
        if (applyToExisting && cleaned.keywordList.isNotEmpty()) {
            applyCollectionAutoSortToExisting(cleaned)
        } else {
            0
        }
    }

    suspend fun deleteCollection(collectionId: Long) = withContext(Dispatchers.IO) {
        collectionDao.deleteCollectionById(collectionId)
    }

    suspend fun toggleMediaInCollection(
        collectionId: Long,
        screenshotId: Long,
        currentlyInCollection: Boolean
    ) = withContext(Dispatchers.IO) {
        if (screenshotId == EXTERNAL_VIEW_ITEM_ID) return@withContext
        if (currentlyInCollection) {
            collectionDao.removeMediaFromCollection(collectionId, screenshotId)
            collectionDao.insertExclusions(
                listOf(
                    ExcludedCollectionMediaEntity(
                        collectionId = collectionId,
                        screenshotId = screenshotId
                    )
                )
            )
        } else {
            collectionDao.deleteExclusions(collectionId, listOf(screenshotId))
            collectionDao.addMediaToCollection(
                CollectionMediaCrossRef(
                    collectionId = collectionId,
                    screenshotId = screenshotId
                )
            )
        }
    }

    suspend fun addMediaItemsToCollection(
        collectionId: Long,
        screenshotIds: List<Long>
    ) = withContext(Dispatchers.IO) {
        val cleanIds = screenshotIds.filter { it > 0L }.distinct()
        if (cleanIds.isEmpty()) return@withContext
        cleanIds.chunked(500).forEach { chunk ->
            collectionDao.deleteExclusions(collectionId, chunk)
            collectionDao.addMediaToCollections(
                chunk.map { id ->
                    CollectionMediaCrossRef(
                        collectionId = collectionId,
                        screenshotId = id
                    )
                }
            )
        }
    }

    suspend fun removeMediaItemsFromCollection(
        collectionId: Long,
        screenshotIds: List<Long>
    ) = withContext(Dispatchers.IO) {
        val cleanIds = screenshotIds.filter { it > 0L }.distinct()
        if (cleanIds.isEmpty()) return@withContext
        val now = System.currentTimeMillis()
        cleanIds.chunked(500).forEach { chunk ->
            collectionDao.removeMediaBatchFromCollection(collectionId, chunk)
            collectionDao.insertExclusions(
                chunk.map { id ->
                    ExcludedCollectionMediaEntity(
                        collectionId = collectionId,
                        screenshotId = id,
                        excludedAtMillis = now
                    )
                }
            )
        }
    }

    suspend fun restoreCategoryLabelsByItem(previousCategoriesById: Map<Long, String>) =
        withContext(Dispatchers.IO) {
            if (previousCategoriesById.isEmpty()) return@withContext
            val items = dao.getByIds(previousCategoriesById.keys.toList())
            items.forEach { current ->
                val prev = previousCategoriesById[current.id] ?: return@forEach
                dao.update(current.copy(category = prev))
            }
            VaultShotWidgetUpdater.requestRefreshAll(context)
        }

    private suspend fun applyCollectionAutoSortToExisting(collection: CustomCollectionEntity): Int {
        if (collection.keywordList.isEmpty()) return 0
        val activeItems = dao.getAllActiveOnce()
        val excludedIds = collectionDao.getExcludedScreenshotIdsForCollectionOnce(collection.id).toHashSet()
        val matchingRefs = activeItems
            .filter { item ->
                item.id !in excludedIds &&
                    collection.matchesMedia(
                        ocrText = item.ocrText,
                        tags = item.tags,
                        summary = item.aiSummary,
                        userNote = item.userNote
                    )
            }
            .map { item ->
                CollectionMediaCrossRef(
                    collectionId = collection.id,
                    screenshotId = item.id
                )
            }
        if (matchingRefs.isNotEmpty()) {
            collectionDao.addMediaToCollections(matchingRefs)
        }
        return matchingRefs.size
    }

    private suspend fun autoSortItemIntoCollections(
        screenshotId: Long,
        entity: ScreenshotEntity,
        collections: List<CustomCollectionEntity>
    ) {
        if (screenshotId <= 0L || collections.isEmpty()) return
        val excludedColIds = collectionDao.getExcludedCollectionIdsForMediaOnce(screenshotId).toHashSet()
        val matchingRefs = collections
            .filter { col ->
                col.id !in excludedColIds &&
                    col.matchesMedia(
                        ocrText = entity.ocrText,
                        tags = entity.tags,
                        summary = entity.aiSummary,
                        userNote = entity.userNote
                    )
            }
            .map { col ->
                CollectionMediaCrossRef(
                    collectionId = col.id,
                    screenshotId = screenshotId
                )
            }
        if (matchingRefs.isNotEmpty()) {
            collectionDao.addMediaToCollections(matchingRefs)
        }
    }

    private fun normalizeKeywordsCsv(raw: String): String {
        return raw.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .joinToString(", ")
    }

    suspend fun currentCloudAiConfig(): CloudAiConfig =
        preferences.settingsFlow.first().toCloudAiConfig()

    fun getCloudAiClient(): CloudAiClient = cloudAiClient

    suspend fun testCloudAiConnection(config: CloudAiConfig): Result<String> {
        return cloudAiClient.testConnection(config)
    }

    suspend fun saveCloudAiConfiguration(
        mode: AiProviderMode,
        otherPreset: OtherAiProviderPreset,
        apiKey: String,
        verified: Boolean,
        indexingModel: String,
        askModel: String,
        customBaseUrl: String,
        indexingBatchSize: Int = com.vaultshot.app.data.preferences.AiIndexingBatchSizeOption.AUTO.value
    ) {
        preferences.saveAiConfiguration(
            mode = mode,
            otherPreset = otherPreset,
            apiKey = apiKey,
            verified = verified,
            indexingModel = indexingModel,
            askModel = askModel,
            customBaseUrl = customBaseUrl,
            indexingBatchSize = indexingBatchSize
        )
        if (mode == AiProviderMode.OFFLINE_ONLY) {
            CloudAiIndexManager.cancel(context)
        }
    }

    suspend fun updateAiIndexingBatchSize(batchSize: Int) {
        preferences.setAiIndexingBatchSize(batchSize)
    }

    suspend fun updateSmartAiIndexingEnabled(enabled: Boolean) {
        preferences.setSmartAiIndexingEnabled(enabled)
        if (!enabled) {
            CloudAiIndexManager.cancel(context)
        }
    }

    suspend fun updateDismissedVaultAiBanner(dismissed: Boolean) {
        preferences.setDismissedVaultAiBanner(dismissed)
    }

    fun startCloudAiIndexing() {
        CloudAiIndexManager.start(context)
    }

    fun cancelCloudAiIndexing() {
        CloudAiIndexManager.cancel(context)
    }

    /**
     * Resets all AI-generated summaries, tags, categories, and stale deadlines in Room,
     * then immediately enqueues a fresh Smart AI Indexing pass across the gallery.
     */
    suspend fun reindexAllPhotosWithAi() = withContext(Dispatchers.IO) {
        CloudAiIndexManager.cancel(context)
        dao.resetAllAiIndexing()
        videoMomentDao.deleteAllNonLockedMoments()
        runCatching { dao.rebuildFts() }
        expandedQueryCache.clear()
        preferences.setSmartAiIndexingEnabled(true)
        CloudAiIndexManager.start(context)
        VaultShotWidgetUpdater.requestRefreshAll(context)
    }

    fun isDeviceOnline(): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val activeNetwork = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }.getOrDefault(false)
    }

    /**
     * AI-first OCR text extraction for the photo viewer ("Extract / Copy Text"):
     * - If an AI provider is configured and the device is online, uses the configured AI vision model
     *   for clean, accurate transcription on dense screenshots/documents.
     * - Falls back cleanly to on-device ML Kit OCR when offline, unconfigured, or if AI fails.
     */
    suspend fun extractTextAiFirst(entity: ScreenshotEntity): Result<OcrExtractionResult> =
        withContext(Dispatchers.IO) {
            val config = preferences.settingsFlow.first().toCloudAiConfig()
            val canUseAi = config.isConfigured && isDeviceOnline() &&
                (!entity.isVideo || !entity.thumbnailUri.isNullOrBlank())

            if (canUseAi) {
                val jpegBytes = CloudAiClient.encodeCompressedJpeg(
                    context = context,
                    uriString = entity.previewUri,
                    maxDimensionPx = OCR_AI_MAX_IMAGE_PX,
                    quality = 85
                )
                if (jpegBytes != null) {
                    val aiResult = cloudAiClient.extractTextFromImage(config, jpegBytes)
                    if (aiResult.isSuccess) {
                        val extracted = aiResult.getOrNull().orEmpty().trim()
                        if (entity.id > 0L && extracted.isNotBlank()) {
                            dao.updateOcrText(entity.id, extracted)
                        }
                        return@withContext Result.success(
                            OcrExtractionResult(
                                text = extracted,
                                usedAi = true,
                                engineLabel = config.providerDisplayLabel
                            )
                        )
                    }
                }
            }

            // Offline / fallback: ML Kit on-device OCR
            runCatching {
                val mlKitText = ocrEngine.extractText(entity.previewUri).trim()
                val resolved = mlKitText.ifBlank { entity.ocrText.trim() }
                if (entity.id > 0L && mlKitText.isNotBlank() && mlKitText != entity.ocrText) {
                    dao.updateOcrText(entity.id, mlKitText)
                }
                OcrExtractionResult(
                    text = resolved,
                    usedAi = false,
                    engineLabel = "ML Kit Offline"
                )
            }
        }

    suspend fun applyCloudAiBatchResults(
        batch: List<ScreenshotEntity>,
        results: List<CloudAiBatchItemResult>
    ) = withContext(Dispatchers.IO) {
        if (batch.isEmpty()) return@withContext
        val resultByIndex = results.associateBy { it.index }
        val activeCollections = collectionDao.getAllCollectionsOnce()
        var anyUpdated = false

        batch.forEachIndexed { idx, current ->
            val aiRes = resultByIndex[idx]
            val updated = if (aiRes != null) {
                val mergedTags = buildList {
                    if (current.isVideo) add("video")
                    addAll(aiRes.tags)
                    addAll(current.visualLabelList.take(4))
                }.distinct().take(10)
                val resolvedSummary = aiRes.summary.ifBlank { current.aiSummary }
                val resolvedOcrText = aiRes.ocrText?.takeIf { it.isNotBlank() } ?: current.ocrText
                val sensitive = SensitiveContentClassifier.evaluate(
                    ocrText = resolvedOcrText,
                    displayName = current.displayName,
                    summary = resolvedSummary
                ).isSensitive
                // Prefer Cloud AI deadlineDate; fall back to local regex extraction on time-sensitive categories
                val (fallbackExpiryMillis, fallbackExpiryLabel) = if (aiRes.deadlineDateMillis == null) {
                    heuristicAnalyzer.extractDeadlineFallbackForCategory(
                        extractedText = resolvedOcrText,
                        summary = resolvedSummary,
                        rawCategory = aiRes.category,
                        tags = mergedTags,
                        capturedAtMillis = current.capturedAtMillis
                    )
                } else {
                    null to null
                }
                val resolvedExpiryMillis = when {
                    aiRes.deadlineDateMillis != null -> aiRes.deadlineDateMillis
                    fallbackExpiryMillis != null -> fallbackExpiryMillis
                    current.reminderEnabled -> current.expirationDateMillis
                    else -> null
                }
                val resolvedExpiryLabel = when {
                    aiRes.deadlineDateMillis != null -> aiRes.deadlineLabel ?: fallbackExpiryLabel
                    fallbackExpiryMillis != null -> fallbackExpiryLabel
                    current.reminderEnabled -> current.expirationLabel
                    else -> null
                }
                val nowMillis = System.currentTimeMillis()
                val hasFutureDeadline = resolvedExpiryMillis != null && resolvedExpiryMillis > nowMillis
                val shouldResetPrematureTimer = hasFutureDeadline && (
                    current.lifespanEnum == ItemLifespan.TEMPORARY_24H ||
                        (current.selfDestructAtMillis != null && current.selfDestructAtMillis < resolvedExpiryMillis)
                    )
                val resolvedLifespanType = if (shouldResetPrematureTimer) {
                    ItemLifespan.PERMANENT.name
                } else {
                    current.lifespanType
                }
                val resolvedSelfDestructAt = if (shouldResetPrematureTimer) {
                    null
                } else {
                    current.selfDestructAtMillis
                }
                current.copy(
                    ocrText = resolvedOcrText,
                    aiSummary = resolvedSummary,
                    category = aiRes.category,
                    tags = mergedTags.joinToString(", "),
                    searchKeywords = aiRes.searchKeywords.ifBlank { current.searchKeywords },
                    expirationDateMillis = resolvedExpiryMillis,
                    expirationLabel = resolvedExpiryLabel,
                    lifespanType = resolvedLifespanType,
                    selfDestructAtMillis = resolvedSelfDestructAt,
                    analyzedByLlm = true,
                    aiIndexed = true,
                    isSensitive = sensitive || current.isSensitive
                )
            } else {
                // Mark as indexed so an unreadable/unmatched item doesn't stall the queue forever
                current.copy(aiIndexed = true)
            }
            dao.update(updated)
            autoSortItemIntoCollections(updated.id, updated, activeCollections)
            anyUpdated = true
        }

        if (anyUpdated) {
            runCatching { dao.rebuildFts() }
            VaultShotWidgetUpdater.requestRefreshAll(context)
        }
    }

    suspend fun applyVideoMomentsResult(
        entity: ScreenshotEntity,
        contactSheet: VideoContactSheetResult?,
        moments: List<CloudAiVideoMoment>
    ) = withContext(Dispatchers.IO) {
        val current = dao.getById(entity.id) ?: entity
        val maxDuration = current.durationMillis?.takeIf { it > 0L }
            ?: contactSheet?.durationMillis?.takeIf { it > 0L }
            ?: 0L

        val momentEntities = moments.map { moment ->
            val clampedTs = if (maxDuration > 0L) {
                moment.timestampMs.coerceIn(0L, maxDuration)
            } else {
                moment.timestampMs.coerceAtLeast(0L)
            }
            VideoMomentEntity(
                mediaId = current.id,
                timestampMs = clampedTs,
                summary = moment.summary.trim(),
                ocrText = moment.ocrText.trim(),
                keywords = normalizeKeywordsCsv(moment.keywords.lowercase())
            )
        }
        videoMomentDao.replaceMomentsForMedia(current.id, momentEntities)

        val resolvedSummary = momentEntities
            .map { it.summary }
            .filter { it.isNotBlank() }
            .distinct()
            .take(2)
            .joinToString(" • ")
            .take(220)
            .ifBlank { current.aiSummary }

        val combinedMomentOcr = momentEntities
            .map { it.ocrText }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString("\n")
        val resolvedOcrText = buildString {
            if (current.ocrText.isNotBlank()) append(current.ocrText.trim())
            if (combinedMomentOcr.isNotBlank() &&
                !current.ocrText.contains(combinedMomentOcr, ignoreCase = true)
            ) {
                if (isNotEmpty()) append('\n')
                append(combinedMomentOcr)
            }
        }

        val momentKeywordsList = momentEntities
            .flatMap { it.keywords.split(',', ';', '\n') }
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
        val existingKeywords = current.searchKeywords
            .split(',', ';', '\n')
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
        val resolvedSearchKeywords = (existingKeywords + momentKeywordsList)
            .distinct()
            .take(40)
            .joinToString(", ")

        val mergedTags = buildList {
            add("video")
            addAll(current.tagList)
            addAll(momentKeywordsList.take(5))
            addAll(current.visualLabelList.take(4))
        }.distinct().take(10)

        val resolvedThumbnailUri = current.thumbnailUri?.takeIf { it.isNotBlank() }
            ?: contactSheet?.generatedThumbnailUri
        val resolvedDurationMillis = current.durationMillis?.takeIf { it > 0L }
            ?: contactSheet?.durationMillis?.takeIf { it > 0L }
        val sensitive = SensitiveContentClassifier.evaluate(
            ocrText = resolvedOcrText,
            displayName = current.displayName,
            summary = resolvedSummary
        ).isSensitive

        val updated = current.copy(
            ocrText = resolvedOcrText,
            aiSummary = resolvedSummary,
            category = current.category.ifBlank { "Videos" },
            tags = mergedTags.joinToString(", "),
            searchKeywords = resolvedSearchKeywords,
            thumbnailUri = resolvedThumbnailUri,
            durationMillis = resolvedDurationMillis,
            analyzedByLlm = momentEntities.isNotEmpty() || current.analyzedByLlm,
            aiIndexed = true,
            isSensitive = sensitive || current.isSensitive
        )
        dao.update(updated)
        runCatching { dao.rebuildFts() }
        autoSortItemIntoCollections(updated.id, updated, collectionDao.getAllCollectionsOnce())
        VaultShotWidgetUpdater.requestRefreshAll(context)
    }

    suspend fun reanalyzeScreenshot(id: Long): Result<Unit> = withContext(Dispatchers.IO) {
        val current = dao.getById(id)
            ?: return@withContext Result.failure(IllegalArgumentException("Item not found"))
        val config = preferences.settingsFlow.first().toCloudAiConfig()
        if (!config.isConfigured) {
            return@withContext Result.failure(IllegalStateException("Cloud AI is not configured."))
        }

        val visualLabelsList = if (current.visualLabelList.isNotEmpty()) {
            current.visualLabelList
        } else {
            extractVisualLabelsForEntity(current)
        }
        val jpegBytes = CloudAiClient.encodeCompressedJpeg(
            context = context,
            uriString = current.previewUri,
            maxDimensionPx = ASK_AI_MAX_IMAGE_PX,
            quality = 80
        )

        val aiResult = cloudAiClient.summarizeSingleItem(
            config = config,
            displayName = current.displayName,
            ocrText = current.ocrText,
            jpegBytes = jpegBytes
        )
        val parsed = aiResult.getOrElse { err ->
            return@withContext Result.failure(err)
        }

        val resolvedSummary = parsed.summary.ifBlank { current.aiSummary }
        val resolvedOcrText = parsed.ocrText?.takeIf { it.isNotBlank() } ?: current.ocrText
        val sensitive = SensitiveContentClassifier.evaluate(
            ocrText = resolvedOcrText,
            displayName = current.displayName,
            summary = resolvedSummary
        ).isSensitive
        val mergedTags = buildList {
            if (current.isVideo) add("video")
            addAll(parsed.tags)
            addAll(visualLabelsList.take(4))
        }.distinct().take(10)
        val (fallbackExpiryMillis, fallbackExpiryLabel) = if (parsed.deadlineDateMillis == null) {
            heuristicAnalyzer.extractDeadlineFallbackForCategory(
                extractedText = resolvedOcrText,
                summary = resolvedSummary,
                rawCategory = parsed.category,
                tags = mergedTags,
                capturedAtMillis = current.capturedAtMillis
            )
        } else {
            null to null
        }
        val resolvedExpiryMillis = when {
            parsed.deadlineDateMillis != null -> parsed.deadlineDateMillis
            fallbackExpiryMillis != null -> fallbackExpiryMillis
            current.reminderEnabled -> current.expirationDateMillis
            else -> null
        }
        val resolvedExpiryLabel = when {
            parsed.deadlineDateMillis != null -> parsed.deadlineLabel ?: fallbackExpiryLabel
            fallbackExpiryMillis != null -> fallbackExpiryLabel
            current.reminderEnabled -> current.expirationLabel
            else -> null
        }
        val lifespan = LifespanClassifier.classify(
            ocrText = resolvedOcrText,
            displayName = current.displayName,
            summary = resolvedSummary,
            category = ScreenshotCategory.fromStored(parsed.category),
            detectedExpirationMillis = resolvedExpiryMillis,
            capturedAtMillis = current.capturedAtMillis
        )

        val updated = current.copy(
            ocrText = resolvedOcrText,
            aiSummary = resolvedSummary,
            category = parsed.category,
            tags = mergedTags.joinToString(", "),
            searchKeywords = parsed.searchKeywords.ifBlank { current.searchKeywords },
            expirationDateMillis = resolvedExpiryMillis,
            expirationLabel = resolvedExpiryLabel,
            analyzedByLlm = true,
            aiIndexed = true,
            isSensitive = sensitive || current.isSensitive,
            lifespanType = lifespan.lifespan.name,
            selfDestructAtMillis = lifespan.selfDestructAtMillis,
            visualLabels = visualLabelsList.joinToString(", ")
        )
        dao.update(updated)
        runCatching { dao.rebuildFts() }
        autoSortItemIntoCollections(updated.id, updated, collectionDao.getAllCollectionsOnce())
        VaultShotWidgetUpdater.requestRefreshAll(context)
        Result.success(Unit)
    }

    /**
     * Runs an "Ask AI" query via the user's configured BYOK cloud provider.
     * Sends a compressed max-1024px JPEG alongside OCR text when visual context helps
     * so receipts, charts, and fine print stay sharp and readable.
     */
    suspend fun askAboutMedia(
        entity: ScreenshotEntity,
        question: String,
        recentTurns: List<Pair<String, String>> = emptyList()
    ): Result<String> = withContext(Dispatchers.IO) {
        val config = preferences.settingsFlow.first().toCloudAiConfig()
        if (!config.isConfigured) {
            return@withContext Result.failure(
                IllegalStateException("Connect an AI provider to use Ask AI.")
            )
        }

        val resolvedLabels = if (entity.visualLabelList.isNotEmpty()) {
            entity.visualLabelList
        } else {
            val extracted = extractVisualLabelsForEntity(entity)
            if (extracted.isNotEmpty()) {
                dao.updateVisualLabels(entity.id, extracted.joinToString(", "))
            }
            extracted
        }

        val prompt = AskImagePromptBuilder.buildPrompt(
            entity = entity,
            visualLabels = resolvedLabels,
            question = question,
            recentTurns = recentTurns
        )

        val isPureTextRewrite = entity.ocrText.length > 500 &&
            listOf("rewrite", "proofread", "grammar", "summarize text", "bullet points")
                .any { question.lowercase().contains(it) }

        val jpegBytes = if (isPureTextRewrite || (entity.isVideo && entity.thumbnailUri.isNullOrBlank())) {
            null
        } else {
            CloudAiClient.encodeCompressedJpeg(
                context = context,
                uriString = entity.previewUri,
                maxDimensionPx = ASK_AI_MAX_IMAGE_PX,
                quality = 82
            )
        }

        cloudAiClient.askImage(
            config = config,
            systemInstruction = AskImagePromptBuilder.SYSTEM_INSTRUCTION,
            prompt = prompt,
            jpegBytes = jpegBytes
        )
    }

    suspend fun generateCloudText(
        systemInstruction: String,
        prompt: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val config = preferences.settingsFlow.first().toCloudAiConfig()
        if (!config.isConfigured) {
            return@withContext Result.failure(IllegalStateException("Cloud AI is not configured."))
        }
        cloudAiClient.askImage(
            config = config,
            systemInstruction = systemInstruction,
            prompt = prompt,
            jpegBytes = null
        )
    }

    suspend fun translateBlocksWithCloudAi(
        blocks: List<com.vaultshot.app.domain.translate.DetectedOcrBlock>,
        sourceLang: String,
        targetLang: String
    ): Result<List<com.vaultshot.app.domain.translate.TranslatedBlock>> = withContext(Dispatchers.IO) {
        if (blocks.isEmpty()) {
            return@withContext Result.success(emptyList())
        }
        val config = preferences.settingsFlow.first().toCloudAiConfig()
        if (!config.isConfigured) {
            return@withContext Result.failure(IllegalStateException("Cloud AI is not configured."))
        }
        val sourceName = com.vaultshot.app.domain.translate.TranslateLanguageCatalog.displayNameFor(sourceLang)
        val targetName = com.vaultshot.app.domain.translate.TranslateLanguageCatalog.displayNameFor(targetLang)
        val texts = blocks.map { block ->
            val lines = block.originalText.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.size <= 1) lines.firstOrNull().orEmpty() else lines.joinToString(" ")
        }
        cloudAiClient.translateTextBlocks(
            config = config,
            texts = texts,
            sourceLanguageName = sourceName,
            targetLanguageName = targetName
        ).map { translatedTexts ->
            blocks.mapIndexed { idx, block ->
                com.vaultshot.app.domain.translate.TranslatedBlock(
                    id = block.id,
                    originalText = block.originalText,
                    translatedText = translatedTexts.getOrNull(idx)?.ifBlank { block.originalText }
                        ?: block.originalText,
                    boundingBox = block.boundingBox,
                    sampledBgColor = block.sampledBgColor,
                    textColor = block.textColor,
                    estimatedLineHeightPx = block.estimatedLineHeightPx
                )
            }
        }
    }

    suspend fun translateImageToStructuredText(
        bitmap: android.graphics.Bitmap,
        sourceLang: String,
        targetLang: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val config = preferences.settingsFlow.first().toCloudAiConfig()
        if (!config.isConfigured) {
            return@withContext Result.failure(IllegalStateException("Cloud AI is not configured."))
        }
        val jpegBytes = CloudAiClient.encodeBitmapToJpeg(
            bitmap = bitmap,
            maxDimensionPx = 1440,
            quality = 84
        ) ?: return@withContext Result.failure(IllegalStateException("Could not encode image for translation."))

        val sourceName = com.vaultshot.app.domain.translate.TranslateLanguageCatalog.displayNameFor(sourceLang)
        val targetName = com.vaultshot.app.domain.translate.TranslateLanguageCatalog.displayNameFor(targetLang)
        cloudAiClient.translateImageToStructuredMarkdown(
            config = config,
            jpegBytes = jpegBytes,
            sourceLanguageName = sourceName,
            targetLanguageName = targetName
        )
    }

    private suspend fun extractVisualLabelsForEntity(entity: ScreenshotEntity): List<String> {
        return runCatching {
            imageLabeler.extractLabels(entity.previewUri)
        }.getOrDefault(emptyList())
    }

    suspend fun backfillMissingFileSizes(items: List<ScreenshotEntity>) = withContext(Dispatchers.IO) {
        items.filter { it.fileSizeBytes <= 0L }.forEach { item ->
            val size = cleanupManager.resolveFileSizeBytes(item)
            if (size > 0L) {
                dao.updateFileSize(item.id, size)
            }
        }
    }

    suspend fun getNonLockedMediaOnce(): List<ScreenshotEntity> = withContext(Dispatchers.IO) {
        dao.getNonLockedMediaOnce()
    }

    suspend fun markSpaceSaverOptimized(signature: String) = withContext(Dispatchers.IO) {
        preferences.addSpaceSaverOptimizedSignature(signature)
    }

    /**
     * Atomically updates a Room ScreenshotEntity after Space Saver compresses and replaces
     * its underlying media file, holding [instantSyncMutex] so MediaStore ContentObserver
     * cannot treat the replaced URI as a ghost or duplicate entry.
     */
    suspend fun commitCompressedMediaReplacement(
        itemId: Long,
        newContentUri: String,
        newDisplayName: String,
        newFileSizeBytes: Long,
        width: Int,
        height: Int
    ): ScreenshotEntity? = withContext(Dispatchers.IO) {
        instantSyncMutex.withLock {
            val current = dao.getById(itemId) ?: return@withLock null
            val updated = current.copy(
                contentUri = newContentUri,
                displayName = newDisplayName,
                fileSizeBytes = newFileSizeBytes,
                width = width.coerceAtLeast(1),
                height = height.coerceAtLeast(1),
                indexedAtMillis = System.currentTimeMillis()
            )
            dao.update(updated)
            if (updated.displayName != current.displayName) {
                runCatching { dao.rebuildFts() }
            }
            VaultShotWidgetUpdater.requestRefreshAll(context)
            updated
        }
    }

    /**
     * Runs an action under [instantSyncMutex] so MediaStore insert/delete pairs cannot race
     * with ghost-image pruning or instant MediaStore sync.
     */
    suspend fun <T> withMediaStoreSyncLock(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        instantSyncMutex.withLock {
            block()
        }
    }

    suspend fun backfillMissingPerceptualHashes(items: List<ScreenshotEntity>) = withContext(Dispatchers.IO) {
        items.filter { it.perceptualHash == null }.forEach { item ->
            val hash = PerceptualHasher.computeDHash(context, item.previewUri)
            if (hash != null) {
                dao.updatePerceptualHash(item.id, hash)
            }
        }
    }

    suspend fun setFavorite(id: Long, isFavorite: Boolean) = withContext(Dispatchers.IO) {
        dao.updateFavorite(id, isFavorite)
        VaultShotWidgetUpdater.requestRefreshAll(context)
    }

    suspend fun setFavoriteBatch(ids: List<Long>, isFavorite: Boolean) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        dao.updateFavorites(ids, isFavorite)
        VaultShotWidgetUpdater.requestRefreshAll(context)
    }

    fun canManageMedia(): Boolean = cleanupManager.canManageMedia()

    fun createManageMediaIntent(): android.content.Intent = cleanupManager.createManageMediaIntent()

    suspend fun dismissManageMediaBanner() {
        preferences.setDismissedManageMediaBanner(true)
    }

    suspend fun dismissLockboxPrompt(id: Long) = withContext(Dispatchers.IO) {
        if (id <= 0L) return@withContext
        dao.updateLockboxPromptDismissed(id, true)
    }

    suspend fun renameCustomCategory(oldLabel: String, newLabel: String) = withContext(Dispatchers.IO) {
        val cleanOld = oldLabel.trim()
        val cleanNew = com.vaultshot.app.data.model.DynamicCategoryHelper.normalizeDisplayCategory(newLabel)
            ?: return@withContext
        if (cleanOld.isEmpty() || cleanOld.equals(cleanNew, ignoreCase = true)) return@withContext
        dao.renameCategoryAcrossItems(cleanOld, cleanNew)
        runCatching { dao.rebuildFts() }
        VaultShotWidgetUpdater.requestRefreshAll(context)
    }

    suspend fun deleteCustomCategory(label: String) = withContext(Dispatchers.IO) {
        val clean = label.trim()
        if (clean.isEmpty()) return@withContext
        dao.clearCategoryAcrossItems(clean, ScreenshotCategory.OTHER.name)
        runCatching { dao.rebuildFts() }
        VaultShotWidgetUpdater.requestRefreshAll(context)
    }

    suspend fun markSwipeCleanItemReviewed(id: Long, reviewed: Boolean = true) {
        preferences.markSwipeCleanItemReviewed(id, reviewed)
    }

    suspend fun resetSwipeCleanReviewedIds() {
        preferences.resetSwipeCleanReviewedIds()
    }

    suspend fun prepareBatchTrash(items: List<ScreenshotEntity>): BatchDeletePreparation =
        withContext(Dispatchers.IO) {
            instantSyncMutex.withLock {
                val prep = cleanupManager.prepareBatchTrash(items)
                if (prep.legacyDeletedIds.isNotEmpty()) {
                    val now = System.currentTimeMillis()
                    dao.markTrashed(prep.legacyDeletedIds, now)
                }
                prep
            }
        }

    suspend fun finalizeBatchTrash(ids: List<Long>) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        val now = System.currentTimeMillis()
        dao.markTrashed(ids, now)
        reconcilePersonClusters()
        VaultShotWidgetUpdater.requestRefreshAll(context)
    }

    suspend fun prepareBatchRestoreFromTrash(items: List<ScreenshotEntity>): BatchDeletePreparation =
        withContext(Dispatchers.IO) {
            instantSyncMutex.withLock {
                val prep = cleanupManager.prepareBatchRestoreFromTrash(items)
                if (prep.legacyDeletedIds.isNotEmpty()) {
                    dao.restoreFromTrash(prep.legacyDeletedIds)
                }
                prep
            }
        }

    suspend fun finalizeBatchRestoreFromTrash(ids: List<Long>) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        val existing = dao.getByIds(ids).filter { !it.isLocked }
        dao.restoreFromTrash(ids)
        reconcilePersonClusters()
        if (existing.any { !it.isVideo } && preferences.settingsFlow.first().peopleGroupingEnabled) {
            PeopleClusterWorker.enqueueImmediate(context)
        }
        VaultShotWidgetUpdater.requestRefreshAll(context)
    }

    suspend fun purgeExpiredTrashIfNeeded() = withContext(Dispatchers.IO) {
        instantSyncMutex.withLock {
            purgeExpiredTrashLocked()
        }
    }

    private suspend fun purgeExpiredTrashLocked() {
        val cutoffMillis = System.currentTimeMillis() -
            ScreenshotEntity.TRASH_RETENTION_DAYS * ScreenshotEntity.MILLIS_PER_DAY
        val expired = dao.getExpiredTrashOnce(cutoffMillis)
        if (expired.isNotEmpty()) {
            finalizeBatchDelete(expired.map { it.id })
        }
    }

    suspend fun prepareBatchMediaDelete(
        items: List<ScreenshotEntity>,
        includeTrashed: Boolean = false
    ): BatchDeletePreparation {
        return cleanupManager.prepareBatchDelete(items, includeTrashed = includeTrashed)
    }

    suspend fun finalizeBatchDelete(ids: List<Long>) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        val keyframeExtractor = VideoKeyframeExtractor(context)
        ids.forEach { id ->
            val entity = dao.getById(id)
            keyframeExtractor.deleteCachedThumbnail(entity?.thumbnailUri)
            lockboxStorage.deleteLockboxFile(entity?.lockboxPath)
            deleteSharedMediaFileIfOwned(entity?.contentUri)
        }
        dao.deleteByIds(ids)
        reconcilePersonClusters()
        VaultShotWidgetUpdater.requestRefreshAll(context)
    }

    suspend fun setArchived(id: Long, archived: Boolean) = withContext(Dispatchers.IO) {
        val current = dao.getById(id) ?: return@withContext
        dao.update(current.copy(isArchived = archived, reminderEnabled = if (archived) false else current.reminderEnabled))
        VaultShotWidgetUpdater.requestRefreshAll(context)
    }

    suspend fun setArchivedBatch(ids: List<Long>, archived: Boolean) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        val items = dao.getByIds(ids)
        items.forEach { current ->
            dao.update(
                current.copy(
                    isArchived = archived,
                    reminderEnabled = if (archived) false else current.reminderEnabled
                )
            )
        }
        VaultShotWidgetUpdater.requestRefreshAll(context)
    }

    suspend fun deleteScreenshot(id: Long) = withContext(Dispatchers.IO) {
        val current = dao.getById(id)
        VideoKeyframeExtractor(context).deleteCachedThumbnail(current?.thumbnailUri)
        lockboxStorage.deleteLockboxFile(current?.lockboxPath)
        deleteSharedMediaFileIfOwned(current?.contentUri)
        dao.deleteById(id)
        reconcilePersonClusters()
        VaultShotWidgetUpdater.requestRefreshAll(context)
    }

    data class MoveToLockboxResult(
        val publicDeleteIntentSender: IntentSender?,
        val deletedPublicCopyLegacy: Boolean
    )

    suspend fun moveToLockbox(id: Long): Result<MoveToLockboxResult> = withContext(Dispatchers.IO) {
        val current = dao.getById(id)
            ?: return@withContext Result.failure(IllegalArgumentException("Item not found"))
        if (current.isLocked && !current.lockboxPath.isNullOrBlank()) {
            return@withContext Result.success(MoveToLockboxResult(null, false))
        }
        try {
            val lockedFile = lockboxStorage.copyToLockbox(
                contentUri = current.contentUri,
                displayName = current.displayName,
                itemId = current.id
            )
            val affectedClusters = personClusterDao.getClusterIdsForMediaOnce(current.id)
            personClusterDao.deleteCrossRefsForMedia(current.id)
            dao.update(
                current.copy(
                    isLocked = true,
                    isArchived = false,
                    isTrashed = false,
                    trashedAt = null,
                    reminderEnabled = false,
                    lockboxPath = lockedFile.absolutePath,
                    peopleScanned = false
                )
            )
            if (affectedClusters.isNotEmpty()) {
                reconcilePersonClusters(affectedClusters)
            }
            VaultShotWidgetUpdater.requestRefreshAll(context)

            val deleteSender = lockboxStorage.buildPublicDeleteIntentSender(current.contentUri)
            val legacyDeleted = if (deleteSender == null) {
                lockboxStorage.deletePublicCopyLegacy(current.contentUri)
            } else {
                false
            }
            Result.success(MoveToLockboxResult(deleteSender, legacyDeleted))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun moveBatchToLockbox(ids: List<Long>): Result<MoveToLockboxResult> = withContext(Dispatchers.IO) {
        val items = dao.getByIds(ids).filter { !it.isLocked || it.lockboxPath.isNullOrBlank() }
        if (items.isEmpty()) {
            return@withContext Result.success(MoveToLockboxResult(null, false))
        }
        try {
            val movedContentUris = mutableListOf<String>()
            val affectedClusters = mutableSetOf<Long>()
            for (current in items) {
                val lockedFile = lockboxStorage.copyToLockbox(
                    contentUri = current.contentUri,
                    displayName = current.displayName,
                    itemId = current.id
                )
                affectedClusters.addAll(personClusterDao.getClusterIdsForMediaOnce(current.id))
                personClusterDao.deleteCrossRefsForMedia(current.id)
                dao.update(
                    current.copy(
                        isLocked = true,
                        isArchived = false,
                        isTrashed = false,
                        trashedAt = null,
                        reminderEnabled = false,
                        lockboxPath = lockedFile.absolutePath,
                        peopleScanned = false
                    )
                )
                movedContentUris.add(current.contentUri)
            }
            if (affectedClusters.isNotEmpty()) {
                reconcilePersonClusters(affectedClusters.toList())
            }
            VaultShotWidgetUpdater.requestRefreshAll(context)

            val deleteSender = lockboxStorage.buildBatchPublicDeleteIntentSender(movedContentUris)
            var legacyDeleted = false
            if (deleteSender == null) {
                movedContentUris.forEach { uri ->
                    if (lockboxStorage.deletePublicCopyLegacy(uri)) {
                        legacyDeleted = true
                    }
                }
            }
            Result.success(MoveToLockboxResult(deleteSender, legacyDeleted))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun exportFromLockboxToGallery(id: Long): Result<Unit> = withContext(Dispatchers.IO) {
        val current = dao.getById(id)
            ?: return@withContext Result.failure(IllegalArgumentException("Item not found"))
        val lockedPath = current.lockboxPath
            ?: return@withContext Result.failure(IllegalStateException("Private lockbox file missing"))
        val lockedFile = File(lockedPath)
        if (!lockedFile.exists()) {
            return@withContext Result.failure(IllegalStateException("Private lockbox file not found on disk"))
        }

        val galleryUri = lockboxStorage.exportToGallery(
            lockboxFile = lockedFile,
            displayName = current.displayName,
            isVideo = current.isVideo
        ) ?: return@withContext Result.failure(IllegalStateException("Unable to export file to gallery"))

        dao.update(
            current.copy(
                contentUri = galleryUri.toString(),
                isLocked = false,
                lockboxPath = null,
                peopleScanned = false
            )
        )
        lockboxStorage.deleteLockboxFile(lockedPath)
        if (!current.isVideo && preferences.settingsFlow.first().peopleGroupingEnabled) {
            PeopleClusterWorker.enqueueImmediate(context)
        }
        VaultShotWidgetUpdater.requestRefreshAll(context)
        Result.success(Unit)
    }

    suspend fun updateIndexScreenshots(enabled: Boolean) {
        preferences.setIndexScreenshots(enabled)
    }

    suspend fun updateIndexAllPhotos(enabled: Boolean) {
        preferences.setIndexAllPhotos(enabled)
    }

    suspend fun updateIndexVideos(enabled: Boolean) {
        preferences.setIndexVideos(enabled)
    }

    suspend fun updatePeopleGroupingEnabled(enabled: Boolean) {
        preferences.setPeopleGroupingEnabled(enabled)
        if (!enabled) {
            PeopleClusterWorker.cancelAll(context)
        } else {
            reschedulePeriodicWork()
            if (dao.getUnscannedPeopleCountOnce() > 0) {
                startForegroundPeopleScan(replaceRunning = false, forceRescanIfEmpty = false)
            }
        }
    }

    suspend fun updateLockboxAutoPrompt(enabled: Boolean) {
        preferences.setLockboxAutoPromptEnabled(enabled)
    }

    suspend fun updateStripExifOnShare(enabled: Boolean) {
        preferences.setStripExifOnShare(enabled)
    }

    suspend fun updateVaultGridLayout(layout: VaultGridLayout) {
        preferences.setVaultGridLayout(layout)
    }

    suspend fun updateGroupByDate(enabled: Boolean) {
        preferences.setGroupByDate(enabled)
    }

    private suspend fun reschedulePeriodicWork() {
        val current = preferences.settingsFlow.first()
        MediaIndexWorker.schedulePeriodic(
            context = context,
            enabled = current.hasCompletedInitialSetup && current.autoIndexEnabled,
            repeatIntervalMinutes = current.indexFrequency.minutes,
            requiresCharging = current.chargeOnlyIndexing,
            requiresBatteryNotLow = current.pauseOnLowBattery
        )
        PeopleClusterWorker.schedulePeriodic(
            context = context,
            enabled = current.hasCompletedInitialSetup &&
                current.autoIndexEnabled &&
                current.peopleGroupingEnabled,
            repeatIntervalMinutes = current.indexFrequency.minutes,
            requiresCharging = current.chargeOnlyIndexing,
            requiresBatteryNotLow = current.pauseOnLowBattery
        )
    }

    suspend fun completeInitialSetup() {
        preferences.setHasCompletedInitialSetup(true)
        reschedulePeriodicWork()
    }

    fun startInitialIndexingAsync() {
        appScope.launch {
            completeInitialSetup()
            enqueueBackgroundScan()
        }
    }

    suspend fun updateAutoIndex(enabled: Boolean) {
        preferences.setAutoIndexEnabled(enabled)
        reschedulePeriodicWork()
    }

    suspend fun updateIndexFrequency(frequency: BackgroundIndexFrequency) {
        preferences.setBackgroundIndexFrequency(frequency)
        reschedulePeriodicWork()
    }

    suspend fun updateChargeOnlyIndexing(chargeOnly: Boolean) {
        preferences.setChargeOnlyIndexing(chargeOnly)
        reschedulePeriodicWork()
    }

    suspend fun updatePauseOnLowBattery(pauseOnLowBattery: Boolean) {
        preferences.setPauseOnLowBattery(pauseOnLowBattery)
        reschedulePeriodicWork()
    }

    suspend fun updateDarkMode(enabled: Boolean) {
        preferences.setDarkModeEnabled(enabled)
    }

    suspend fun updateDynamicColor(enabled: Boolean) {
        preferences.setDynamicColorEnabled(enabled)
    }

    suspend fun updateFloatingBottomBarEnabled(enabled: Boolean) {
        preferences.setFloatingBottomBarEnabled(enabled)
    }

    suspend fun updateTranslateWifiOnly(enabled: Boolean) {
        preferences.setTranslateWifiOnly(enabled)
    }

    suspend fun updateTranslationEngineMode(mode: com.vaultshot.app.data.preferences.TranslationEngineMode) {
        preferences.setTranslationEngineMode(mode)
    }



    suspend fun updateAutoCheckUpdates(enabled: Boolean) {
        preferences.setAutoCheckUpdates(enabled)
    }

    suspend fun updateSkippedUpdateVersion(version: String) {
        preferences.setSkippedUpdateVersion(version)
    }

    suspend fun markSwipeLockTipSeen() {
        preferences.setHasSeenSwipeLockTip(true)
    }

    fun observeBackupEligibleCount(includeVideos: Boolean, excludeLockbox: Boolean): Flow<Int> =
        dao.observeBackupEligibleCount(includeVideos = includeVideos, excludeLockbox = excludeLockbox)

    fun observeBackedUpCount(includeVideos: Boolean, excludeLockbox: Boolean): Flow<Int> =
        dao.observeBackedUpCount(includeVideos = includeVideos, excludeLockbox = excludeLockbox)

    suspend fun rescheduleCloudBackupWork() {
        val current = preferences.settingsFlow.first()
        CloudBackupManager.schedulePeriodic(
            context = context,
            enabled = current.cloudBackupConnected,
            provider = current.cloudBackupProvider,
            frequency = current.cloudBackupFrequency,
            wifiOnly = current.cloudBackupWifiOnly,
            chargingOnly = current.cloudBackupChargingOnly
        )
    }

    suspend fun startManualCloudBackup(): Boolean {
        val current = preferences.settingsFlow.first()
        if (!current.cloudBackupConnected) return false
        CloudBackupManager.startManualBackup(
            context = context,
            provider = current.cloudBackupProvider
        )
        return true
    }

    suspend fun cancelCloudBackup() {
        CloudBackupManager.cancelBackup(context)
        rescheduleCloudBackupWork()
    }

    suspend fun updateCloudBackupProvider(provider: CloudBackupProviderType) {
        preferences.setCloudBackupProvider(provider)
    }

    suspend fun saveCloudBackupConnection(
        provider: CloudBackupProviderType,
        connected: Boolean,
        connectedLabel: String,
        accountEmail: String = ""
    ) {
        preferences.setCloudBackupConnection(
            provider = provider,
            connected = connected,
            connectedLabel = connectedLabel,
            accountEmail = accountEmail
        )
        rescheduleCloudBackupWork()
    }

    suspend fun updateCloudBackupQuality(quality: CloudBackupQuality) {
        preferences.setCloudBackupQuality(quality)
    }

    suspend fun updateCloudBackupFrequency(frequency: CloudBackupFrequency) {
        preferences.setCloudBackupFrequency(frequency)
        rescheduleCloudBackupWork()
    }

    suspend fun updateCloudBackupWifiOnly(wifiOnly: Boolean) {
        preferences.setCloudBackupWifiOnly(wifiOnly)
        rescheduleCloudBackupWork()
    }

    suspend fun updateCloudBackupChargingOnly(chargingOnly: Boolean) {
        preferences.setCloudBackupChargingOnly(chargingOnly)
        rescheduleCloudBackupWork()
    }

    suspend fun updateCloudBackupIncludeVideos(includeVideos: Boolean) {
        preferences.setCloudBackupIncludeVideos(includeVideos)
    }

    suspend fun updateCloudBackupExcludeLockbox(excludeLockbox: Boolean) {
        preferences.setCloudBackupExcludeLockbox(excludeLockbox)
    }

    suspend fun resetCloudBackupHistory() {
        dao.clearAllBackedUpTimestamps()
    }

    private fun sharedMediaDirectory(): File = File(context.filesDir, "shared_media").apply { mkdirs() }

    private fun deleteSharedMediaFileIfOwned(contentUri: String?) {
        if (contentUri.isNullOrBlank()) return
        val parsed = runCatching { Uri.parse(contentUri) }.getOrNull() ?: return
        if (parsed.scheme == "file") {
            val filePath = parsed.path ?: return
            val sharedDirPath = File(context.filesDir, "shared_media").absolutePath
            if (filePath.startsWith(sharedDirPath)) {
                runCatching { File(filePath).delete() }
            }
        }
    }

    private fun isVideoMedia(uri: Uri, mimeType: String?, displayName: String?): Boolean {
        if (mimeType?.startsWith("video/", ignoreCase = true) == true) return true
        if (mimeType?.startsWith("image/", ignoreCase = true) == true) return false
        val nameLower = (displayName ?: uri.lastPathSegment ?: "").lowercase()
        return nameLower.endsWith(".mp4") ||
            nameLower.endsWith(".mkv") ||
            nameLower.endsWith(".mov") ||
            nameLower.endsWith(".webm") ||
            nameLower.endsWith(".3gp") ||
            nameLower.endsWith(".m4v")
    }

    private fun resolveExtension(displayName: String?, mimeType: String?, isVideo: Boolean): String {
        val fromName = displayName?.substringAfterLast('.', "")
            ?.lowercase()
            ?.filter(Char::isLetterOrDigit)
            ?.takeIf { it.length in 2..5 }
        if (fromName != null) return fromName
        val fromMime = mimeType?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
            ?.lowercase()
            ?.takeIf { it.isNotBlank() }
        if (fromMime != null) return fromMime
        return if (isVideo) "mp4" else "jpg"
    }

    private fun resolveFileSize(uri: Uri): Long {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else 0L
                } ?: 0L
        }.getOrDefault(0L)
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    companion object {
        private const val FAST_INDEX_MAX_DIMENSION = 1400
        private const val ASK_AI_MAX_IMAGE_PX = 1024
        private const val OCR_AI_MAX_IMAGE_PX = 1280
        private const val MAX_EXPANDED_QUERY_CACHE = 40
        const val EXTERNAL_VIEW_ITEM_ID = -1001L
    }
}
