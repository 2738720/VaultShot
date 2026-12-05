package com.vaultshot.app.ui.viewmodel

import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.cleanup.DuplicateGroup
import com.vaultshot.app.domain.cleanup.DuplicateGroupFinder
import com.vaultshot.app.ui.util.DateFormatters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DuplicatesUiState(
    val groups: List<DuplicateGroup> = emptyList(),
    val selectedForDeleteIds: Set<Long> = emptySet(),
    val isScanningHashes: Boolean = false,
    val isDeleting: Boolean = false,
    val totalDeletedCount: Int = 0,
    val totalFreedBytes: Long = 0L,
    val snackbarMessage: String? = null
) {
    val selectedItems: List<ScreenshotEntity>
        get() = groups
            .flatMap { it.items }
            .filter { it.id in selectedForDeleteIds }

    val selectedCount: Int
        get() = selectedItems.size

    val selectedBytesToFree: Long
        get() = selectedItems.sumOf { it.fileSizeBytes.coerceAtLeast(0L) }

    val totalDuplicateExtras: Int
        get() = groups.sumOf { it.duplicateItems.size }
}

class DuplicatesViewModel(
    private val repository: ScreenshotRepository
) : ViewModel() {

    /**
     * Explicit per-item user toggles overriding the default rule
     * ("Best" kept, all other duplicates in each group pre-selected for deletion).
     */
    private val manualOverrides = MutableStateFlow<Map<Long, Boolean>>(emptyMap())
    private val isScanningHashes = MutableStateFlow(false)
    private val exactContentHashes = MutableStateFlow<Map<Long, String>>(emptyMap())
    private val isDeleting = MutableStateFlow(false)
    private val totalDeletedCount = MutableStateFlow(0)
    private val totalFreedBytes = MutableStateFlow(0L)
    private val snackbarMessage = MutableStateFlow<String?>(null)

    private val attemptedHashIds = mutableSetOf<Long>()
    private val attemptedSizeIds = mutableSetOf<Long>()

    private var pendingDeleteIds: List<Long> = emptyList()
    private var pendingDeleteBytes: Long = 0L

    init {
        viewModelScope.launch {
            repository.activeScreenshots.collect { items ->
                val needHash = items.filter { it.perceptualHash == null && it.id !in attemptedHashIds }
                if (needHash.isNotEmpty()) {
                    attemptedHashIds.addAll(needHash.map { it.id })
                    isScanningHashes.value = true
                    try {
                        repository.backfillMissingPerceptualHashes(needHash)
                    } finally {
                        isScanningHashes.value = false
                    }
                }

                val needSize = items.filter { it.fileSizeBytes <= 0L && it.id !in attemptedSizeIds }
                if (needSize.isNotEmpty()) {
                    attemptedSizeIds.addAll(needSize.map { it.id })
                    repository.backfillMissingFileSizes(needSize)
                }

                val exactMap = repository.computeExactHashesForSameSizeItems(items)
                if (exactMap != exactContentHashes.value) {
                    exactContentHashes.value = exactMap
                }
            }
        }
    }

    val uiState: StateFlow<DuplicatesUiState> = combine(
        repository.activeScreenshots,
        manualOverrides,
        isScanningHashes,
        exactContentHashes,
        isDeleting,
        totalDeletedCount,
        totalFreedBytes,
        snackbarMessage
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val activeItems = values[0] as List<ScreenshotEntity>
        @Suppress("UNCHECKED_CAST")
        val overrides = values[1] as Map<Long, Boolean>
        val scanning = values[2] as Boolean
        @Suppress("UNCHECKED_CAST")
        val exactHashes = values[3] as Map<Long, String>
        val deleting = values[4] as Boolean
        val deletedCount = values[5] as Int
        val freedBytes = values[6] as Long
        val message = values[7] as String?

        val groups = DuplicateGroupFinder.findGroups(
            items = activeItems,
            exactContentHashes = exactHashes
        )
        val selectedIds = buildSet {
            groups.forEach { group ->
                group.items.forEach { item ->
                    val defaultSelected = item.id != group.bestItemId
                    val isSelected = overrides[item.id] ?: defaultSelected
                    if (isSelected) add(item.id)
                }
            }
        }

        DuplicatesUiState(
            groups = groups,
            selectedForDeleteIds = selectedIds,
            isScanningHashes = scanning,
            isDeleting = deleting,
            totalDeletedCount = deletedCount,
            totalFreedBytes = freedBytes,
            snackbarMessage = message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DuplicatesUiState()
    )

    fun toggleItemSelection(itemId: Long, isBestItem: Boolean) {
        manualOverrides.update { current ->
            val currentSelected = current[itemId] ?: !isBestItem
            current + (itemId to !currentSelected)
        }
    }

    fun resetToBestOnly() {
        manualOverrides.value = emptyMap()
        snackbarMessage.value = "Reset selection to keep the best copy in each set"
    }

    fun requestBatchDelete(onLaunchIntentSender: (IntentSender) -> Unit) {
        val selected = uiState.value.selectedItems
        if (selected.isEmpty() || isDeleting.value) return

        viewModelScope.launch {
            isDeleting.value = true
            try {
                val prep = repository.prepareBatchTrash(selected)
                val immediateIds = (prep.legacyDeletedIds + prep.alreadyMissingIds).distinct()
                val bytesById = selected.associate { it.id to it.fileSizeBytes.coerceAtLeast(0L) }

                if (immediateIds.isNotEmpty()) {
                    val immediateBytes = immediateIds.sumOf { bytesById[it] ?: 0L }
                    repository.finalizeBatchTrash(immediateIds)
                    manualOverrides.update { map -> map - immediateIds.toSet() }
                    totalDeletedCount.update { it + immediateIds.size }
                    totalFreedBytes.update { it + immediateBytes }
                }

                if (prep.intentSender != null && prep.pendingConfirmationIds.isNotEmpty()) {
                    pendingDeleteIds = prep.pendingConfirmationIds
                    pendingDeleteBytes = prep.pendingConfirmationIds.sumOf { bytesById[it] ?: 0L }
                    onLaunchIntentSender(prep.intentSender)
                } else {
                    isDeleting.value = false
                    if (immediateIds.isNotEmpty()) {
                        val freedLabel = DateFormatters.formatStorageMb(
                            immediateIds.sumOf { bytesById[it] ?: 0L }
                        )
                        snackbarMessage.value =
                            "Moved ${immediateIds.size} duplicate${if (immediateIds.size == 1) "" else "s"} to Trash • $freedLabel"
                    }
                }
            } catch (e: Exception) {
                isDeleting.value = false
                snackbarMessage.value = "Could not move duplicates to Trash: ${e.message ?: "error"}"
            }
        }
    }

    fun onBatchDeleteResult(confirmed: Boolean) {
        val ids = pendingDeleteIds
        val bytes = pendingDeleteBytes
        pendingDeleteIds = emptyList()
        pendingDeleteBytes = 0L

        viewModelScope.launch {
            try {
                if (confirmed && ids.isNotEmpty()) {
                    repository.finalizeBatchTrash(ids)
                    manualOverrides.update { map -> map - ids.toSet() }
                    totalDeletedCount.update { it + ids.size }
                    totalFreedBytes.update { it + bytes }
                    snackbarMessage.value =
                        "Moved ${ids.size} duplicate${if (ids.size == 1) "" else "s"} to Trash • ${DateFormatters.formatStorageMb(bytes)}"
                } else if (!confirmed) {
                    snackbarMessage.value = "Move to Trash cancelled — your duplicates are still selected"
                }
            } finally {
                isDeleting.value = false
            }
        }
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    class Factory(private val repository: ScreenshotRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DuplicatesViewModel(repository) as T
        }
    }
}
