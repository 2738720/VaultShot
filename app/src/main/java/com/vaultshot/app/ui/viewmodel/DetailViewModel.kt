package com.vaultshot.app.ui.viewmodel

import android.content.Context
import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vaultshot.app.data.local.CustomCollectionEntity
import com.vaultshot.app.data.local.PersonClusterWithCover
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.model.QuickAction
import com.vaultshot.app.data.model.ScreenshotCategory
import com.vaultshot.app.data.preferences.AiProviderMode
import com.vaultshot.app.data.preferences.OtherAiProviderPreset
import com.vaultshot.app.data.preferences.VaultSettingsState
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.ai.AskImageMessage
import com.vaultshot.app.domain.ai.CloudAiConfig
import com.vaultshot.app.domain.ai.QuickActionExtractor
import com.vaultshot.app.domain.live.BarcodePassScanner
import com.vaultshot.app.domain.live.DetectedBarcodePass
import com.vaultshot.app.domain.lockbox.SensitiveContentClassifier
import com.vaultshot.app.domain.share.SelectionSensitivityResult
import com.vaultshot.app.domain.share.SensitivityDetector
import com.vaultshot.app.domain.share.ShareExpiryOption
import com.vaultshot.app.domain.share.ShareLinkManager
import com.vaultshot.app.domain.share.ShareLinkUiState
import com.vaultshot.app.domain.share.ShareUploadProgress
import com.vaultshot.app.domain.share.SharingMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DetailUiState(
    val mediaItems: List<ScreenshotEntity> = emptyList(),
    val activeItemId: Long = -1L,
    val screenshot: ScreenshotEntity? = null,
    val quickActions: List<QuickAction> = emptyList(),
    val barcodePass: DetectedBarcodePass? = null,
    val isSensitiveDetected: Boolean = false,
    val sensitiveReason: String? = null,
    val lockboxAutoPromptEnabled: Boolean = true,
    val isReanalyzing: Boolean = false,
    val isExtractingText: Boolean = false,
    val isLockboxBusy: Boolean = false,
    val settings: VaultSettingsState = VaultSettingsState(),
    val askMessages: List<AskImageMessage> = emptyList(),
    val isAskingAi: Boolean = false,
    val customCollections: List<CustomCollectionEntity> = emptyList(),
    val assignedCollectionIds: Set<Long> = emptySet(),
    val availableDynamicCategories: List<String> = emptyList(),
    val linkedPersonClusters: List<PersonClusterWithCover> = emptyList(),
    val availablePersonClustersToTag: List<PersonClusterWithCover> = emptyList(),
    val isSwipeLocked: Boolean = false,
    val initialSeekScreenshotId: Long = -1L,
    val initialTimestampMs: Long = -1L,
    val undoTrashIds: List<Long> = emptyList(),
    val snackbarMessage: String? = null,
    val shouldNavigateBack: Boolean = false
) {
    val isCloudAiConfigured: Boolean get() = settings.isCloudAiConfigured
    val aiProviderLabel: String get() = settings.aiProviderDisplayLabel
}

@OptIn(ExperimentalCoroutinesApi::class)
class DetailViewModel(
    private val appContext: Context,
    private val initialScreenshotId: Long,
    private val repository: ScreenshotRepository,
    initialSwipeLockedIds: List<Long> = emptyList(),
    private val initialTimestampMs: Long = -1L,
    private val shareLinkManager: ShareLinkManager? = null
) : ViewModel() {

    private val activeItemId = MutableStateFlow(initialScreenshotId)
    private val swipeLockedIds = MutableStateFlow(initialSwipeLockedIds.distinct())
    private val isReanalyzing = MutableStateFlow(false)
    private val isExtractingText = MutableStateFlow(false)
    private val isLockboxBusy = MutableStateFlow(false)
    private val barcodePass = MutableStateFlow<DetectedBarcodePass?>(null)
    private val askMessagesByItemId = MutableStateFlow<Map<Long, List<AskImageMessage>>>(emptyMap())
    private val isAskingAi = MutableStateFlow(false)
    private val snackbarMessage = MutableStateFlow<String?>(null)
    private val undoTrashIds = MutableStateFlow<List<Long>>(emptyList())
    private val shouldNavigateBack = MutableStateFlow(false)
    private val _shareLinkState = MutableStateFlow<ShareLinkUiState>(ShareLinkUiState.Idle)
    val shareLinkState: StateFlow<ShareLinkUiState> = _shareLinkState.asStateFlow()

    private var lastScannedKey: String? = null
    private var shareLinkJob: Job? = null

    private var pendingTrashIds: List<Long> = emptyList()

    /**
     * Live ordered media list backing the Detail HorizontalPager.
     * Matches the exact Vault filter/search order (or Expiring/Lockbox order) when opened from
     * a list, while receiving real-time Room updates for every item.
     */
    private val unlockedMediaItemsFlow = combine(
        repository.detailBrowseIds,
        repository.activeScreenshots,
        repository.lockedScreenshots,
        repository.archivedScreenshots,
        repository.trashedScreenshots,
        repository.observeById(initialScreenshotId)
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val browseIds = values[0] as List<Long>
        @Suppress("UNCHECKED_CAST")
        val active = values[1] as List<ScreenshotEntity>
        @Suppress("UNCHECKED_CAST")
        val locked = values[2] as List<ScreenshotEntity>
        @Suppress("UNCHECKED_CAST")
        val archived = values[3] as List<ScreenshotEntity>
        @Suppress("UNCHECKED_CAST")
        val trashed = values[4] as List<ScreenshotEntity>
        val initialItem = values[5] as ScreenshotEntity?

        val byId = HashMap<Long, ScreenshotEntity>(
            active.size + locked.size + archived.size + trashed.size + 1
        )
        active.forEach { byId[it.id] = it }
        locked.forEach { byId[it.id] = it }
        archived.forEach { byId[it.id] = it }
        trashed.forEach { byId[it.id] = it }
        if (initialItem != null) {
            byId[initialItem.id] = initialItem
        }

        val ordered = if (browseIds.isNotEmpty() &&
            (initialScreenshotId in browseIds || activeItemId.value in browseIds)
        ) {
            browseIds.mapNotNull { byId[it] }
        } else if (initialItem?.isLocked == true) {
            locked.ifEmpty { listOf(initialItem) }
        } else if (active.any { it.id == initialScreenshotId || it.id == activeItemId.value }) {
            active
        } else {
            listOfNotNull(initialItem ?: byId[activeItemId.value])
        }

        ordered to byId
    }

    private val mediaItemsFlow = combine(
        unlockedMediaItemsFlow,
        swipeLockedIds
    ) { (unlockedOrdered, byId), lockedIds ->
        if (lockedIds.isEmpty()) {
            unlockedOrdered
        } else {
            lockedIds.mapNotNull { byId[it] }
        }
    }

    private val activeScreenshotFlow = activeItemId.flatMapLatest { id ->
        repository.observeById(id)
    }

    init {
        viewModelScope.launch {
            activeScreenshotFlow
                .map { entity ->
                    if (entity == null || entity.isVideo) {
                        null
                    } else {
                        "${entity.id}:${entity.effectiveMediaUri}"
                    }
                }
                .distinctUntilChanged()
                .collect { key ->
                    if (key == null) {
                        lastScannedKey = null
                        replaceBarcodePass(null)
                        return@collect
                    }
                    if (key != lastScannedKey) {
                        lastScannedKey = key
                        // Clear stale pass from previous swiped photo immediately
                        replaceBarcodePass(null)
                        val uri = key.substringAfter(':')
                        val detected = BarcodePassScanner.scan(appContext, uri)
                        if (lastScannedKey == key) {
                            replaceBarcodePass(detected)
                        } else if (detected != null && !detected.croppedBitmap.isRecycled) {
                            detected.croppedBitmap.recycle()
                        }
                    }
                }
        }
    }

    private fun replaceBarcodePass(next: DetectedBarcodePass?) {
        val old = barcodePass.value
        barcodePass.value = next
        if (old != null && old !== next && !old.croppedBitmap.isRecycled) {
            old.croppedBitmap.recycle()
        }
    }

    private val askStateFlow = combine(
        activeItemId,
        askMessagesByItemId,
        isAskingAi
    ) { currentId, map, asking ->
        (map[currentId].orEmpty()) to asking
    }

    private data class CollectionsAndCategoriesBundle(
        val collections: List<CustomCollectionEntity>,
        val assignedIds: Set<Long>,
        val dynamicCategories: List<String>,
        val linkedPersonClusters: List<PersonClusterWithCover>,
        val availablePersonClustersToTag: List<PersonClusterWithCover>
    )

    private val collectionsStateFlow = combine(
        repository.customCollections,
        activeItemId.flatMapLatest { id ->
            repository.observeCollectionIdsForMedia(id)
        },
        repository.activeScreenshots,
        activeItemId.flatMapLatest { id ->
            repository.observeClustersForMedia(id)
        },
        repository.allPersonClustersWithCover
    ) { collections, assignedIds, allActive, linkedClusters, allClusters ->
        val dynamicCats = allActive
            .mapNotNull { it.dynamicCategoryLabel }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }
        val linkedIds = linkedClusters.mapTo(HashSet(linkedClusters.size)) { it.cluster.id }
        val taggableClusters = allClusters.filter {
            !it.cluster.isHidden && it.isSubstantialGroup && it.cluster.id !in linkedIds
        }
        CollectionsAndCategoriesBundle(
            collections = collections,
            assignedIds = assignedIds.toSet(),
            dynamicCategories = dynamicCats,
            linkedPersonClusters = linkedClusters.filter { it.isSubstantialGroup },
            availablePersonClustersToTag = taggableClusters
        )
    }

    private val busyFlagsFlow = combine(
        isReanalyzing,
        isExtractingText,
        isLockboxBusy
    ) { reanalyzing, extracting, lockbox ->
        Triple(reanalyzing, extracting, lockbox)
    }

    val uiState: StateFlow<DetailUiState> = combine(
        mediaItemsFlow,
        activeItemId,
        activeScreenshotFlow,
        repository.settings,
        busyFlagsFlow,
        barcodePass,
        askStateFlow,
        collectionsStateFlow,
        snackbarMessage,
        shouldNavigateBack,
        swipeLockedIds,
        undoTrashIds
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val items = values[0] as List<ScreenshotEntity>
        val currentId = values[1] as Long
        val directEntity = values[2] as ScreenshotEntity?
        val settings = values[3] as VaultSettingsState
        @Suppress("UNCHECKED_CAST")
        val busyFlags = values[4] as Triple<Boolean, Boolean, Boolean>
        val pass = values[5] as DetectedBarcodePass?
        @Suppress("UNCHECKED_CAST")
        val askPair = values[6] as Pair<List<AskImageMessage>, Boolean>
        val collectionsBundle = values[7] as CollectionsAndCategoriesBundle
        val message = values[8] as String?
        val navBack = values[9] as Boolean
        @Suppress("UNCHECKED_CAST")
        val lockedIds = values[10] as List<Long>
        @Suppress("UNCHECKED_CAST")
        val undoIds = values[11] as List<Long>

        val entity = items.firstOrNull { it.id == currentId } ?: directEntity ?: items.firstOrNull()
        val resolvedId = entity?.id ?: currentId

        val actions = entity?.let {
            QuickActionExtractor.extract(
                ocrText = it.ocrText,
                fallbackDateMillis = it.expirationDateMillis,
                fallbackEventTitle = it.expirationLabel ?: it.aiSummary.ifBlank { it.displayName },
                userNote = it.userNote
            )
        }.orEmpty()
        val classification = entity?.let {
            SensitiveContentClassifier.evaluate(it.ocrText, it.displayName, it.aiSummary)
        }
        val sensitive = entity != null && (entity.isSensitive || classification?.isSensitive == true)

        DetailUiState(
            mediaItems = items,
            activeItemId = resolvedId,
            screenshot = entity,
            quickActions = actions,
            barcodePass = pass,
            isSensitiveDetected = sensitive,
            sensitiveReason = classification?.reason ?: if (sensitive) "Sensitive content detected" else null,
            lockboxAutoPromptEnabled = settings.lockboxAutoPromptEnabled,
            isReanalyzing = busyFlags.first,
            isExtractingText = busyFlags.second,
            isLockboxBusy = busyFlags.third,
            settings = settings,
            askMessages = askPair.first,
            isAskingAi = askPair.second,
            customCollections = collectionsBundle.collections,
            assignedCollectionIds = collectionsBundle.assignedIds,
            availableDynamicCategories = collectionsBundle.dynamicCategories,
            linkedPersonClusters = collectionsBundle.linkedPersonClusters,
            availablePersonClustersToTag = collectionsBundle.availablePersonClustersToTag,
            isSwipeLocked = lockedIds.isNotEmpty(),
            initialSeekScreenshotId = initialScreenshotId,
            initialTimestampMs = initialTimestampMs,
            undoTrashIds = undoIds,
            snackbarMessage = message,
            shouldNavigateBack = navBack
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DetailUiState(
            activeItemId = initialScreenshotId,
            isSwipeLocked = initialSwipeLockedIds.isNotEmpty(),
            initialSeekScreenshotId = initialScreenshotId,
            initialTimestampMs = initialTimestampMs
        )
    )

    fun setActiveItem(id: Long) {
        if ((id > 0L || id == ScreenshotRepository.EXTERNAL_VIEW_ITEM_ID) && activeItemId.value != id) {
            activeItemId.value = id
        }
    }

    fun activateSwipeLock(ids: List<Long> = emptyList()) {
        val targetIds = ids.distinct().ifEmpty {
            listOfNotNull(
                uiState.value.screenshot?.id
                    ?: activeItemId.value.takeIf {
                        it > 0L || it == ScreenshotRepository.EXTERNAL_VIEW_ITEM_ID
                    }
            )
        }
        if (targetIds.isEmpty()) return
        if (activeItemId.value !in targetIds) {
            activeItemId.value = targetIds.first()
        }
        swipeLockedIds.value = targetIds
    }

    fun unlockSwipeLock() {
        swipeLockedIds.value = emptyList()
    }

    fun markSwipeLockTipSeen() {
        viewModelScope.launch {
            repository.markSwipeLockTipSeen()
        }
    }

    fun saveExternalToVault() {
        val current = uiState.value.screenshot ?: return
        if (current.id != ScreenshotRepository.EXTERNAL_VIEW_ITEM_ID) return
        viewModelScope.launch {
            isReanalyzing.value = true
            try {
                val savedIds = repository.saveSharedMediaToVault(
                    uris = listOf(android.net.Uri.parse(current.contentUri)),
                    category = ScreenshotCategory.OTHER,
                    customNote = ""
                )
                val newId = savedIds.firstOrNull()
                if (newId != null && newId > 0L) {
                    repository.setDetailBrowseIds(listOf(newId))
                    activeItemId.value = newId
                    repository.clearTransientExternalItem()
                    snackbarMessage.value = "Saved & indexed in VaultShot"
                } else {
                    snackbarMessage.value = "Could not save this file to VaultShot"
                }
            } finally {
                isReanalyzing.value = false
            }
        }
    }

    fun askQuestion(rawQuestion: String) {
        val question = rawQuestion.trim()
        val entity = uiState.value.screenshot ?: return
        val targetId = entity.id
        if (question.isEmpty() || isAskingAi.value) return

        val previousMessages = askMessagesByItemId.value[targetId].orEmpty()
        val recentTurns = buildList {
            var i = 0
            while (i + 1 < previousMessages.size) {
                val first = previousMessages[i]
                val second = previousMessages[i + 1]
                if (first.isUser && !second.isUser) {
                    add(first.text to second.text)
                    i += 2
                } else {
                    i += 1
                }
            }
        }

        val userMsg = AskImageMessage(isUser = true, text = question)
        askMessagesByItemId.update { current ->
            current + (targetId to (previousMessages + userMsg))
        }
        isAskingAi.value = true

        viewModelScope.launch {
            try {
                val result = repository.askAboutMedia(
                    entity = entity,
                    question = question,
                    recentTurns = recentTurns
                )
                result.fold(
                    onSuccess = { answer ->
                        askMessagesByItemId.update { current ->
                            val existing = current[targetId].orEmpty()
                            current + (targetId to (existing + AskImageMessage(isUser = false, text = answer)))
                        }
                    },
                    onFailure = { err ->
                        val errorText = err.message ?: "Could not generate an answer."
                        askMessagesByItemId.update { current ->
                            val existing = current[targetId].orEmpty()
                            current + (
                                targetId to (
                                    existing + AskImageMessage(
                                        isUser = false,
                                        text = "Sorry, I couldn't answer that: $errorText"
                                    )
                                    )
                                )
                        }
                        snackbarMessage.value = errorText
                    }
                )
            } finally {
                isAskingAi.value = false
            }
        }
    }

    fun clearAskChat() {
        if (!isAskingAi.value) {
            val targetId = uiState.value.screenshot?.id ?: activeItemId.value
            askMessagesByItemId.update { current -> current - targetId }
        }
    }

    fun extractAndCopyText(onExtracted: (String) -> Unit) {
        val current = uiState.value.screenshot ?: return
        if (isExtractingText.value) return
        viewModelScope.launch {
            isExtractingText.value = true
            try {
                val result = repository.extractTextAiFirst(current)
                result.fold(
                    onSuccess = { extracted ->
                        if (extracted.text.isNotBlank()) {
                            onExtracted(extracted.text)
                            snackbarMessage.value = if (extracted.usedAi) {
                                "Extracted & copied text (${extracted.engineLabel})"
                            } else {
                                "Copied text (${extracted.engineLabel})"
                            }
                        } else {
                            snackbarMessage.value = "No readable text found in this image"
                        }
                    },
                    onFailure = { err ->
                        snackbarMessage.value = err.message ?: "Could not extract text"
                    }
                )
            } finally {
                isExtractingText.value = false
            }
        }
    }

    fun updateCategoryLabel(categoryLabel: String) {
        val targetId = uiState.value.screenshot?.id ?: return
        val trimmed = categoryLabel.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            repository.updateCategoryLabel(targetId, trimmed)
            snackbarMessage.value = "Category updated to $trimmed"
        }
    }

    fun updateSummary(summary: String) {
        val targetId = uiState.value.screenshot?.id ?: return
        viewModelScope.launch {
            repository.updateSummary(targetId, summary)
            snackbarMessage.value = "Summary updated"
        }
    }

    fun updateUserNote(note: String) {
        val targetId = uiState.value.screenshot?.id ?: return
        if (targetId == ScreenshotRepository.EXTERNAL_VIEW_ITEM_ID) return
        viewModelScope.launch {
            repository.updateUserNote(targetId, note)
        }
    }

    fun toggleCollectionMembership(collectionId: Long) {
        val targetId = uiState.value.screenshot?.id ?: return
        if (targetId == ScreenshotRepository.EXTERNAL_VIEW_ITEM_ID) return
        val currentlyIn = collectionId in uiState.value.assignedCollectionIds
        val colName = uiState.value.customCollections.firstOrNull { it.id == collectionId }?.name
        viewModelScope.launch {
            repository.toggleMediaInCollection(collectionId, targetId, currentlyIn)
            if (colName != null) {
                snackbarMessage.value = if (currentlyIn) {
                    "Removed from \"$colName\""
                } else {
                    "Added to \"$colName\""
                }
            }
        }
    }

    fun createCollectionAndAssign(
        name: String,
        iconKey: String,
        colorHex: Long,
        autoSortKeywords: String,
        applyToExisting: Boolean
    ) {
        val targetId = uiState.value.screenshot?.id ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val (colId, matched) = repository.createCollection(
                name = trimmed,
                iconKey = iconKey,
                colorHex = colorHex,
                autoSortKeywords = autoSortKeywords,
                applyToExisting = applyToExisting
            )
            if (colId > 0L && targetId != ScreenshotRepository.EXTERNAL_VIEW_ITEM_ID) {
                repository.addMediaItemsToCollection(colId, listOf(targetId))
            }
            snackbarMessage.value = if (matched > 0) {
                "Created \"$trimmed\" & auto-sorted $matched items"
            } else {
                "Added to new collection \"$trimmed\""
            }
        }
    }

    fun updateCollection(collection: CustomCollectionEntity, applyToExisting: Boolean) {
        if (collection.name.isBlank()) return
        viewModelScope.launch {
            val matched = repository.updateCollection(collection, applyToExisting)
            snackbarMessage.value = if (matched > 0) {
                "Updated \"${collection.name.trim()}\" • Auto-sorted $matched items"
            } else {
                "Updated \"${collection.name.trim()}\""
            }
        }
    }

    fun deleteCollection(collectionId: Long) {
        val name = uiState.value.customCollections.firstOrNull { it.id == collectionId }?.name
        viewModelScope.launch {
            repository.deleteCollection(collectionId)
            snackbarMessage.value = if (name != null) "Deleted \"$name\"" else "Collection deleted"
        }
    }

    fun removePhotoFromPersonCluster(clusterId: Long, clusterLabel: String) {
        val targetId = uiState.value.screenshot?.id ?: return
        if (targetId == ScreenshotRepository.EXTERNAL_VIEW_ITEM_ID) return
        viewModelScope.launch {
            val removed = repository.removePhotosFromCluster(clusterId, listOf(targetId))
            if (removed > 0) {
                snackbarMessage.value = "Removed from \"$clusterLabel\""
            }
        }
    }

    fun addPhotoToPersonCluster(clusterId: Long, clusterLabel: String) {
        val targetId = uiState.value.screenshot?.id ?: return
        if (targetId == ScreenshotRepository.EXTERNAL_VIEW_ITEM_ID) return
        viewModelScope.launch {
            val added = repository.addPhotosToCluster(clusterId, listOf(targetId))
            if (added > 0) {
                snackbarMessage.value = "Tagged in \"$clusterLabel\""
            }
        }
    }

    /**
     * Explicit 1-tap on-demand AI summary generation using the user's configured Cloud AI key.
     */
    fun generateAiSummary() {
        val targetId = uiState.value.screenshot?.id ?: return
        if (isReanalyzing.value) return
        viewModelScope.launch {
            isReanalyzing.value = true
            try {
                val result = repository.reanalyzeScreenshot(targetId)
                result.fold(
                    onSuccess = {
                        snackbarMessage.value = "Summary updated with ${uiState.value.aiProviderLabel}"
                    },
                    onFailure = { err ->
                        snackbarMessage.value = err.message ?: "Could not generate AI summary"
                    }
                )
            } finally {
                isReanalyzing.value = false
            }
        }
    }

    suspend fun testAndSaveCloudAi(config: CloudAiConfig): Result<String> {
        val result = repository.testCloudAiConnection(config)
        if (result.isSuccess) {
            repository.saveCloudAiConfiguration(
                mode = config.mode,
                otherPreset = config.otherPreset,
                apiKey = config.apiKey,
                verified = true,
                indexingModel = config.indexingModel,
                askModel = config.askModel,
                customBaseUrl = config.customBaseUrl,
                indexingBatchSize = config.indexingBatchSizeOverride
            )
            snackbarMessage.value = "Connected! Ready to use AI."
        }
        return result
    }

    suspend fun saveOfflineOnlyAi() {
        repository.saveCloudAiConfiguration(
            mode = AiProviderMode.OFFLINE_ONLY,
            otherPreset = OtherAiProviderPreset.OPENAI,
            apiKey = "",
            verified = false,
            indexingModel = "",
            askModel = "",
            customBaseUrl = ""
        )
        snackbarMessage.value = "Switched to 100% Offline Only mode"
    }

    fun moveToLockbox(
        onNeedsPublicDeletePrompt: (IntentSender) -> Unit,
        onMovedWithoutPrompt: (Boolean) -> Unit
    ) {
        val targetId = uiState.value.screenshot?.id ?: return
        if (isLockboxBusy.value) return
        viewModelScope.launch {
            isLockboxBusy.value = true
            try {
                val result = repository.moveToLockbox(targetId)
                result.fold(
                    onSuccess = { moveResult ->
                        advanceOrExitAfterRemoval(targetId)
                        if (moveResult.publicDeleteIntentSender != null) {
                            onNeedsPublicDeletePrompt(moveResult.publicDeleteIntentSender)
                        } else {
                            onMovedWithoutPrompt(moveResult.deletedPublicCopyLegacy)
                        }
                    },
                    onFailure = { err ->
                        snackbarMessage.value = "Failed to move to Lockbox: ${err.message ?: "error"}"
                    }
                )
            } finally {
                isLockboxBusy.value = false
            }
        }
    }

    fun exportFromLockboxToGallery() {
        val targetId = uiState.value.screenshot?.id ?: return
        if (isLockboxBusy.value) return
        viewModelScope.launch {
            isLockboxBusy.value = true
            try {
                val result = repository.exportFromLockboxToGallery(targetId)
                snackbarMessage.value = result.fold(
                    onSuccess = { "Exported back to gallery and unlocked" },
                    onFailure = { err -> err.message ?: "Failed to export to gallery" }
                )
            } finally {
                isLockboxBusy.value = false
            }
        }
    }

    fun toggleFavorite() {
        val current = uiState.value.screenshot ?: return
        if (current.id == ScreenshotRepository.EXTERNAL_VIEW_ITEM_ID || current.isLocked) return
        val nextFavorite = !current.isFavorite
        viewModelScope.launch {
            repository.setFavorite(current.id, nextFavorite)
            snackbarMessage.value = if (nextFavorite) "Added to Favorites" else "Removed from Favorites"
        }
    }

    fun toggleArchive() {
        val current = uiState.value.screenshot ?: return
        viewModelScope.launch {
            val nextArchived = !current.isArchived
            repository.setArchived(current.id, nextArchived)
            snackbarMessage.value = if (nextArchived) "Moved to Archive" else "Restored to Vault"
            if (nextArchived) {
                advanceOrExitAfterRemoval(current.id)
            }
        }
    }

    fun dismissLockboxPrompt() {
        val targetId = uiState.value.screenshot?.id ?: return
        if (targetId == ScreenshotRepository.EXTERNAL_VIEW_ITEM_ID) return
        viewModelScope.launch {
            repository.dismissLockboxPrompt(targetId)
        }
    }

    fun requestDelete(onLaunchIntentSender: (IntentSender) -> Unit) {
        val current = uiState.value.screenshot ?: return
        if (current.id == ScreenshotRepository.EXTERNAL_VIEW_ITEM_ID) return
        if (current.isLocked || current.isTrashed) {
            delete()
            return
        }
        viewModelScope.launch {
            try {
                val prep = repository.prepareBatchTrash(listOf(current))
                val immediateIds = (prep.legacyDeletedIds + prep.alreadyMissingIds).distinct()
                if (immediateIds.isNotEmpty()) {
                    val remaining = uiState.value.mediaItems.filterNot { it.id == current.id }
                    if (remaining.isNotEmpty()) {
                        advanceOrExitAfterRemoval(current.id)
                    }
                    repository.finalizeBatchTrash(immediateIds)
                    undoTrashIds.value = immediateIds
                } else if (prep.intentSender != null && prep.pendingConfirmationIds.isNotEmpty()) {
                    pendingTrashIds = prep.pendingConfirmationIds
                    onLaunchIntentSender(prep.intentSender)
                }
            } catch (e: Exception) {
                snackbarMessage.value = "Could not move to Trash: ${e.message ?: "error"}"
            }
        }
    }

    fun onTrashConfirmationResult(confirmed: Boolean) {
        val ids = pendingTrashIds
        pendingTrashIds = emptyList()
        viewModelScope.launch {
            if (confirmed && ids.isNotEmpty()) {
                val remaining = uiState.value.mediaItems.filterNot { it.id in ids }
                if (remaining.isNotEmpty()) {
                    ids.forEach { advanceOrExitAfterRemoval(it) }
                }
                repository.finalizeBatchTrash(ids)
                undoTrashIds.value = ids
            } else if (!confirmed) {
                snackbarMessage.value = "Move to Trash cancelled"
            }
        }
    }

    fun undoLastTrash() {
        val ids = undoTrashIds.value
        if (ids.isEmpty()) return
        undoTrashIds.value = emptyList()
        viewModelScope.launch {
            try {
                val entities = repository.getScreenshotsByIds(ids)
                if (entities.isNotEmpty()) {
                    val prep = repository.prepareBatchRestoreFromTrash(entities)
                    val immediateIds = (prep.legacyDeletedIds + prep.alreadyMissingIds).distinct()
                    if (immediateIds.isNotEmpty()) {
                        repository.finalizeBatchRestoreFromTrash(immediateIds)
                    } else {
                        repository.finalizeBatchRestoreFromTrash(ids)
                    }
                } else {
                    repository.finalizeBatchRestoreFromTrash(ids)
                }
                val firstRestored = ids.first()
                val restoredBrowse = (listOf(firstRestored) + uiState.value.mediaItems.map { it.id }).distinct()
                repository.setDetailBrowseIds(restoredBrowse)
                activeItemId.value = firstRestored
                shouldNavigateBack.value = false
                snackbarMessage.value = "Restored from Trash"
            } catch (e: Exception) {
                snackbarMessage.value = "Could not undo trash: ${e.message ?: "error"}"
            }
        }
    }

    fun clearUndoTrash() {
        val hadUndo = undoTrashIds.value.isNotEmpty()
        undoTrashIds.value = emptyList()
        if (hadUndo) {
            val currentEntity = uiState.value.screenshot
            if (currentEntity == null || (currentEntity.isTrashed && uiState.value.mediaItems.all { it.isTrashed })) {
                shouldNavigateBack.value = true
            }
        }
    }

    fun delete() {
        val targetId = uiState.value.screenshot?.id ?: return
        viewModelScope.launch {
            advanceOrExitAfterRemoval(targetId)
            repository.deleteScreenshot(targetId)
            snackbarMessage.value = "Removed from VaultShot"
        }
    }

    private fun advanceOrExitAfterRemoval(removedId: Long) {
        val currentList = uiState.value.mediaItems
        val currentIndex = currentList.indexOfFirst { it.id == removedId }
        val remaining = currentList.filterNot { it.id == removedId }
        if (remaining.isEmpty()) {
            shouldNavigateBack.value = true
        } else {
            val nextIndex = if (currentIndex >= 0) {
                currentIndex.coerceAtMost(remaining.lastIndex)
            } else {
                0
            }
            activeItemId.value = remaining[nextIndex].id
            repository.setDetailBrowseIds(remaining.map { it.id })
        }
    }

    fun evaluateSensitivity(items: List<ScreenshotEntity>): SelectionSensitivityResult {
        return shareLinkManager?.evaluateSensitivity(items) ?: SensitivityDetector.evaluate(items)
    }

    fun startShareLink(
        items: List<ScreenshotEntity>,
        mode: SharingMode,
        expiry: ShareExpiryOption,
        stripExif: Boolean = true
    ) {
        val manager = shareLinkManager ?: run {
            _shareLinkState.value = ShareLinkUiState.Error("Share Link service is unavailable.")
            return
        }
        shareLinkJob?.cancel()
        _shareLinkState.value = ShareLinkUiState.Uploading(
            ShareUploadProgress(
                stage = "Starting upload…",
                fraction = 0.02f,
                currentItem = 0,
                totalItems = items.size
            )
        )
        shareLinkJob = viewModelScope.launch {
            try {
                val success = manager.createShareLink(
                    items = items,
                    mode = mode,
                    expiry = expiry,
                    stripExif = stripExif,
                    onProgress = { progress ->
                        _shareLinkState.value = ShareLinkUiState.Uploading(progress)
                    }
                )
                _shareLinkState.value = success
            } catch (_: CancellationException) {
                _shareLinkState.value = ShareLinkUiState.Idle
            } catch (t: Throwable) {
                _shareLinkState.value = ShareLinkUiState.Error(
                    t.message?.takeIf { it.isNotBlank() } ?: "Could not create share link."
                )
            }
        }
    }

    fun cancelShareLinkUpload() {
        shareLinkJob?.cancel()
        shareLinkJob = null
        _shareLinkState.value = ShareLinkUiState.Idle
    }

    fun resetShareLinkState() {
        shareLinkJob?.cancel()
        shareLinkJob = null
        _shareLinkState.value = ShareLinkUiState.Idle
    }

    fun showMessage(msg: String) {
        snackbarMessage.value = msg
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    override fun onCleared() {
        super.onCleared()
        shareLinkJob?.cancel()
        barcodePass.value?.croppedBitmap?.let { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    class Factory(
        private val appContext: Context,
        private val screenshotId: Long,
        private val repository: ScreenshotRepository,
        private val initialSwipeLockedIds: List<Long> = emptyList(),
        private val initialTimestampMs: Long = -1L,
        private val shareLinkManager: ShareLinkManager? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DetailViewModel(
                appContext = appContext,
                initialScreenshotId = screenshotId,
                repository = repository,
                initialSwipeLockedIds = initialSwipeLockedIds,
                initialTimestampMs = initialTimestampMs,
                shareLinkManager = shareLinkManager
            ) as T
        }
    }
}
