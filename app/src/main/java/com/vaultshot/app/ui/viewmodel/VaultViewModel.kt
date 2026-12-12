package com.vaultshot.app.ui.viewmodel

import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import com.vaultshot.app.data.local.CollectionMediaCrossRef
import com.vaultshot.app.data.local.CustomCollectionEntity
import com.vaultshot.app.data.local.PersonClusterWithCover
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.local.VideoMomentEntity
import com.vaultshot.app.data.preferences.AiProviderMode
import com.vaultshot.app.data.preferences.VaultGridLayout
import com.vaultshot.app.data.preferences.VaultSettingsState
import com.vaultshot.app.data.repository.IndexingProgress
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.ai.CloudAiConfig
import com.vaultshot.app.domain.cleanup.SmartCleanupResult
import com.vaultshot.app.domain.media.DeviceMediaFolder
import com.vaultshot.app.domain.search.PeopleSearchQueryParser
import com.vaultshot.app.domain.search.SemanticSearchRanker
import com.vaultshot.app.domain.share.SelectionSensitivityResult
import com.vaultshot.app.domain.share.SensitivityDetector
import com.vaultshot.app.domain.share.ShareExpiryOption
import com.vaultshot.app.domain.share.ShareLinkManager
import com.vaultshot.app.domain.share.ShareLinkUiState
import com.vaultshot.app.domain.share.ShareUploadProgress
import com.vaultshot.app.domain.share.SharingMode
import com.vaultshot.app.domain.worker.CloudAiIndexStatus
import com.vaultshot.app.domain.worker.PeopleClusterProgress
import java.io.FileNotFoundException
import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DynamicCategoryChip(
    val label: String,
    val count: Int
)

data class OnThisDayMemory(
    val item: ScreenshotEntity,
    val yearsAgo: Int,
    val year: Int
)

data class UndoCategoryRemoval(
    val categoryName: String,
    val removedIds: List<Long>,
    val collectionId: Long? = null,
    val previousCategoriesByItemId: Map<Long, String> = emptyMap()
)

data class VaultUiState(
    val searchQuery: String = "",
    val selectedCategory: String? = null,
    val availableCategories: List<DynamicCategoryChip> = emptyList(),
    val onThisDayMemories: List<OnThisDayMemory> = emptyList(),
    val selectedCollectionId: Long? = null,
    val customCollections: List<CustomCollectionEntity> = emptyList(),
    val collectionItemCounts: Map<Long, Int> = emptyMap(),
    val screenshots: List<ScreenshotEntity> = emptyList(),
    val selectedIds: List<Long> = emptyList(),
    val totalVaultCount: Int = 0,
    val favoriteCount: Int = 0,
    val showFavoritesOnly: Boolean = false,
    val trashedCount: Int = 0,
    val smartCleanupCount: Int = 0,
    val aiIndexableTotalCount: Int = 0,
    val aiIndexedCount: Int = 0,
    val unindexedAiCount: Int = 0,
    val indexingProgress: IndexingProgress = IndexingProgress(),
    val cloudAiIndexStatus: CloudAiIndexStatus = CloudAiIndexStatus(),
    val settings: VaultSettingsState = VaultSettingsState(),
    val hasMediaPermission: Boolean = false,
    val isPullRefreshing: Boolean = false,
    val isAiExpandingSearch: Boolean = false,
    val isDeletingSelection: Boolean = false,
    val isExporting: Boolean = false,
    val personClusters: List<PersonClusterWithCover> = emptyList(),
    val allPersonClusters: List<PersonClusterWithCover> = emptyList(),
    val matchedSearchPeople: List<PersonClusterWithCover> = emptyList(),
    val matchedVideoTimestamps: Map<Long, Long> = emptyMap(),
    val peopleClusterProgress: PeopleClusterProgress = PeopleClusterProgress(),
    val unscannedPeopleCount: Int = 0,
    val undoTrashIds: List<Long> = emptyList(),
    val undoCategoryRemoval: UndoCategoryRemoval? = null,
    val snackbarMessage: String? = null,
    val hasLoadedInitialMedia: Boolean = false
) {
    val isMultiSelectMode: Boolean
        get() = selectedIds.isNotEmpty()

    val isAllSelected: Boolean
        get() = selectedCategory == null && selectedCollectionId == null && !showFavoritesOnly

    val selectedCollection: CustomCollectionEntity?
        get() = selectedCollectionId?.let { id -> customCollections.firstOrNull { it.id == id } }

    val activeCategoryOrCollectionName: String?
        get() = selectedCollection?.name ?: selectedCategory

    val selectedItems: List<ScreenshotEntity>
        get() {
            if (selectedIds.isEmpty()) return emptyList()
            val byId = screenshots.associateBy { it.id }
            return selectedIds.mapNotNull { byId[it] }
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class VaultViewModel(
    private val repository: ScreenshotRepository,
    private val shareLinkManager: ShareLinkManager? = null
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val selectedIds = MutableStateFlow<List<Long>>(emptyList())
    private val selectedCategory = MutableStateFlow<String?>(null)
    private val showFavoritesOnly = MutableStateFlow(false)
    private val selectedCollectionId = MutableStateFlow<Long?>(null)
    private val permissionRefreshTrigger = MutableStateFlow(0)
    private val isPullRefreshing = MutableStateFlow(false)
    private val isAiExpandingSearch = MutableStateFlow(false)
    private val aiExpandedSearch = MutableStateFlow<ExpandedSearchState?>(null)
    private val brokenMediaIds = MutableStateFlow<Set<Long>>(emptySet())
    private val isDeletingSelection = MutableStateFlow(false)
    private val isExporting = MutableStateFlow(false)
    private val undoTrashIds = MutableStateFlow<List<Long>>(emptyList())
    private val undoCategoryRemoval = MutableStateFlow<UndoCategoryRemoval?>(null)
    private val snackbarMessage = MutableStateFlow<String?>(null)
    private val _shareLinkState = MutableStateFlow<ShareLinkUiState>(ShareLinkUiState.Idle)
    val shareLinkState: StateFlow<ShareLinkUiState> = _shareLinkState.asStateFlow()

    private val _deviceFolders = MutableStateFlow<List<DeviceMediaFolder>>(emptyList())
    val deviceFolders: StateFlow<List<DeviceMediaFolder>> = _deviceFolders.asStateFlow()

    private val _isLoadingFolders = MutableStateFlow(false)
    val isLoadingFolders: StateFlow<Boolean> = _isLoadingFolders.asStateFlow()

    private val _hasLoadedInitialMedia = MutableStateFlow(false)
    val hasLoadedInitialMedia: StateFlow<Boolean> = _hasLoadedInitialMedia.asStateFlow()

    private data class ExpandedSearchState(
        val normalizedQuery: String,
        val matches: List<ScreenshotEntity>,
        val expandedTerms: List<String>
    )

    private var pendingDeleteIds: List<Long> = emptyList()
    private var aiSearchExpansionJob: Job? = null
    private var lowResultExpansionDebounceJob: Job? = null
    private var shareLinkJob: Job? = null

    init {
        viewModelScope.launch {
            var initialized = false
            var lastWorkId: String? = null
            var lastState: WorkInfo.State? = null
            repository.backgroundScanSnapshots.collect { snapshot ->
                if (!initialized) {
                    initialized = true
                    lastWorkId = snapshot.workId
                    lastState = snapshot.state
                    return@collect
                }
                val wasActive = lastState == WorkInfo.State.ENQUEUED || lastState == WorkInfo.State.RUNNING
                val finishedNow = snapshot.state == WorkInfo.State.SUCCEEDED &&
                    (wasActive || snapshot.workId != lastWorkId)
                lastWorkId = snapshot.workId
                lastState = snapshot.state

                if (finishedNow) {
                    val count = snapshot.indexedCount
                    snackbarMessage.value = if (count > 0) {
                        "Indexed $count new item${if (count == 1) "" else "s"} on-device"
                    } else {
                        "Vault is up to date — no new items found"
                    }
                }
            }
        }
        viewModelScope.launch {
            var initialized = false
            var lastWorkId: String? = null
            var lastState: WorkInfo.State? = null
            repository.cloudAiIndexStatus.collect { status ->
                if (!initialized) {
                    initialized = true
                    lastWorkId = status.workId
                    lastState = status.workState
                    return@collect
                }
                val wasActive = lastState == WorkInfo.State.ENQUEUED || lastState == WorkInfo.State.RUNNING
                val failedNow = status.workState == WorkInfo.State.FAILED &&
                    (wasActive || status.workId != lastWorkId)
                val succeededWithSkips = status.workState == WorkInfo.State.SUCCEEDED &&
                    wasActive &&
                    status.skippedCount > 0 &&
                    status.statusMessage.isNotBlank()
                lastWorkId = status.workId
                lastState = status.workState

                if (failedNow) {
                    val err = status.errorMessage?.takeIf { it.isNotBlank() } ?: "Smart AI Indexing failed"
                    snackbarMessage.value = "AI Indexing error: $err"
                } else if (succeededWithSkips) {
                    snackbarMessage.value = status.statusMessage
                }
            }
        }
    }

    private val searchResultsFlow = combine(
        searchQuery,
        repository.activeScreenshots,
        repository.visiblePersonClustersWithCover.onStart { emit(emptyList()) },
        repository.activeVideoMoments.onStart { emit(emptyList()) }
    ) { query, allActive, _, _ ->
        query to allActive
    }.flatMapLatest { (query, allActive) ->
        flow {
            if (query.isBlank()) {
                emit(allActive)
            } else {
                emit(repository.searchActive(query))
            }
        }
    }

    private val mergedSearchResultsFlow = combine(
        searchQuery,
        searchResultsFlow,
        aiExpandedSearch,
        repository.activeScreenshots
    ) { query, directResults, expandedState, allActive ->
        val normalized = query.trim().lowercase(Locale.US)
        if (normalized.isEmpty() || expandedState == null || expandedState.normalizedQuery != normalized) {
            directResults
        } else {
            val activeById = allActive.associateBy { it.id }
            val directIds = directResults.mapTo(HashSet()) { it.id }
            val liveExpandedOnly = expandedState.matches.mapNotNull { candidate ->
                if (candidate.id in directIds) null else activeById[candidate.id]
            }
            if (liveExpandedOnly.isEmpty()) directResults else directResults + liveExpandedOnly
        }
    }

    private val collectionsBundleFlow = combine(
        selectedCollectionId,
        repository.customCollections.onStart { emit(emptyList()) },
        repository.collectionCrossRefs.onStart { emit(emptyList()) }
    ) { activeColId, collections, crossRefs ->
        Triple(activeColId, collections, crossRefs)
    }

    private val refreshAndBrokenFlow = combine(
        isPullRefreshing,
        brokenMediaIds,
        isAiExpandingSearch,
        undoTrashIds,
        undoCategoryRemoval
    ) { refreshing, broken, expanding, undoIds, undoCatRemoval ->
        RefreshAndBrokenBundle(refreshing, broken, expanding, undoIds, undoCatRemoval)
    }

    private data class RefreshAndBrokenBundle(
        val isPullRefreshing: Boolean,
        val brokenMediaIds: Set<Long>,
        val isAiExpandingSearch: Boolean,
        val undoTrashIds: List<Long>,
        val undoCategoryRemoval: UndoCategoryRemoval?
    )

    private val actionFlagsFlow = combine(
        selectedIds,
        isDeletingSelection,
        isExporting,
        snackbarMessage,
        refreshAndBrokenFlow
    ) { chosen, deleting, exporting, message, bundle ->
        ActionFlags(
            selectedIds = chosen,
            isDeleting = deleting,
            isExporting = exporting,
            snackbarMessage = message,
            isPullRefreshing = bundle.isPullRefreshing,
            isAiExpandingSearch = bundle.isAiExpandingSearch,
            brokenMediaIds = bundle.brokenMediaIds,
            undoTrashIds = bundle.undoTrashIds,
            undoCategoryRemoval = bundle.undoCategoryRemoval
        )
    }

    private data class ActionFlags(
        val selectedIds: List<Long>,
        val isDeleting: Boolean,
        val isExporting: Boolean,
        val snackbarMessage: String?,
        val isPullRefreshing: Boolean,
        val isAiExpandingSearch: Boolean,
        val brokenMediaIds: Set<Long>,
        val undoTrashIds: List<Long>,
        val undoCategoryRemoval: UndoCategoryRemoval?
    )

    private data class PeopleBundle(
        val visibleClusters: List<PersonClusterWithCover>,
        val allClusters: List<PersonClusterWithCover>,
        val progress: PeopleClusterProgress,
        val unscannedCount: Int
    )

    private val filterSelectionFlow = combine(
        selectedCategory,
        showFavoritesOnly
    ) { category, favoritesOnly ->
        category to favoritesOnly
    }

    private val aiAndTrashCountsBundleFlow = combine(
        repository.aiIndexableTotalCount,
        repository.aiIndexedCount,
        repository.unindexedAiCount,
        repository.trashedCount.onStart { emit(0) },
        repository.smartCleanupResult.onStart { emit(SmartCleanupResult()) }
    ) { indexableTotal, indexedCount, unindexedCount, trashedCount, smartCleanup ->
        AiAndTrashCounts(
            indexableTotal = indexableTotal,
            indexedCount = indexedCount,
            unindexedCount = unindexedCount,
            trashedCount = trashedCount,
            smartCleanupCount = smartCleanup.totalCount
        )
    }

    private data class AiAndTrashCounts(
        val indexableTotal: Int,
        val indexedCount: Int,
        val unindexedCount: Int,
        val trashedCount: Int,
        val smartCleanupCount: Int
    )

    private val peopleBundleFlow = combine(
        repository.visiblePersonClustersWithCover.onStart { emit(emptyList()) },
        repository.allPersonClustersWithCover.onStart { emit(emptyList()) },
        repository.peopleClusterProgress.onStart { emit(PeopleClusterProgress()) },
        repository.unscannedPeopleCount.onStart { emit(0) }
    ) { visible, all, progress, unscanned ->
        PeopleBundle(visible, all, progress, unscanned)
    }

    private val videoMomentsBundleFlow = combine(
        repository.activeVideoMoments.onStart { emit(emptyList()) },
        aiExpandedSearch
    ) { moments, expanded ->
        moments.groupBy { it.mediaId } to expanded
    }

    val uiState: StateFlow<VaultUiState> = combine(
        searchQuery,
        filterSelectionFlow,
        collectionsBundleFlow,
        mergedSearchResultsFlow,
        repository.activeScreenshots,
        repository.indexingProgress.onStart { emit(IndexingProgress()) },
        repository.cloudAiIndexStatus.onStart { emit(CloudAiIndexStatus()) },
        repository.settings,
        permissionRefreshTrigger,
        actionFlagsFlow,
        aiAndTrashCountsBundleFlow,
        peopleBundleFlow,
        videoMomentsBundleFlow
    ) { values ->
        val query = values[0] as String
        @Suppress("UNCHECKED_CAST")
        val filterSelection = values[1] as Pair<String?, Boolean>
        val rawSelectedCategory = filterSelection.first
        val favoritesOnly = filterSelection.second
        @Suppress("UNCHECKED_CAST")
        val colBundle = values[2] as Triple<Long?, List<CustomCollectionEntity>, List<CollectionMediaCrossRef>>
        @Suppress("UNCHECKED_CAST")
        val searched = values[3] as List<ScreenshotEntity>
        @Suppress("UNCHECKED_CAST")
        val allActive = values[4] as List<ScreenshotEntity>
        val progress = values[5] as IndexingProgress
        val cloudAiStatus = values[6] as CloudAiIndexStatus
        val settings = values[7] as VaultSettingsState
        val flags = values[9] as ActionFlags
        val aiAndTrashCounts = values[10] as AiAndTrashCounts
        val peopleBundle = values[11] as PeopleBundle
        @Suppress("UNCHECKED_CAST")
        val videoMomentsBundle = values[12] as Pair<Map<Long, List<VideoMomentEntity>>, ExpandedSearchState?>

        val (rawSelectedColId, collections, crossRefs) = colBundle
        val activeCollectionId = rawSelectedColId?.takeIf { id -> collections.any { it.id == id } }

        val brokenIds = flags.brokenMediaIds
        val folderFilteredAllActive = allActive
            .filter { item -> settings.isShownInGallery(item) }
            .let { list ->
                if (brokenIds.isEmpty()) list else list.filterNot { it.id in brokenIds }
            }

        val folderFilteredSearched = searched
            .filter { item -> settings.isShownInGallery(item) }
            .let { list ->
                if (brokenIds.isEmpty()) list else list.filterNot { it.id in brokenIds }
            }

        val activeIdSet = folderFilteredAllActive.mapTo(HashSet()) { it.id }

        val countsByCollection = HashMap<Long, Int>()
        val memberIdsForSelectedCollection = HashSet<Long>()
        crossRefs.forEach { ref ->
            if (ref.screenshotId in activeIdSet) {
                countsByCollection[ref.collectionId] = (countsByCollection[ref.collectionId] ?: 0) + 1
                if (ref.collectionId == activeCollectionId) {
                    memberIdsForSelectedCollection.add(ref.screenshotId)
                }
            }
        }

        // Dynamic categories populated strictly from items actually present in the user's gallery
        val categoryCounts = LinkedHashMap<String, Int>()
        folderFilteredAllActive.forEach { item ->
            val label = item.dynamicCategoryLabel ?: return@forEach
            categoryCounts[label] = (categoryCounts[label] ?: 0) + 1
        }
        val dynamicCategories = categoryCounts.entries
            .filter { it.value >= 1 }
            .sortedWith(
                compareByDescending<Map.Entry<String, Int>> { it.value }
                    .thenBy { it.key.lowercase() }
            )
            .map { DynamicCategoryChip(label = it.key, count = it.value) }

        val activeCategory = rawSelectedCategory?.takeIf { sel ->
            dynamicCategories.any { it.label.equals(sel, ignoreCase = true) }
        }

        // "On This Day" memories from previous years matching today's exact month & day
        val onThisDay = computeOnThisDayMemories(folderFilteredAllActive)

        val favoriteCount = folderFilteredAllActive.count { it.isFavorite }

        val categoryFiltered = if (activeCategory != null) {
            folderFilteredSearched.filter { item ->
                item.dynamicCategoryLabel.equals(activeCategory, ignoreCase = true)
            }
        } else {
            folderFilteredSearched
        }

        val collectionFiltered = if (activeCollectionId != null) {
            categoryFiltered.filter { it.id in memberIdsForSelectedCollection }
        } else {
            categoryFiltered
        }

        val filtered = if (favoritesOnly) {
            collectionFiltered.filter { it.isFavorite }
        } else {
            collectionFiltered
        }

        val validSelection = flags.selectedIds.filter { it in activeIdSet }

        val parsedPeopleQuery = if (
            !settings.peopleGroupingEnabled || query.isBlank() || peopleBundle.visibleClusters.isEmpty()
        ) {
            null
        } else {
            PeopleSearchQueryParser.parse(
                rawQuery = query,
                namedClusters = peopleBundle.visibleClusters.map { it.cluster }
            )
        }

        val matchedSearchPeople = if (parsedPeopleQuery == null || parsedPeopleQuery.matchedClusterIds.isEmpty()) {
            emptyList()
        } else {
            val visibleById = peopleBundle.visibleClusters.associateBy { it.cluster.id }
            parsedPeopleQuery.matchedClusterIds.mapNotNull { visibleById[it] }
        }

        val effectiveMomentQuery = if (parsedPeopleQuery != null && parsedPeopleQuery.hasMatchedPeople) {
            parsedPeopleQuery.remainingQuery.trim()
        } else {
            query.trim()
        }
        val normalizedFullQuery = query.trim().lowercase(Locale.US)
        val expandedTermsForQuery = videoMomentsBundle.second
            ?.takeIf { it.normalizedQuery == normalizedFullQuery }
            ?.expandedTerms
            .orEmpty()
        val matchedVideoTimestamps = if (effectiveMomentQuery.isEmpty() || videoMomentsBundle.first.isEmpty()) {
            emptyMap()
        } else {
            val map = HashMap<Long, Long>()
            for (item in filtered) {
                if (!item.isVideo) continue
                val moments = videoMomentsBundle.first[item.id] ?: continue
                val matchedTs = SemanticSearchRanker.findBestMatchingMomentTimestamp(
                    moments = moments,
                    query = effectiveMomentQuery,
                    expandedTerms = expandedTermsForQuery
                )
                if (matchedTs != null) {
                    map[item.id] = matchedTs
                }
            }
            map
        }

        VaultUiState(
            searchQuery = query,
            selectedCategory = activeCategory,
            availableCategories = dynamicCategories,
            onThisDayMemories = onThisDay,
            selectedCollectionId = activeCollectionId,
            customCollections = collections,
            collectionItemCounts = countsByCollection,
            screenshots = filtered,
            selectedIds = validSelection,
            totalVaultCount = folderFilteredAllActive.size,
            favoriteCount = favoriteCount,
            showFavoritesOnly = favoritesOnly,
            trashedCount = aiAndTrashCounts.trashedCount,
            smartCleanupCount = aiAndTrashCounts.smartCleanupCount,
            aiIndexableTotalCount = aiAndTrashCounts.indexableTotal,
            aiIndexedCount = aiAndTrashCounts.indexedCount,
            unindexedAiCount = aiAndTrashCounts.unindexedCount,
            indexingProgress = progress,
            cloudAiIndexStatus = cloudAiStatus,
            settings = settings,
            hasMediaPermission = repository.hasPermissionForEnabledSources(settings),
            isPullRefreshing = flags.isPullRefreshing,
            isAiExpandingSearch = flags.isAiExpandingSearch,
            isDeletingSelection = flags.isDeleting,
            isExporting = flags.isExporting,
            personClusters = peopleBundle.visibleClusters.filter { it.isSubstantialGroup },
            allPersonClusters = peopleBundle.allClusters.filter { it.isSubstantialGroup },
            matchedSearchPeople = matchedSearchPeople,
            matchedVideoTimestamps = matchedVideoTimestamps,
            peopleClusterProgress = peopleBundle.progress,
            unscannedPeopleCount = peopleBundle.unscannedCount,
            undoTrashIds = flags.undoTrashIds,
            undoCategoryRemoval = flags.undoCategoryRemoval,
            snackbarMessage = flags.snackbarMessage,
            hasLoadedInitialMedia = true
        )
    }.onEach {
        if (!_hasLoadedInitialMedia.value) {
            _hasLoadedInitialMedia.value = true
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = VaultUiState(
            hasMediaPermission = repository.hasMediaPermission(),
            hasLoadedInitialMedia = false
        )
    )

    private fun computeOnThisDayMemories(items: List<ScreenshotEntity>): List<OnThisDayMemory> {
        if (items.isEmpty()) return emptyList()
        val today = Calendar.getInstance()
        val currentYear = today.get(Calendar.YEAR)
        val currentMonth = today.get(Calendar.MONTH)
        val currentDay = today.get(Calendar.DAY_OF_MONTH)
        val itemCal = Calendar.getInstance()

        return items.mapNotNull { item ->
            if (item.capturedAtMillis <= 0L) return@mapNotNull null
            itemCal.timeInMillis = item.capturedAtMillis
            val itemYear = itemCal.get(Calendar.YEAR)
            if (itemYear < currentYear &&
                itemCal.get(Calendar.MONTH) == currentMonth &&
                itemCal.get(Calendar.DAY_OF_MONTH) == currentDay
            ) {
                OnThisDayMemory(
                    item = item,
                    yearsAgo = currentYear - itemYear,
                    year = itemYear
                )
            } else {
                null
            }
        }
            .sortedWith(
                compareBy<OnThisDayMemory> { it.yearsAgo }
                    .thenByDescending { it.item.capturedAtMillis }
            )
            .take(15)
    }

    fun onSearchQueryChange(newQuery: String) {
        searchQuery.value = newQuery
        aiSearchExpansionJob?.cancel()
        lowResultExpansionDebounceJob?.cancel()
        isAiExpandingSearch.value = false

        val trimmed = newQuery.trim()
        val normalized = trimmed.lowercase(Locale.US)
        if (aiExpandedSearch.value?.normalizedQuery != normalized) {
            aiExpandedSearch.value = null
        }

        // Keep local FTS & People/Pets matching instant and offline while typing; only check
        // for low-result (< 3) Cloud AI expansion when non-name keywords remain.
        val parsedForExpand = if (uiState.value.settings.peopleGroupingEnabled) {
            PeopleSearchQueryParser.parse(
                rawQuery = trimmed,
                namedClusters = uiState.value.personClusters.map { it.cluster }
            )
        } else {
            com.vaultshot.app.domain.search.ParsedPeopleSearchQuery(remainingQuery = trimmed)
        }
        val effectiveKeywordQuery = if (parsedForExpand.hasMatchedPeople) {
            parsedForExpand.remainingQuery.trim()
        } else {
            trimmed
        }

        if (effectiveKeywordQuery.length >= MIN_AUTO_EXPAND_QUERY_LENGTH) {
            lowResultExpansionDebounceJob = viewModelScope.launch {
                delay(LOW_RESULT_EXPAND_DEBOUNCE_MS)
                if (searchQuery.value.trim() != trimmed) return@launch
                val currentSettings = repository.settings.first()
                if (!currentSettings.isCloudAiConfigured || !repository.isDeviceOnline()) {
                    return@launch
                }
                val directMatches = repository.searchActive(trimmed)
                if (directMatches.size < LOW_RESULT_EXPANSION_THRESHOLD &&
                    searchQuery.value.trim() == trimmed &&
                    aiExpandedSearch.value?.normalizedQuery != normalized
                ) {
                    launchAiQueryExpansion(trimmed, precomputedDirectMatches = directMatches)
                }
            }
        }
    }

    fun removeMatchedSearchPerson(clusterId: Long) {
        val updated = PeopleSearchQueryParser.removeClusterFromQuery(
            rawQuery = searchQuery.value,
            clusterIdToRemove = clusterId,
            namedClusters = uiState.value.personClusters.map { it.cluster }
        )
        onSearchQueryChange(updated)
    }

    fun appendPersonNameToSearch(name: String) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        val current = searchQuery.value.trim()
        val updated = if (current.isEmpty()) cleanName else "$current $cleanName"
        onSearchQueryChange(updated)
    }

    fun onSearchSubmitted(submittedQuery: String = searchQuery.value) {
        lowResultExpansionDebounceJob?.cancel()
        val trimmed = submittedQuery.trim()
        if (trimmed.isEmpty()) {
            aiSearchExpansionJob?.cancel()
            isAiExpandingSearch.value = false
            aiExpandedSearch.value = null
            return
        }
        if (searchQuery.value != submittedQuery) {
            searchQuery.value = submittedQuery
        }
        launchAiQueryExpansion(trimmed, precomputedDirectMatches = null)
    }

    private fun launchAiQueryExpansion(
        trimmedQuery: String,
        precomputedDirectMatches: List<ScreenshotEntity>?
    ) {
        val parsed = if (uiState.value.settings.peopleGroupingEnabled) {
            PeopleSearchQueryParser.parse(
                rawQuery = trimmedQuery,
                namedClusters = uiState.value.personClusters.map { it.cluster }
            )
        } else {
            com.vaultshot.app.domain.search.ParsedPeopleSearchQuery(remainingQuery = trimmedQuery)
        }
        if (parsed.hasMatchedPeople && parsed.remainingQuery.isBlank()) {
            // Pure People/Pets searches are answered strictly offline via Room intersection.
            aiSearchExpansionJob?.cancel()
            isAiExpandingSearch.value = false
            return
        }

        val normalized = trimmedQuery.lowercase(Locale.US)
        aiSearchExpansionJob?.cancel()
        aiSearchExpansionJob = viewModelScope.launch {
            val currentSettings = repository.settings.first()
            if (!currentSettings.isCloudAiConfigured || !repository.isDeviceOnline()) {
                isAiExpandingSearch.value = false
                return@launch
            }
            isAiExpandingSearch.value = true
            try {
                val directMatches = precomputedDirectMatches ?: repository.searchActive(trimmedQuery)
                val expansion = repository.expandSearchQueryAndFindMatches(
                    query = trimmedQuery,
                    directMatches = directMatches
                )
                if (searchQuery.value.trim().equals(trimmedQuery, ignoreCase = true)) {
                    aiExpandedSearch.value = ExpandedSearchState(
                        normalizedQuery = normalized,
                        matches = expansion.expandedMatches,
                        expandedTerms = expansion.expandedTerms
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Clean offline / provider failure fallback: preserve local FTS results silently.
            } finally {
                if (searchQuery.value.trim().equals(trimmedQuery, ignoreCase = true)) {
                    isAiExpandingSearch.value = false
                }
            }
        }
    }

    fun selectAll() {
        selectedCategory.value = null
        selectedCollectionId.value = null
        showFavoritesOnly.value = false
    }

    fun selectFavorites() {
        selectedCategory.value = null
        selectedCollectionId.value = null
        showFavoritesOnly.update { !it }
    }

    fun onCategorySelected(categoryLabel: String?) {
        selectedCollectionId.value = null
        showFavoritesOnly.value = false
        selectedCategory.value = if (
            categoryLabel != null &&
            selectedCategory.value.equals(categoryLabel, ignoreCase = true)
        ) {
            null
        } else {
            categoryLabel
        }
    }

    fun onCollectionSelected(collectionId: Long?) {
        selectedCategory.value = null
        showFavoritesOnly.value = false
        selectedCollectionId.value = if (selectedCollectionId.value == collectionId) {
            null
        } else {
            collectionId
        }
    }

    fun createCollection(
        name: String,
        iconKey: String,
        colorHex: Long,
        autoSortKeywords: String,
        applyToExisting: Boolean,
        assignCurrentSelection: Boolean = false
    ) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val idsToAssign = if (assignCurrentSelection) uiState.value.selectedIds else emptyList()
        viewModelScope.launch {
            val (colId, matchedCount) = repository.createCollection(
                name = trimmed,
                iconKey = iconKey,
                colorHex = colorHex,
                autoSortKeywords = autoSortKeywords,
                applyToExisting = applyToExisting
            )
            if (idsToAssign.isNotEmpty() && colId > 0L) {
                repository.addMediaItemsToCollection(colId, idsToAssign)
                clearSelection()
                snackbarMessage.value = "Created \"$trimmed\" with ${idsToAssign.size} selected item${if (idsToAssign.size == 1) "" else "s"}"
            } else if (matchedCount > 0) {
                snackbarMessage.value = "Created \"$trimmed\" • Auto-sorted $matchedCount matching item${if (matchedCount == 1) "" else "s"}"
            } else {
                snackbarMessage.value = "Created collection \"$trimmed\""
            }
        }
    }

    fun updateCollection(
        collection: CustomCollectionEntity,
        applyToExisting: Boolean
    ) {
        if (collection.name.isBlank()) return
        viewModelScope.launch {
            val matchedCount = repository.updateCollection(collection, applyToExisting)
            snackbarMessage.value = if (matchedCount > 0) {
                "Updated \"${collection.name.trim()}\" • Auto-sorted $matchedCount item${if (matchedCount == 1) "" else "s"}"
            } else {
                "Updated collection \"${collection.name.trim()}\""
            }
        }
    }

    fun deleteCollection(collectionId: Long) {
        val name = uiState.value.customCollections.firstOrNull { it.id == collectionId }?.name
        viewModelScope.launch {
            if (selectedCollectionId.value == collectionId) {
                selectedCollectionId.value = null
            }
            repository.deleteCollection(collectionId)
            snackbarMessage.value = if (name != null) {
                "Deleted collection \"$name\""
            } else {
                "Collection deleted"
            }
        }
    }

    fun renameCustomCategory(oldLabel: String, newLabel: String) {
        val cleanOld = oldLabel.trim()
        val cleanNew = newLabel.trim()
        if (cleanOld.isEmpty() || cleanNew.isEmpty() || cleanOld.equals(cleanNew, ignoreCase = true)) return
        viewModelScope.launch {
            repository.renameCustomCategory(cleanOld, cleanNew)
            if (selectedCategory.value.equals(cleanOld, ignoreCase = true)) {
                selectedCategory.value = cleanNew
            }
            snackbarMessage.value = "Renamed \"$cleanOld\" to \"$cleanNew\""
        }
    }

    fun deleteCustomCategory(label: String) {
        val clean = label.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            repository.deleteCustomCategory(clean)
            if (selectedCategory.value.equals(clean, ignoreCase = true)) {
                selectedCategory.value = null
            }
            snackbarMessage.value = "Deleted category \"$clean\""
        }
    }

    fun renamePersonCluster(clusterId: Long, newName: String?) {
        viewModelScope.launch {
            val cleaned = newName?.trim()?.takeIf { it.isNotEmpty() }
            repository.renamePersonCluster(clusterId, cleaned)
            snackbarMessage.value = if (cleaned != null) "Named \"$cleaned\"" else "Name cleared"
        }
    }

    fun mergePersonClusters(targetClusterId: Long, sourceClusterId: Long, sourceLabel: String) {
        if (targetClusterId == sourceClusterId) return
        viewModelScope.launch {
            val merged = repository.mergePersonClusters(targetClusterId, sourceClusterId)
            snackbarMessage.value = if (merged) {
                "Merged \"$sourceLabel\""
            } else {
                "Could not merge groups"
            }
        }
    }

    fun setPersonClusterHidden(clusterId: Long, hidden: Boolean) {
        viewModelScope.launch {
            repository.setPersonClusterHidden(clusterId, hidden)
            snackbarMessage.value = if (hidden) "Group hidden" else "Group restored"
        }
    }

    fun deletePersonCluster(clusterId: Long) {
        viewModelScope.launch {
            val deleted = repository.deletePersonCluster(clusterId)
            snackbarMessage.value = if (deleted) "Group deleted" else "Could not delete group"
        }
    }

    fun addSelectedItemsToCollection(collectionId: Long) {
        val ids = uiState.value.selectedIds
        if (ids.isEmpty()) return
        val colName = uiState.value.customCollections.firstOrNull { it.id == collectionId }?.name ?: "collection"
        viewModelScope.launch {
            repository.addMediaItemsToCollection(collectionId, ids)
            clearSelection()
            snackbarMessage.value = "Added ${ids.size} item${if (ids.size == 1) "" else "s"} to \"$colName\""
        }
    }

    fun removeSelectedFromActiveCategory() {
        val state = uiState.value
        val selected = state.selectedItems
        val ids = state.selectedIds.distinct()
        if (ids.isEmpty()) return

        val activeCollection = state.selectedCollection
        if (activeCollection != null) {
            viewModelScope.launch {
                repository.removeMediaItemsFromCollection(activeCollection.id, ids)
                clearSelection()
                undoCategoryRemoval.value = UndoCategoryRemoval(
                    categoryName = activeCollection.name,
                    removedIds = ids,
                    collectionId = activeCollection.id
                )
            }
            return
        }

        val activeDynamicCategory = state.selectedCategory
        if (activeDynamicCategory != null) {
            val previousCategories = selected.associate { it.id to it.category }
            viewModelScope.launch {
                repository.updateCategoryLabelBatch(ids, "OTHER")
                clearSelection()
                undoCategoryRemoval.value = UndoCategoryRemoval(
                    categoryName = activeDynamicCategory,
                    removedIds = ids,
                    collectionId = null,
                    previousCategoriesByItemId = previousCategories
                )
            }
        }
    }

    fun undoLastCategoryRemoval() {
        val undo = undoCategoryRemoval.value ?: return
        undoCategoryRemoval.value = null
        viewModelScope.launch {
            if (undo.collectionId != null) {
                repository.addMediaItemsToCollection(undo.collectionId, undo.removedIds)
            } else if (undo.previousCategoriesByItemId.isNotEmpty()) {
                repository.restoreCategoryLabelsByItem(undo.previousCategoriesByItemId)
            }
            snackbarMessage.value =
                "Restored ${undo.removedIds.size} item${if (undo.removedIds.size == 1) "" else "s"} to \"${undo.categoryName}\""
        }
    }

    fun clearUndoCategoryRemoval() {
        undoCategoryRemoval.value = null
    }

    fun setExporting(exporting: Boolean) {
        isExporting.value = exporting
    }

    fun updateGridLayout(layout: VaultGridLayout) {
        viewModelScope.launch {
            repository.updateVaultGridLayout(layout)
        }
    }

    fun updateGroupByDate(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateGroupByDate(enabled)
        }
    }

    fun toggleSelection(id: Long) {
        selectedIds.update { current ->
            if (id in current) {
                current.filterNot { it == id }
            } else {
                current + id
            }
        }
    }

    fun clearSelection() {
        selectedIds.value = emptyList()
    }

    fun toggleFavoriteSelected() {
        val items = uiState.value.selectedItems
        if (items.isEmpty()) return
        val nextFavorite = !items.all { it.isFavorite }
        val ids = items.map { it.id }
        viewModelScope.launch {
            repository.setFavoriteBatch(ids, nextFavorite)
            clearSelection()
            snackbarMessage.value = if (nextFavorite) {
                "Added ${ids.size} item${if (ids.size == 1) "" else "s"} to Favorites"
            } else {
                "Removed ${ids.size} item${if (ids.size == 1) "" else "s"} from Favorites"
            }
        }
    }

    fun archiveSelected() {
        val ids = uiState.value.selectedIds
        if (ids.isEmpty()) return
        viewModelScope.launch {
            repository.setArchivedBatch(ids, true)
            clearSelection()
            snackbarMessage.value = "Archived ${ids.size} item${if (ids.size == 1) "" else "s"}"
        }
    }

    fun assignCategoryToSelected(categoryLabel: String) {
        val ids = uiState.value.selectedIds
        val cleanLabel = categoryLabel.trim()
        if (ids.isEmpty() || cleanLabel.isEmpty()) return
        viewModelScope.launch {
            repository.updateCategoryLabelBatch(ids, cleanLabel)
            clearSelection()
            snackbarMessage.value = "Assigned ${ids.size} item${if (ids.size == 1) "" else "s"} to \"$cleanLabel\""
        }
    }

    fun moveSelectedToLockbox(onNeedsPublicDeletePrompt: (IntentSender) -> Unit) {
        val ids = uiState.value.selectedIds
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val result = repository.moveBatchToLockbox(ids)
            result.onSuccess { moveRes ->
                clearSelection()
                snackbarMessage.value = "Moved ${ids.size} item${if (ids.size == 1) "" else "s"} to Lockbox"
                if (moveRes.publicDeleteIntentSender != null) {
                    onNeedsPublicDeletePrompt(moveRes.publicDeleteIntentSender)
                }
            }.onFailure { err ->
                snackbarMessage.value = "Could not move items to Lockbox: ${err.message ?: "error"}"
            }
        }
    }

    fun loadDeviceFolders() {
        viewModelScope.launch {
            _isLoadingFolders.value = true
            permissionRefreshTrigger.value++
            try {
                if (repository.hasMediaPermission() || repository.hasVideoPermission()) {
                    _deviceFolders.value = repository.queryDeviceFolders()
                } else {
                    _deviceFolders.value = emptyList()
                }
            } finally {
                _isLoadingFolders.value = false
            }
        }
    }

    fun setAnalyzeVideos(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateIndexVideos(enabled)
            if (enabled) {
                repository.enqueueBackgroundScan(replaceExisting = true)
            }
        }
    }

    fun toggleFolderShowInGallery(folder: DeviceMediaFolder, enabled: Boolean) {
        viewModelScope.launch {
            val currentFolders = _deviceFolders.value.ifEmpty {
                if (repository.hasMediaPermission() || repository.hasVideoPermission()) {
                    repository.queryDeviceFolders().also { _deviceFolders.value = it }
                } else {
                    emptyList()
                }
            }
            val currentSettings = repository.settings.first()
            val updated = currentSettings.computeUpdatedFolderSelection(
                folders = currentFolders,
                targetBucketId = folder.bucketId,
                showInGallery = enabled
            )
            repository.updateFoldersAndAiAnalysis(
                useCustomGalleryFilter = true,
                galleryBucketIds = updated.galleryBucketIds,
                galleryFolderNames = updated.galleryFolderNames,
                useCustomAiFilter = true,
                aiAnalyzedBucketIds = updated.aiAnalyzedBucketIds,
                triggerScan = true
            )
        }
    }

    fun toggleFolderAiAnalyze(folder: DeviceMediaFolder, enabled: Boolean) {
        viewModelScope.launch {
            val currentFolders = _deviceFolders.value.ifEmpty {
                if (repository.hasMediaPermission() || repository.hasVideoPermission()) {
                    repository.queryDeviceFolders().also { _deviceFolders.value = it }
                } else {
                    emptyList()
                }
            }
            val currentSettings = repository.settings.first()
            val updated = currentSettings.computeUpdatedFolderSelection(
                folders = currentFolders,
                targetBucketId = folder.bucketId,
                aiAnalyze = enabled
            )
            repository.updateFoldersAndAiAnalysis(
                useCustomGalleryFilter = true,
                galleryBucketIds = updated.galleryBucketIds,
                galleryFolderNames = updated.galleryFolderNames,
                useCustomAiFilter = true,
                aiAnalyzedBucketIds = updated.aiAnalyzedBucketIds,
                triggerScan = true
            )
        }
    }

    fun requestDeleteSelected(onLaunchIntentSender: (IntentSender) -> Unit) {
        val items = uiState.value.selectedItems
        if (items.isEmpty() || isDeletingSelection.value) return

        viewModelScope.launch {
            isDeletingSelection.value = true
            try {
                val prep = repository.prepareBatchTrash(items)
                val immediateIds = (prep.legacyDeletedIds + prep.alreadyMissingIds).distinct()
                if (immediateIds.isNotEmpty()) {
                    repository.finalizeBatchTrash(immediateIds)
                    selectedIds.update { list -> list.filterNot { it in immediateIds } }
                }

                if (prep.intentSender != null && prep.pendingConfirmationIds.isNotEmpty()) {
                    pendingDeleteIds = prep.pendingConfirmationIds
                    onLaunchIntentSender(prep.intentSender)
                } else {
                    isDeletingSelection.value = false
                    clearSelection()
                    if (immediateIds.isNotEmpty()) {
                        undoTrashIds.value = immediateIds
                    }
                }
            } catch (e: Exception) {
                isDeletingSelection.value = false
                snackbarMessage.value = "Could not move items to Trash: ${e.message ?: "error"}"
            }
        }
    }

    fun onBatchDeleteResult(confirmed: Boolean) {
        val ids = pendingDeleteIds
        pendingDeleteIds = emptyList()

        viewModelScope.launch {
            try {
                if (confirmed && ids.isNotEmpty()) {
                    repository.finalizeBatchTrash(ids)
                    clearSelection()
                    undoTrashIds.value = ids
                } else if (!confirmed) {
                    snackbarMessage.value = "Move to Trash cancelled"
                }
            } finally {
                isDeletingSelection.value = false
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
                snackbarMessage.value = "Restored ${ids.size} item${if (ids.size == 1) "" else "s"} from Trash"
            } catch (e: Exception) {
                snackbarMessage.value = "Could not undo trash: ${e.message ?: "error"}"
            }
        }
    }

    fun clearUndoTrash() {
        undoTrashIds.value = emptyList()
    }

    fun showMessage(message: String) {
        snackbarMessage.value = message
    }

    fun refreshMediaPermission() {
        permissionRefreshTrigger.value++
        repository.triggerInstantMediaSync()
    }

    /**
     * Pull-to-refresh handler for the main Vault gallery: runs a full MediaStore sync +
     * ghost-image pruning pass, updates the gallery immediately, and dismisses the indicator.
     */
    fun pullToRefreshVault() {
        if (isPullRefreshing.value) return
        viewModelScope.launch {
            isPullRefreshing.value = true
            try {
                permissionRefreshTrigger.value++
                val result = repository.syncAndPruneMediaStoreNow()
                val msg = when {
                    result.addedCount > 0 && result.prunedCount > 0 ->
                        "Added ${result.addedCount} new • Removed ${result.prunedCount} deleted"
                    result.addedCount > 0 ->
                        "Added ${result.addedCount} new item${if (result.addedCount == 1) "" else "s"}"
                    result.prunedCount > 0 ->
                        "Removed ${result.prunedCount} deleted item${if (result.prunedCount == 1) "" else "s"}"
                    else -> null
                }
                if (msg != null) {
                    snackbarMessage.value = msg
                }
            } finally {
                isPullRefreshing.value = false
            }
        }
    }

    /**
     * Called when Coil fails to load a gallery thumbnail. If the underlying cause is a missing
     * file (FileNotFoundException / NoSuchFile), immediately hides the blank tile and triggers
     * lightweight IO verification + Room/FTS pruning so ghost squares never linger.
     */
    fun onMediaThumbnailError(itemId: Long, throwable: Throwable) {
        if (!isMissingFileError(throwable)) return
        if (itemId in brokenMediaIds.value) return
        brokenMediaIds.update { it + itemId }
        viewModelScope.launch {
            val pruned = repository.pruneItemIfMissing(itemId)
            if (!pruned) {
                // File still exists (e.g., transient decode/cache error) — restore visibility
                brokenMediaIds.update { it - itemId }
            }
        }
    }

    private fun isMissingFileError(throwable: Throwable): Boolean {
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < 6) {
            if (current is FileNotFoundException) return true
            val name = current::class.java.simpleName
            if (name.contains("FileNotFound", ignoreCase = true) ||
                name.contains("NoSuchFile", ignoreCase = true)
            ) {
                return true
            }
            val msg = current.message.orEmpty()
            if (msg.contains("FileNotFoundException", ignoreCase = true) ||
                msg.contains("No such file", ignoreCase = true) ||
                msg.contains("ENOENT", ignoreCase = true) ||
                msg.contains("does not exist", ignoreCase = true)
            ) {
                return true
            }
            current = current.cause
            depth++
        }
        return false
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    fun completeSetupAndStartIndexing() {
        viewModelScope.launch {
            repository.completeInitialSetup()
            scanDeviceScreenshots()
        }
    }

    fun cancelIndexing() {
        repository.cancelIndexing()
        snackbarMessage.value = "Indexing stopped"
    }

    suspend fun testAndSaveCloudAi(config: CloudAiConfig): Result<String> {
        val result = repository.testCloudAiConnection(config)
        if (result.isSuccess) {
            repository.saveCloudAiConfiguration(
                mode = config.mode,
                otherPreset = config.otherPreset,
                apiKey = config.apiKey,
                verified = true,
                indexingModel = config.effectiveIndexingModel,
                askModel = config.effectiveAskModel,
                customBaseUrl = config.customBaseUrl,
                indexingBatchSize = config.indexingBatchSizeOverride
            )
            snackbarMessage.value = "Connected to ${config.providerDisplayLabel}!"
        }
        return result
    }

    suspend fun saveOfflineOnlyAi() {
        val current = uiState.value.settings
        repository.saveCloudAiConfiguration(
            mode = AiProviderMode.OFFLINE_ONLY,
            otherPreset = current.otherAiProviderPreset,
            apiKey = current.aiApiKey,
            verified = false,
            indexingModel = current.aiIndexingModel,
            askModel = current.aiAskModel,
            customBaseUrl = current.aiCustomBaseUrl,
            indexingBatchSize = current.aiIndexingBatchSize
        )
    }

    fun startCloudAiIndexing() {
        viewModelScope.launch {
            val latestSettings = repository.settings.first()
            if (!latestSettings.isCloudAiConfigured) {
                snackbarMessage.value = "Connect an AI API key first"
                return@launch
            }
            repository.updateSmartAiIndexingEnabled(true)
            repository.startCloudAiIndexing()
            snackbarMessage.value = "Smart AI Indexing started in background…"
        }
    }

    fun cancelCloudAiIndexing() {
        repository.cancelCloudAiIndexing()
        snackbarMessage.value = "Smart AI Indexing paused"
    }

    fun dismissVaultAiBanner() {
        viewModelScope.launch {
            repository.updateDismissedVaultAiBanner(true)
        }
    }

    fun scanDeviceScreenshots() {
        viewModelScope.launch {
            permissionRefreshTrigger.value++
            val currentSettings = uiState.value.settings
            val anySourceEnabled = if (currentSettings.useMonitoredFolders) {
                currentSettings.monitoredBucketIds.isNotEmpty()
            } else {
                currentSettings.indexScreenshots ||
                    currentSettings.indexAllPhotos ||
                    currentSettings.indexVideos
            }
            if (!anySourceEnabled) {
                snackbarMessage.value = if (currentSettings.useMonitoredFolders) {
                    "Select at least one folder in Monitored Folders to scan"
                } else {
                    "Enable a Media Source in Settings to scan"
                }
                return@launch
            }
            if (!repository.hasPermissionForEnabledSources(currentSettings)) {
                snackbarMessage.value = "Media permission needed to scan your enabled sources"
                return@launch
            }
            if (!currentSettings.hasCompletedInitialSetup) {
                repository.completeInitialSetup()
            }
            repository.enqueueBackgroundScan()
        }
    }

    fun triggerPeopleClustering() {
        viewModelScope.launch {
            repository.triggerManualPeopleScan()
        }
    }

    fun triggerPeopleClusteringIfIdle() {
        val state = uiState.value
        if (!state.settings.peopleGroupingEnabled) return
        if (state.peopleClusterProgress.isRunning) return
        if (state.peopleClusterProgress.errorMessage != null) return
        if (state.unscannedPeopleCount > 0) {
            viewModelScope.launch {
                repository.startForegroundPeopleScan(
                    replaceRunning = false,
                    forceRescanIfEmpty = false
                )
            }
        }
    }

    fun stopPeopleClustering() {
        repository.cancelPeopleClustering()
    }

    fun resetAndRescanPeople() {
        viewModelScope.launch {
            val started = repository.resetUnnamedPeopleAndRescan()
            if (started) {
                snackbarMessage.value = "Cleared unnamed groups — re-scanning photos…"
            }
        }
    }

    fun markSwipeLockTipSeen() {
        viewModelScope.launch {
            repository.markSwipeLockTipSeen()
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

    override fun onCleared() {
        super.onCleared()
        shareLinkJob?.cancel()
    }

    companion object {
        private const val LOW_RESULT_EXPANSION_THRESHOLD = 3
        private const val LOW_RESULT_EXPAND_DEBOUNCE_MS = 650L
        private const val MIN_AUTO_EXPAND_QUERY_LENGTH = 3
    }

    class Factory(
        private val repository: ScreenshotRepository,
        private val shareLinkManager: ShareLinkManager? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return VaultViewModel(repository, shareLinkManager) as T
        }
    }
}
