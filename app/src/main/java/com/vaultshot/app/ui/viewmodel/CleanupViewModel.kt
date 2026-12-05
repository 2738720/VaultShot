package com.vaultshot.app.ui.viewmodel

import android.content.Intent
import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.cleanup.DuplicateGroup
import com.vaultshot.app.domain.cleanup.DuplicateGroupFinder
import com.vaultshot.app.domain.cleanup.SmartCleanupCandidate
import com.vaultshot.app.domain.cleanup.SmartCleanupGroup
import com.vaultshot.app.domain.cleanup.SmartCleanupResult
import com.vaultshot.app.ui.util.DateFormatters
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class CleanupSectionTab(val label: String) {
    SMART_JUNK("Smart Junk"),
    DUPLICATES("Duplicates"),
    SWIPE_CLEAN("Swipe Clean")
}

enum class SwipeCleanScope(val label: String) {
    ALL_UNREVIEWED("All Unreviewed"),
    BY_MONTH("Month"),
    BY_FOLDER("Folder"),
    RANDOM_MIX("Random Mix")
}

enum class SwipeCleanAction {
    TRASH,
    KEEP
}

data class SwipeMonthOption(
    val key: String,
    val label: String,
    val count: Int
)

data class SwipeFolderOption(
    val key: String,
    val label: String,
    val count: Int
)

data class SwipeDecisionRecord(
    val item: ScreenshotEntity,
    val action: SwipeCleanAction
)

data class CleanupUiState(
    val selectedTab: CleanupSectionTab = CleanupSectionTab.SMART_JUNK,
    val canManageMedia: Boolean = false,
    val dismissedManageMediaBanner: Boolean = false,
    // 1. Smart Junk
    val smartResult: SmartCleanupResult = SmartCleanupResult(),
    val smartUncheckedIds: Set<Long> = emptySet(),
    val isScanningSmartJunk: Boolean = false,
    // 2. Exact Duplicates
    val duplicateGroups: List<DuplicateGroup> = emptyList(),
    val duplicateSelectedIds: Set<Long> = emptySet(),
    val isScanningDuplicates: Boolean = false,
    // 3. Swipe Clean
    val swipeScope: SwipeCleanScope = SwipeCleanScope.ALL_UNREVIEWED,
    val availableMonths: List<SwipeMonthOption> = emptyList(),
    val selectedMonthKey: String? = null,
    val availableFolders: List<SwipeFolderOption> = emptyList(),
    val selectedFolderKey: String? = null,
    val swipeDeck: List<ScreenshotEntity> = emptyList(),
    val folderLabelByItemId: Map<Long, String> = emptyMap(),
    val canUndoSwipe: Boolean = false,
    val sessionTrashedCount: Int = 0,
    val sessionFreedBytes: Long = 0L,
    val sessionKeptCount: Int = 0,
    // Shared status & snackbar
    val isWorking: Boolean = false,
    val totalTrashedCount: Int = 0,
    val totalTrashedBytes: Long = 0L,
    val snackbarMessage: String? = null,
    val canUndoLastTrash: Boolean = false
) {
    val smartFoundCount: Int
        get() = smartResult.totalCount

    val smartReclaimableBytes: Long
        get() = smartResult.totalReclaimableBytes

    val smartGroupedCandidates: Map<SmartCleanupGroup, List<SmartCleanupCandidate>>
        get() = smartResult.groupedCandidates()

    val smartCheckedCandidates: List<SmartCleanupCandidate>
        get() = smartResult.candidates.filter { it.entity.id !in smartUncheckedIds }

    val smartCheckedCount: Int
        get() = smartCheckedCandidates.size

    val smartCheckedBytes: Long
        get() = smartCheckedCandidates.sumOf { it.entity.fileSizeBytes.coerceAtLeast(0L) }

    val smartAllChecked: Boolean
        get() = smartResult.candidates.isNotEmpty() && smartUncheckedIds.isEmpty()

    fun isSmartChecked(id: Long): Boolean = id !in smartUncheckedIds

    val duplicateSelectedItems: List<ScreenshotEntity>
        get() = duplicateGroups
            .flatMap { it.items }
            .filter { it.id in duplicateSelectedIds }

    val duplicateSelectedCount: Int
        get() = duplicateSelectedItems.size

    val duplicateSelectedBytesToFree: Long
        get() = duplicateSelectedItems.sumOf { it.fileSizeBytes.coerceAtLeast(0L) }

    val totalDuplicateExtrasCount: Int
        get() = duplicateGroups.sumOf { it.duplicateItems.size }

    val totalDuplicateReclaimableBytes: Long
        get() = duplicateGroups.sumOf { it.reclaimableBytes }
}

class CleanupViewModel(
    private val repository: ScreenshotRepository,
    initialTab: CleanupSectionTab = CleanupSectionTab.SMART_JUNK
) : ViewModel() {

    private val selectedTab = MutableStateFlow(initialTab)
    private val canManageMediaFlow = MutableStateFlow(repository.canManageMedia())

    // Smart Junk state
    private val smartUncheckedIds = MutableStateFlow<Set<Long>>(emptySet())
    private val isScanningSmartJunk = MutableStateFlow(false)

    // Duplicates state
    private val duplicateManualOverrides = MutableStateFlow<Map<Long, Boolean>>(emptyMap())
    private val isScanningDuplicates = MutableStateFlow(false)
    private val exactContentHashes = MutableStateFlow<Map<Long, String>>(emptyMap())
    private val attemptedSizeIds = mutableSetOf<Long>()

    // Swipe Clean state
    private val swipeScope = MutableStateFlow(SwipeCleanScope.ALL_UNREVIEWED)
    private val selectedMonthKey = MutableStateFlow<String?>(null)
    private val selectedFolderKey = MutableStateFlow<String?>(null)
    private val randomSeed = MutableStateFlow(System.currentTimeMillis())
    private val swipeHistory = MutableStateFlow<List<SwipeDecisionRecord>>(emptyList())
    private val sessionReviewedIds = MutableStateFlow<Set<Long>>(emptySet())
    private val undoneReviewedIds = MutableStateFlow<Set<Long>>(emptySet())
    private val deviceFolderNamesByBucket = MutableStateFlow<Map<String, String>>(emptyMap())
    private val sessionTrashedCount = MutableStateFlow(0)
    private val sessionFreedBytes = MutableStateFlow(0L)
    private val sessionKeptCount = MutableStateFlow(0)

    // Shared batch trash / undo state
    private val isWorking = MutableStateFlow(false)
    private val totalTrashedCount = MutableStateFlow(0)
    private val totalTrashedBytes = MutableStateFlow(0L)
    private val snackbarMessage = MutableStateFlow<String?>(null)
    private val lastTrashedBatchIds = MutableStateFlow<List<Long>>(emptyList())

    private var pendingBatchTrashIds: List<Long> = emptyList()
    private var pendingBatchTrashBytes: Long = 0L
    private var pendingSwipeTrashItem: ScreenshotEntity? = null

    init {
        refreshSmartJunkScan()
        loadDeviceFolders()
        observeExactDuplicates()
    }

    private fun loadDeviceFolders() {
        viewModelScope.launch {
            runCatching { repository.queryDeviceFolders() }
                .onSuccess { folders ->
                    deviceFolderNamesByBucket.value = folders.associate { it.bucketId to it.displayName }
                }
        }
    }

    private fun observeExactDuplicates() {
        viewModelScope.launch {
            repository.activeScreenshots.collect { items ->
                isScanningDuplicates.value = true
                try {
                    val needSize = items.filter { it.fileSizeBytes <= 0L && it.id !in attemptedSizeIds }
                    if (needSize.isNotEmpty()) {
                        attemptedSizeIds.addAll(needSize.map { it.id })
                        repository.backfillMissingFileSizes(needSize)
                    }

                    val exactMap = repository.computeExactHashesForSameSizeItems(items)
                    if (exactMap != exactContentHashes.value) {
                        exactContentHashes.value = exactMap
                    }
                } finally {
                    isScanningDuplicates.value = false
                }
            }
        }
    }

    private data class CoreFlows(
        val activeItems: List<ScreenshotEntity>,
        val smartResult: SmartCleanupResult,
        val settingsDismissedBanner: Boolean,
        val persistedReviewedIds: Set<Long>,
        val exactHashes: Map<Long, String>,
        val bucketNames: Map<String, String>
    )

    private val coreFlows = combine(
        repository.activeScreenshots,
        repository.smartCleanupResult,
        repository.settings,
        exactContentHashes,
        deviceFolderNamesByBucket
    ) { activeItems, smartResult, settings, exactHashes, bucketNames ->
        CoreFlows(
            activeItems = activeItems,
            smartResult = smartResult,
            settingsDismissedBanner = settings.dismissedManageMediaBanner,
            persistedReviewedIds = settings.swipeCleanReviewedIds,
            exactHashes = exactHashes,
            bucketNames = bucketNames
        )
    }

    val uiState: StateFlow<CleanupUiState> = combine(
        coreFlows,
        selectedTab,
        canManageMediaFlow,
        smartUncheckedIds,
        isScanningSmartJunk,
        duplicateManualOverrides,
        isScanningDuplicates,
        swipeScope,
        selectedMonthKey,
        selectedFolderKey,
        randomSeed,
        swipeHistory,
        sessionReviewedIds,
        undoneReviewedIds,
        sessionTrashedCount,
        sessionFreedBytes,
        sessionKeptCount,
        isWorking,
        totalTrashedCount,
        totalTrashedBytes,
        snackbarMessage,
        lastTrashedBatchIds
    ) { values ->
        val core = values[0] as CoreFlows
        val tab = values[1] as CleanupSectionTab
        val canManage = values[2] as Boolean
        @Suppress("UNCHECKED_CAST")
        val uncheckedSmart = values[3] as Set<Long>
        val scanningSmart = values[4] as Boolean
        @Suppress("UNCHECKED_CAST")
        val dupOverrides = values[5] as Map<Long, Boolean>
        val scanningDups = values[6] as Boolean
        val scope = values[7] as SwipeCleanScope
        val monthKey = values[8] as String?
        val folderKey = values[9] as String?
        val seed = values[10] as Long
        @Suppress("UNCHECKED_CAST")
        val history = values[11] as List<SwipeDecisionRecord>
        @Suppress("UNCHECKED_CAST")
        val inSessionReviewed = values[12] as Set<Long>
        @Suppress("UNCHECKED_CAST")
        val undoneIds = values[13] as Set<Long>
        val sTrashedCount = values[14] as Int
        val sFreedBytes = values[15] as Long
        val sKeptCount = values[16] as Int
        val working = values[17] as Boolean
        val tTrashedCount = values[18] as Int
        val tTrashedBytes = values[19] as Long
        val message = values[20] as String?
        @Suppress("UNCHECKED_CAST")
        val undoBatchIds = values[21] as List<Long>

        // 1. Smart Junk
        val validSmartIds = core.smartResult.candidates.mapTo(HashSet()) { it.entity.id }
        val activeSmartUnchecked = uncheckedSmart.filterTo(HashSet()) { it in validSmartIds }

        // 2. Exact Duplicates (100% identical fileSize + SHA-256, oldest original kept)
        val dupGroups = DuplicateGroupFinder.findGroups(
            items = core.activeItems,
            exactContentHashes = core.exactHashes
        )
        val selectedDupIds = buildSet {
            dupGroups.forEach { group ->
                group.items.forEach { item ->
                    val defaultSelected = item.id != group.bestItemId
                    val isSelected = dupOverrides[item.id] ?: defaultSelected
                    if (isSelected) add(item.id)
                }
            }
        }

        // 3. Swipe Clean deck & scope options
        val effectiveReviewedIds = (core.persistedReviewedIds + inSessionReviewed) - undoneIds
        val unreviewedItems = core.activeItems.filter { item ->
            !item.isLocked && !item.isTrashed && !item.isArchived && item.id !in effectiveReviewedIds
        }

        val folderLabelById = HashMap<Long, String>(unreviewedItems.size)
        val folderKeyById = HashMap<Long, String>(unreviewedItems.size)
        val monthKeyById = HashMap<Long, String>(unreviewedItems.size)
        val monthLabelByKey = LinkedHashMap<String, String>()
        val monthCountByKey = LinkedHashMap<String, Int>()
        val folderLabelByKey = LinkedHashMap<String, String>()
        val folderCountByKey = LinkedHashMap<String, Int>()

        for (item in unreviewedItems) {
            val (mKey, mLabel) = computeMonthKeyAndLabel(item.capturedAtMillis)
            monthKeyById[item.id] = mKey
            monthLabelByKey.putIfAbsent(mKey, mLabel)
            monthCountByKey[mKey] = (monthCountByKey[mKey] ?: 0) + 1

            val (fKey, fLabel) = resolveFolderKeyAndLabel(item, core.bucketNames)
            folderKeyById[item.id] = fKey
            folderLabelById[item.id] = fLabel
            folderLabelByKey.putIfAbsent(fKey, fLabel)
            folderCountByKey[fKey] = (folderCountByKey[fKey] ?: 0) + 1
        }

        val months = monthCountByKey.entries
            .sortedByDescending { it.key }
            .map { (k, count) ->
                SwipeMonthOption(
                    key = k,
                    label = monthLabelByKey[k] ?: k,
                    count = count
                )
            }

        val folders = folderCountByKey.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { folderLabelByKey[it.key] ?: it.key })
            .map { (k, count) ->
                SwipeFolderOption(
                    key = k,
                    label = folderLabelByKey[k] ?: k,
                    count = count
                )
            }

        val activeMonthKey = monthKey?.takeIf { key -> months.any { it.key == key } }
            ?: months.firstOrNull()?.key
        val activeFolderKey = folderKey?.takeIf { key -> folders.any { it.key == key } }
            ?: folders.firstOrNull()?.key

        val deck = when (scope) {
            SwipeCleanScope.ALL_UNREVIEWED -> unreviewedItems
            SwipeCleanScope.BY_MONTH -> {
                if (activeMonthKey == null) emptyList()
                else unreviewedItems.filter { monthKeyById[it.id] == activeMonthKey }
            }
            SwipeCleanScope.BY_FOLDER -> {
                if (activeFolderKey == null) emptyList()
                else unreviewedItems.filter { folderKeyById[it.id] == activeFolderKey }
            }
            SwipeCleanScope.RANDOM_MIX -> {
                unreviewedItems.shuffled(Random(seed))
            }
        }

        CleanupUiState(
            selectedTab = tab,
            canManageMedia = canManage,
            dismissedManageMediaBanner = core.settingsDismissedBanner,
            smartResult = core.smartResult,
            smartUncheckedIds = activeSmartUnchecked,
            isScanningSmartJunk = scanningSmart,
            duplicateGroups = dupGroups,
            duplicateSelectedIds = selectedDupIds,
            isScanningDuplicates = scanningDups,
            swipeScope = scope,
            availableMonths = months,
            selectedMonthKey = activeMonthKey,
            availableFolders = folders,
            selectedFolderKey = activeFolderKey,
            swipeDeck = deck,
            folderLabelByItemId = folderLabelById,
            canUndoSwipe = history.isNotEmpty(),
            sessionTrashedCount = sTrashedCount,
            sessionFreedBytes = sFreedBytes,
            sessionKeptCount = sKeptCount,
            isWorking = working,
            totalTrashedCount = tTrashedCount,
            totalTrashedBytes = tTrashedBytes,
            snackbarMessage = message,
            canUndoLastTrash = undoBatchIds.isNotEmpty()
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = CleanupUiState(
            selectedTab = initialTab,
            canManageMedia = repository.canManageMedia(),
            isScanningSmartJunk = true
        )
    )

    fun selectTab(tab: CleanupSectionTab) {
        selectedTab.value = tab
    }

    fun refreshManageMediaPermission() {
        canManageMediaFlow.value = repository.canManageMedia()
    }

    fun createManageMediaIntent(): Intent = repository.createManageMediaIntent()

    fun dismissManageMediaBanner() {
        viewModelScope.launch {
            repository.dismissManageMediaBanner()
        }
    }

    // -------------------------------------------------------------------------
    // Section 1: Smart Junk
    // -------------------------------------------------------------------------

    fun refreshSmartJunkScan() {
        if (isScanningSmartJunk.value) return
        viewModelScope.launch {
            isScanningSmartJunk.value = true
            try {
                repository.scanSmartCleanupNow(backfillSizes = true)
            } finally {
                isScanningSmartJunk.value = false
            }
        }
    }

    fun toggleSmartJunkChecked(id: Long) {
        smartUncheckedIds.update { current ->
            if (id in current) current - id else current + id
        }
    }

    fun selectAllSmartJunk() {
        smartUncheckedIds.value = emptySet()
    }

    fun clearAllSmartJunkChecks() {
        val allIds = uiState.value.smartResult.candidates.mapTo(HashSet()) { it.entity.id }
        smartUncheckedIds.value = allIds
    }

    fun keepSmartJunkItem(id: Long) {
        viewModelScope.launch {
            repository.dismissSmartCleanupItem(id)
            smartUncheckedIds.update { it - id }
            lastTrashedBatchIds.value = emptyList()
            snackbarMessage.value = "Kept — won't be suggested again"
        }
    }

    fun requestCleanSmartJunk(onLaunchIntentSender: (IntentSender) -> Unit) {
        val items = uiState.value.smartCheckedCandidates.map { it.entity }
        executeBatchTrash(
            items = items,
            itemLabelSingular = "junk item",
            itemLabelPlural = "junk items",
            onImmediateComplete = { ids ->
                smartUncheckedIds.update { it - ids.toSet() }
            },
            onLaunchIntentSender = onLaunchIntentSender
        )
    }

    // -------------------------------------------------------------------------
    // Section 2: Duplicates (Exact Only)
    // -------------------------------------------------------------------------

    fun toggleDuplicateSelection(itemId: Long, isOldestOriginal: Boolean) {
        duplicateManualOverrides.update { current ->
            val currentSelected = current[itemId] ?: !isOldestOriginal
            current + (itemId to !currentSelected)
        }
    }

    fun resetDuplicateSelectionToOldestOnly() {
        duplicateManualOverrides.value = emptyMap()
        lastTrashedBatchIds.value = emptyList()
        snackbarMessage.value = "Auto-selected all duplicate copies (keeping oldest original in each set)"
    }

    fun requestCleanAllDuplicates(onLaunchIntentSender: (IntentSender) -> Unit) {
        // 1-tap Clean All Duplicates: ensures oldest original in every group is kept and trashes all extra copies
        duplicateManualOverrides.value = emptyMap()
        val allExtras = uiState.value.duplicateGroups.flatMap { it.duplicateItems }
        val itemsToTrash = allExtras.ifEmpty { uiState.value.duplicateSelectedItems }
        executeBatchTrash(
            items = itemsToTrash,
            itemLabelSingular = "exact duplicate",
            itemLabelPlural = "exact duplicates",
            onImmediateComplete = { ids ->
                duplicateManualOverrides.update { it - ids.toSet() }
            },
            onLaunchIntentSender = onLaunchIntentSender
        )
    }

    fun requestCleanSelectedDuplicates(onLaunchIntentSender: (IntentSender) -> Unit) {
        val selected = uiState.value.duplicateSelectedItems
        executeBatchTrash(
            items = selected,
            itemLabelSingular = "exact duplicate",
            itemLabelPlural = "exact duplicates",
            onImmediateComplete = { ids ->
                duplicateManualOverrides.update { it - ids.toSet() }
            },
            onLaunchIntentSender = onLaunchIntentSender
        )
    }

    // -------------------------------------------------------------------------
    // Section 3: Swipe Clean (Tinder-Style Cleaner)
    // -------------------------------------------------------------------------

    fun selectSwipeScope(scope: SwipeCleanScope) {
        swipeScope.value = scope
        if (scope == SwipeCleanScope.RANDOM_MIX) {
            randomSeed.value = System.currentTimeMillis()
        }
    }

    fun selectSwipeMonth(monthKey: String) {
        selectedMonthKey.value = monthKey
    }

    fun selectSwipeFolder(folderKey: String) {
        selectedFolderKey.value = folderKey
    }

    fun reshuffleRandomMix() {
        randomSeed.value = System.currentTimeMillis()
    }

    fun swipeKeepCard(item: ScreenshotEntity) {
        viewModelScope.launch {
            undoneReviewedIds.update { it - item.id }
            sessionReviewedIds.update { it + item.id }
            swipeHistory.update { it + SwipeDecisionRecord(item = item, action = SwipeCleanAction.KEEP) }
            sessionKeptCount.update { it + 1 }
            repository.markSwipeCleanItemReviewed(item.id)
        }
    }

    fun swipeTrashCard(
        item: ScreenshotEntity,
        onLaunchIntentSender: (IntentSender) -> Unit
    ) {
        if (isWorking.value) return
        viewModelScope.launch {
            val prep = repository.prepareBatchTrash(listOf(item))
            val immediateIds = (prep.legacyDeletedIds + prep.alreadyMissingIds).distinct()
            val itemBytes = item.fileSizeBytes.coerceAtLeast(0L)

            if (immediateIds.isNotEmpty()) {
                repository.finalizeBatchTrash(immediateIds)
                recordSwipeTrashSuccess(item, itemBytes)
            } else if (prep.intentSender != null && prep.pendingConfirmationIds.isNotEmpty()) {
                pendingSwipeTrashItem = item
                onLaunchIntentSender(prep.intentSender)
            }
        }
    }

    private suspend fun recordSwipeTrashSuccess(item: ScreenshotEntity, itemBytes: Long) {
        undoneReviewedIds.update { it - item.id }
        sessionReviewedIds.update { it + item.id }
        swipeHistory.update { it + SwipeDecisionRecord(item = item, action = SwipeCleanAction.TRASH) }
        sessionTrashedCount.update { it + 1 }
        sessionFreedBytes.update { it + itemBytes }
        totalTrashedCount.update { it + 1 }
        totalTrashedBytes.update { it + itemBytes }
        repository.markSwipeCleanItemReviewed(item.id)
    }

    fun undoLastSwipe() {
        val historyList = swipeHistory.value
        if (historyList.isEmpty()) return
        val lastRecord = historyList.last()
        swipeHistory.value = historyList.dropLast(1)

        viewModelScope.launch {
            val item = lastRecord.item
            sessionReviewedIds.update { it - item.id }
            undoneReviewedIds.update { it + item.id }

            when (lastRecord.action) {
                SwipeCleanAction.TRASH -> {
                    val bytes = item.fileSizeBytes.coerceAtLeast(0L)
                    val trashedCopy = item.copy(isTrashed = true, trashedAt = System.currentTimeMillis())
                    runCatching {
                        repository.prepareBatchRestoreFromTrash(listOf(trashedCopy))
                        repository.finalizeBatchRestoreFromTrash(listOf(item.id))
                    }
                    sessionTrashedCount.update { (it - 1).coerceAtLeast(0) }
                    sessionFreedBytes.update { (it - bytes).coerceAtLeast(0L) }
                    totalTrashedCount.update { (it - 1).coerceAtLeast(0) }
                    totalTrashedBytes.update { (it - bytes).coerceAtLeast(0L) }
                    lastTrashedBatchIds.value = emptyList()
                    snackbarMessage.value = "Restored ${item.displayName} from Trash"
                }

                SwipeCleanAction.KEEP -> {
                    sessionKeptCount.update { (it - 1).coerceAtLeast(0) }
                }
            }
        }
    }

    fun resetSwipeCleanDeck() {
        viewModelScope.launch {
            repository.resetSwipeCleanReviewedIds()
            sessionReviewedIds.value = emptySet()
            undoneReviewedIds.value = emptySet()
            swipeHistory.value = emptyList()
        }
    }

    // -------------------------------------------------------------------------
    // Shared Batch Trash & 4-Second Undo Snackbar
    // -------------------------------------------------------------------------

    private fun executeBatchTrash(
        items: List<ScreenshotEntity>,
        itemLabelSingular: String,
        itemLabelPlural: String,
        onImmediateComplete: (List<Long>) -> Unit,
        onLaunchIntentSender: (IntentSender) -> Unit
    ) {
        if (items.isEmpty() || isWorking.value) return

        viewModelScope.launch {
            isWorking.value = true
            try {
                val prep = repository.prepareBatchTrash(items)
                val immediateIds = (prep.legacyDeletedIds + prep.alreadyMissingIds).distinct()
                val bytesById = items.associate { it.id to it.fileSizeBytes.coerceAtLeast(0L) }

                if (immediateIds.isNotEmpty()) {
                    val immediateBytes = immediateIds.sumOf { bytesById[it] ?: 0L }
                    repository.finalizeBatchTrash(immediateIds)
                    onImmediateComplete(immediateIds)
                    totalTrashedCount.update { it + immediateIds.size }
                    totalTrashedBytes.update { it + immediateBytes }
                    lastTrashedBatchIds.value = immediateIds
                }

                if (prep.intentSender != null && prep.pendingConfirmationIds.isNotEmpty()) {
                    pendingBatchTrashIds = prep.pendingConfirmationIds
                    pendingBatchTrashBytes = prep.pendingConfirmationIds.sumOf { bytesById[it] ?: 0L }
                    onLaunchIntentSender(prep.intentSender)
                } else {
                    isWorking.value = false
                    if (immediateIds.isNotEmpty()) {
                        val freedLabel = DateFormatters.formatStorageMb(
                            immediateIds.sumOf { bytesById[it] ?: 0L }
                        )
                        val label = if (immediateIds.size == 1) itemLabelSingular else itemLabelPlural
                        snackbarMessage.value =
                            "Moved ${immediateIds.size} $label to Trash • $freedLabel"
                    }
                }
            } catch (e: Exception) {
                isWorking.value = false
                lastTrashedBatchIds.value = emptyList()
                snackbarMessage.value = "Could not move items to Trash: ${e.message ?: "error"}"
            }
        }
    }

    fun onTrashIntentResult(confirmed: Boolean) {
        val swipeItem = pendingSwipeTrashItem
        if (swipeItem != null) {
            pendingSwipeTrashItem = null
            viewModelScope.launch {
                if (confirmed) {
                    repository.finalizeBatchTrash(listOf(swipeItem.id))
                    recordSwipeTrashSuccess(swipeItem, swipeItem.fileSizeBytes.coerceAtLeast(0L))
                }
            }
            return
        }

        val ids = pendingBatchTrashIds
        val bytes = pendingBatchTrashBytes
        pendingBatchTrashIds = emptyList()
        pendingBatchTrashBytes = 0L

        viewModelScope.launch {
            try {
                if (confirmed && ids.isNotEmpty()) {
                    repository.finalizeBatchTrash(ids)
                    smartUncheckedIds.update { it - ids.toSet() }
                    duplicateManualOverrides.update { it - ids.toSet() }
                    totalTrashedCount.update { it + ids.size }
                    totalTrashedBytes.update { it + bytes }
                    lastTrashedBatchIds.value = ids
                    snackbarMessage.value =
                        "Moved ${ids.size} item${if (ids.size == 1) "" else "s"} to Trash • ${DateFormatters.formatStorageMb(bytes)}"
                } else if (!confirmed) {
                    lastTrashedBatchIds.value = emptyList()
                    snackbarMessage.value = "Move to Trash cancelled"
                }
            } finally {
                isWorking.value = false
            }
        }
    }

    fun undoLastTrash() {
        val ids = lastTrashedBatchIds.value
        if (ids.isEmpty()) return
        lastTrashedBatchIds.value = emptyList()
        viewModelScope.launch {
            val items = repository.getScreenshotsByIds(ids)
            val restoredBytes = items.sumOf { it.fileSizeBytes.coerceAtLeast(0L) }
            if (items.isNotEmpty()) {
                repository.prepareBatchRestoreFromTrash(items)
            }
            repository.finalizeBatchRestoreFromTrash(ids)
            totalTrashedCount.update { (it - ids.size).coerceAtLeast(0) }
            totalTrashedBytes.update { (it - restoredBytes).coerceAtLeast(0L) }
            snackbarMessage.value = if (ids.size == 1) {
                "Restored item from Trash"
            } else {
                "Restored ${ids.size} items from Trash"
            }
        }
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    private fun computeMonthKeyAndLabel(capturedAtMillis: Long): Pair<String, String> {
        val safeMillis = if (capturedAtMillis > 0L) capturedAtMillis else System.currentTimeMillis()
        val zdt = Instant.ofEpochMilli(safeMillis).atZone(ZoneId.systemDefault())
        val key = DateTimeFormatter.ofPattern("yyyy-MM", Locale.US).format(zdt)
        val label = DateTimeFormatter.ofPattern("MMM yyyy", Locale.getDefault()).format(zdt)
        return key to label
    }

    private fun resolveFolderKeyAndLabel(
        item: ScreenshotEntity,
        bucketNames: Map<String, String>
    ): Pair<String, String> {
        val bucketId = item.bucketId?.trim()?.takeIf { it.isNotBlank() }
        val mappedName = bucketId?.let { bucketNames[it] }?.takeIf { it.isNotBlank() }
        if (bucketId != null && mappedName != null) {
            return "bucket_$bucketId" to mappedName
        }

        val nameLower = item.displayName.lowercase(Locale.US)
        return when {
            nameLower.contains("screenshot") || item.category.equals("Screenshots", ignoreCase = true) ->
                "folder_screenshots" to "Screenshots"
            nameLower.startsWith("img_") || nameLower.startsWith("vid_") || nameLower.startsWith("pxl_") ->
                "folder_camera" to "Camera"
            nameLower.startsWith("download") ->
                "folder_downloads" to "Download"
            else ->
                "folder_other" to (mappedName ?: "Device Media")
        }
    }

    class Factory(
        private val repository: ScreenshotRepository,
        private val initialTab: CleanupSectionTab = CleanupSectionTab.SMART_JUNK
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return CleanupViewModel(repository, initialTab) as T
        }
    }
}
