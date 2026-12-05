package com.vaultshot.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vaultshot.app.data.preferences.VaultSettingsState
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.media.DeviceMediaFolder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MonitoredFoldersUiState(
    val folders: List<DeviceMediaFolder> = emptyList(),
    val selectedBucketIds: Set<String> = emptySet(),
    val useCustomFilter: Boolean = false,
    val isLoading: Boolean = true,
    val hasMediaPermission: Boolean = false,
    val isScreenshotsOnlyActive: Boolean = false,
    val snackbarMessage: String? = null
) {
    val selectedCount: Int
        get() = folders.count { it.bucketId in selectedBucketIds }

    val selectedTotalItems: Int
        get() = folders.filter { it.bucketId in selectedBucketIds }.sumOf { it.itemCount }
}

class MonitoredFoldersViewModel(
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val folders = MutableStateFlow<List<DeviceMediaFolder>>(emptyList())
    private val isLoading = MutableStateFlow(true)
    private val permissionRefreshTrigger = MutableStateFlow(0)
    private val snackbarMessage = MutableStateFlow<String?>(null)
    private var hasPendingScan = false

    init {
        loadFolders()
    }

    val uiState: StateFlow<MonitoredFoldersUiState> = combine(
        folders,
        repository.settings,
        isLoading,
        permissionRefreshTrigger,
        snackbarMessage
    ) { folderList, settings, loading, _, message ->
        val effectiveSelected = resolveEffectiveSelection(folderList, settings)
        val screenshotBucketIds = folderList
            .filter { it.isScreenshotsFolder }
            .mapTo(HashSet()) { it.bucketId }
        val isScreenshotsOnly = settings.useMonitoredFolders &&
            screenshotBucketIds.isNotEmpty() &&
            effectiveSelected == screenshotBucketIds

        MonitoredFoldersUiState(
            folders = folderList,
            selectedBucketIds = effectiveSelected,
            useCustomFilter = settings.useMonitoredFolders,
            isLoading = loading,
            hasMediaPermission = repository.hasMediaPermission() || repository.hasVideoPermission(),
            isScreenshotsOnlyActive = isScreenshotsOnly,
            snackbarMessage = message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = MonitoredFoldersUiState(
            hasMediaPermission = repository.hasMediaPermission() || repository.hasVideoPermission()
        )
    )

    private fun resolveEffectiveSelection(
        folderList: List<DeviceMediaFolder>,
        settings: VaultSettingsState
    ): Set<String> {
        if (settings.useMonitoredFolders) {
            return settings.monitoredBucketIds
        }
        return when {
            settings.indexAllPhotos -> folderList.mapTo(HashSet()) { it.bucketId }
            settings.indexScreenshots -> folderList
                .filter { it.isScreenshotsFolder }
                .mapTo(HashSet()) { it.bucketId }
            else -> emptySet()
        }
    }

    fun loadFolders() {
        viewModelScope.launch {
            isLoading.value = true
            permissionRefreshTrigger.value++
            try {
                if (repository.hasMediaPermission() || repository.hasVideoPermission()) {
                    folders.value = repository.queryDeviceFolders()
                } else {
                    folders.value = emptyList()
                }
            } finally {
                isLoading.value = false
            }
        }
    }

    fun toggleFolder(folder: DeviceMediaFolder, enabled: Boolean) {
        viewModelScope.launch {
            val currentFolders = folders.value
            val currentSettings = repository.settings.first()
            val currentSelected = resolveEffectiveSelection(currentFolders, currentSettings).toMutableSet()
            if (enabled) {
                currentSelected.add(folder.bucketId)
            } else {
                currentSelected.remove(folder.bucketId)
            }
            val names = currentFolders
                .filter { it.bucketId in currentSelected }
                .mapTo(LinkedHashSet()) { it.displayName }

            hasPendingScan = true
            repository.updateMonitoredFolders(
                useCustomFilter = true,
                bucketIds = currentSelected,
                folderNames = names,
                triggerScan = false
            )
        }
    }

    fun applyScreenshotsOnlyPreset() {
        viewModelScope.launch {
            val currentFolders = folders.value
            val screenshotFolders = currentFolders.filter { it.isScreenshotsFolder }
            if (screenshotFolders.isEmpty()) {
                snackbarMessage.value = "No Screenshots folder found on this device yet"
                return@launch
            }
            val bucketIds = screenshotFolders.mapTo(LinkedHashSet()) { it.bucketId }
            val names = screenshotFolders.mapTo(LinkedHashSet()) { it.displayName }
            hasPendingScan = false
            repository.updateMonitoredFolders(
                useCustomFilter = true,
                bucketIds = bucketIds,
                folderNames = names,
                triggerScan = true
            )
            snackbarMessage.value = "Screenshots Only enabled — scanning ${screenshotFolders.sumOf { it.itemCount }} items"
        }
    }

    fun selectAllFolders() {
        viewModelScope.launch {
            val currentFolders = folders.value
            if (currentFolders.isEmpty()) return@launch
            val bucketIds = currentFolders.mapTo(LinkedHashSet()) { it.bucketId }
            val names = currentFolders.mapTo(LinkedHashSet()) { it.displayName }
            hasPendingScan = false
            repository.updateMonitoredFolders(
                useCustomFilter = true,
                bucketIds = bucketIds,
                folderNames = names,
                triggerScan = true
            )
            snackbarMessage.value = "All ${currentFolders.size} folders selected — scanning in background"
        }
    }

    fun scanSelectedFoldersNow() {
        viewModelScope.launch {
            val current = uiState.value
            if (current.selectedBucketIds.isEmpty()) {
                snackbarMessage.value = "Enable at least one folder to scan"
                return@launch
            }
            hasPendingScan = false
            val names = current.folders
                .filter { it.bucketId in current.selectedBucketIds }
                .mapTo(LinkedHashSet()) { it.displayName }
            repository.updateMonitoredFolders(
                useCustomFilter = true,
                bucketIds = current.selectedBucketIds,
                folderNames = names,
                triggerScan = true
            )
            snackbarMessage.value = "Scanning ${current.selectedCount} monitored folder${if (current.selectedCount == 1) "" else "s"}…"
        }
    }

    fun flushPendingScanOnExit() {
        if (!hasPendingScan) return
        hasPendingScan = false
        val current = uiState.value
        if (current.selectedBucketIds.isNotEmpty() && current.hasMediaPermission) {
            repository.enqueueBackgroundScan(replaceExisting = true)
        }
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    class Factory(private val repository: ScreenshotRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MonitoredFoldersViewModel(repository) as T
        }
    }
}
