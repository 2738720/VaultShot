package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.ScreenshotEntity
import com.example.data.model.VaultFilter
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
    val selectedCompareIds: List<Long> = emptyList(),
    val totalVaultCount: Int = 0,
    val indexingProgress: IndexingProgress = IndexingProgress(),
    val modelStatus: ModelStatus = ModelStatus.NOT_INSTALLED,
    val settings: VaultSettingsState = VaultSettingsState(),
    val hasMediaPermission: Boolean = false,
    val snackbarMessage: String? = null
) {
    val isCompareSelectionMode: Boolean
        get() = selectedCompareIds.isNotEmpty()
}

@OptIn(ExperimentalCoroutinesApi::class)
class VaultViewModel(
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val selectedFilter = MutableStateFlow(VaultFilter.ALL)
    private val selectedCompareIds = MutableStateFlow<List<Long>>(emptyList())
    private val permissionRefreshTrigger = MutableStateFlow(0)
    private val snackbarMessage = MutableStateFlow<String?>(null)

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
        selectedCompareIds,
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
        val compareIds = values[8] as List<Long>
        val message = values[9] as String?

        val filtered = when (filter) {
            VaultFilter.ALL -> searched
            VaultFilter.EXPIRING_SOON -> searched
                .filter { DateFormatters.isExpiringSoon(it.expirationDateMillis) }
                .sortedBy { it.expirationDateMillis ?: Long.MAX_VALUE }
            else -> {
                val targetCategory = filter.toCategoryOrNull()
                searched.filter { it.categoryEnum == targetCategory }
            }
        }

        val activeIdSet = allActive.mapTo(HashSet()) { it.id }
        val validCompareIds = compareIds.filter { it in activeIdSet }

        VaultUiState(
            searchQuery = query,
            selectedFilter = filter,
            screenshots = filtered,
            selectedCompareIds = validCompareIds,
            totalVaultCount = allActive.size,
            indexingProgress = progress,
            modelStatus = modelStatus,
            settings = settings,
            hasMediaPermission = repository.hasPermissionForEnabledSources(settings),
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

    fun toggleCompareSelection(id: Long) {
        val current = selectedCompareIds.value
        if (id in current) {
            selectedCompareIds.update { it.filterNot { existing -> existing == id } }
        } else if (current.size >= 3) {
            snackbarMessage.value = "You can compare up to 3 items at once"
        } else {
            selectedCompareIds.update { it + id }
        }
    }

    fun clearCompareSelection() {
        selectedCompareIds.value = emptyList()
    }

    fun refreshMediaPermission() {
        permissionRefreshTrigger.value++
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    fun scanDeviceScreenshots() {
        viewModelScope.launch {
            permissionRefreshTrigger.value++
            val currentSettings = uiState.value.settings
            val anySourceEnabled = currentSettings.indexScreenshots ||
                currentSettings.indexAllPhotos ||
                currentSettings.indexVideos
            if (!anySourceEnabled) {
                snackbarMessage.value = "Enable a Media Source in Settings to scan"
                return@launch
            }
            if (!repository.hasPermissionForEnabledSources(currentSettings)) {
                snackbarMessage.value = "Media permission needed to scan your enabled sources"
                return@launch
            }
            val indexed = repository.scanAndIndexDeviceScreenshots()
            snackbarMessage.value = if (indexed > 0) {
                "Indexed $indexed new item${if (indexed == 1) "" else "s"} on-device"
            } else {
                "Vault is up to date — no new items found"
            }
        }
    }

    class Factory(private val repository: ScreenshotRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return VaultViewModel(repository) as T
        }
    }
}
