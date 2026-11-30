package com.example.ui.viewmodel

import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import com.example.data.local.ScreenshotEntity
import com.example.data.model.VaultFilter
import com.example.data.preferences.VaultGridLayout
import com.example.data.preferences.VaultSettingsState
import com.example.data.repository.IndexingProgress
import com.example.data.repository.ScreenshotRepository
import com.example.domain.ai.ModelStatus
import com.example.ui.util.DateFormatters
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class VaultUiState(
    val searchQuery: String = "",
    val selectedFilter: VaultFilter = VaultFilter.ALL,
    val screenshots: List<ScreenshotEntity> = emptyList(),
    val selectedIds: List<Long> = emptyList(),
    val totalVaultCount: Int = 0,
    val indexingProgress: IndexingProgress = IndexingProgress(),
    val modelStatus: ModelStatus = ModelStatus.NOT_INSTALLED,
    val settings: VaultSettingsState = VaultSettingsState(),
    val hasMediaPermission: Boolean = false,
    val isDeletingSelection: Boolean = false,
    val snackbarMessage: String? = null
) {
    val isMultiSelectMode: Boolean
        get() = selectedIds.isNotEmpty()

    val selectedItems: List<ScreenshotEntity>
        get() {
            if (selectedIds.isEmpty()) return emptyList()
            val byId = screenshots.associateBy { it.id }
            return selectedIds.mapNotNull { byId[it] }
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class VaultViewModel(
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val selectedIds = MutableStateFlow<List<Long>>(emptyList())
    private val selectedFilter = MutableStateFlow(VaultFilter.ALL)
    private val permissionRefreshTrigger = MutableStateFlow(0)
    private val isDeletingSelection = MutableStateFlow(false)
    private val snackbarMessage = MutableStateFlow<String?>(null)

    private var pendingDeleteIds: List<Long> = emptyList()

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
    }

    private val searchResultsFlow = combine(
        searchQuery,
        repository.activeScreenshots
    ) { query, allActive ->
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

    val uiState: StateFlow<VaultUiState> = combine(
        searchQuery,
        selectedFilter,
        searchResultsFlow,
        repository.activeScreenshots,
        repository.indexingProgress,
        repository.aiAnalyzer.modelStatus,
        repository.settings,
        permissionRefreshTrigger,
        selectedIds,
        isDeletingSelection,
        snackbarMessage
    ) { values ->
        val query = values[0] as String
        val filter = values[1] as VaultFilter
        @Suppress("UNCHECKED_CAST")
        val searched = values[2] as List<ScreenshotEntity>
        @Suppress("UNCHECKED_CAST")
        val allActive = values[3] as List<ScreenshotEntity>
        val progress = values[4] as IndexingProgress
        val modelStatus = values[5] as ModelStatus
        val settings = values[6] as VaultSettingsState
        @Suppress("UNCHECKED_CAST")
        val chosenIds = values[8] as List<Long>
        val deleting = values[9] as Boolean
        val message = values[10] as String?

        val folderFilteredAllActive = if (settings.useMonitoredFolders) {
            allActive.filter { item ->
                item.bucketId == null || item.bucketId in settings.monitoredBucketIds
            }
        } else {
            allActive
        }

        val folderFilteredSearched = if (settings.useMonitoredFolders) {
            searched.filter { item ->
                item.bucketId == null || item.bucketId in settings.monitoredBucketIds
            }
        } else {
            searched
        }

        val filtered = when (filter) {
            VaultFilter.ALL -> folderFilteredSearched
            VaultFilter.EXPIRING_SOON -> folderFilteredSearched
                .filter { DateFormatters.isExpiringSoon(it.expirationDateMillis) }
                .sortedBy { it.expirationDateMillis ?: Long.MAX_VALUE }
            else -> {
                val targetCategory = filter.toCategoryOrNull()
                folderFilteredSearched.filter { it.categoryEnum == targetCategory }
            }
        }

        val activeIdSet = folderFilteredAllActive.mapTo(HashSet()) { it.id }
        val validSelection = chosenIds.filter { it in activeIdSet }

        VaultUiState(
            searchQuery = query,
            selectedFilter = filter,
            screenshots = filtered,
            selectedIds = validSelection,
            totalVaultCount = folderFilteredAllActive.size,
            indexingProgress = progress,
            modelStatus = modelStatus,
            settings = settings,
            hasMediaPermission = repository.hasPermissionForEnabledSources(settings),
            isDeletingSelection = deleting,
            snackbarMessage = message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = VaultUiState(hasMediaPermission = repository.hasMediaPermission())
    )

    fun onSearchQueryChange(newQuery: String) {
        searchQuery.value = newQuery
    }

    fun onFilterSelected(filter: VaultFilter) {
        selectedFilter.value = filter
    }

    fun updateGridLayout(layout: VaultGridLayout) {
        viewModelScope.launch {
            repository.updateVaultGridLayout(layout)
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

    fun requestDeleteSelected(onLaunchIntentSender: (IntentSender) -> Unit) {
        val items = uiState.value.selectedItems
        if (items.isEmpty() || isDeletingSelection.value) return

        viewModelScope.launch {
            isDeletingSelection.value = true
            try {
                val prep = repository.prepareBatchMediaDelete(items)
                val immediateIds = (prep.legacyDeletedIds + prep.alreadyMissingIds).distinct()
                if (immediateIds.isNotEmpty()) {
                    repository.finalizeBatchDelete(immediateIds)
                    selectedIds.update { list -> list.filterNot { it in immediateIds } }
                }

                if (prep.intentSender != null && prep.pendingConfirmationIds.isNotEmpty()) {
                    pendingDeleteIds = prep.pendingConfirmationIds
                    onLaunchIntentSender(prep.intentSender)
                } else {
                    isDeletingSelection.value = false
                    clearSelection()
                    if (immediateIds.isNotEmpty()) {
                        snackbarMessage.value = "Deleted ${immediateIds.size} item${if (immediateIds.size == 1) "" else "s"}"
                    }
                }
            } catch (e: Exception) {
                isDeletingSelection.value = false
                snackbarMessage.value = "Could not delete items: ${e.message ?: "error"}"
            }
        }
    }

    fun onBatchDeleteResult(confirmed: Boolean) {
        val ids = pendingDeleteIds
        pendingDeleteIds = emptyList()

        viewModelScope.launch {
            try {
                if (confirmed && ids.isNotEmpty()) {
                    repository.finalizeBatchDelete(ids)
                    clearSelection()
                    snackbarMessage.value = "Deleted ${ids.size} item${if (ids.size == 1) "" else "s"}"
                } else if (!confirmed) {
                    snackbarMessage.value = "Deletion cancelled"
                }
            } finally {
                isDeletingSelection.value = false
            }
        }
    }

    fun showMessage(message: String) {
        snackbarMessage.value = message
    }

    fun refreshMediaPermission() {
        permissionRefreshTrigger.value++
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

    class Factory(private val repository: ScreenshotRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return VaultViewModel(repository) as T
        }
    }
}
