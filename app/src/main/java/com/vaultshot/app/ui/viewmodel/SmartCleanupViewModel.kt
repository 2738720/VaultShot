package com.vaultshot.app.ui.viewmodel

import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.cleanup.SmartCleanupCandidate
import com.vaultshot.app.domain.cleanup.SmartCleanupGroup
import com.vaultshot.app.domain.cleanup.SmartCleanupResult
import com.vaultshot.app.ui.util.DateFormatters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SmartCleanupUiState(
    val result: SmartCleanupResult = SmartCleanupResult(),
    val uncheckedIds: Set<Long> = emptySet(),
    val isScanning: Boolean = false,
    val isCleaning: Boolean = false,
    val totalTrashedCount: Int = 0,
    val totalTrashedBytes: Long = 0L,
    val snackbarMessage: String? = null
) {
    val totalFoundCount: Int
        get() = result.totalCount

    val totalReclaimableBytes: Long
        get() = result.totalReclaimableBytes

    val groupedCandidates: Map<SmartCleanupGroup, List<SmartCleanupCandidate>>
        get() = result.groupedCandidates()

    val checkedCandidates: List<SmartCleanupCandidate>
        get() = result.candidates.filter { it.entity.id !in uncheckedIds }

    val checkedCount: Int
        get() = checkedCandidates.size

    val checkedBytes: Long
        get() = checkedCandidates.sumOf { it.entity.fileSizeBytes.coerceAtLeast(0L) }

    val allChecked: Boolean
        get() = result.candidates.isNotEmpty() && uncheckedIds.isEmpty()

    fun isChecked(id: Long): Boolean = id !in uncheckedIds
}

class SmartCleanupViewModel(
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val uncheckedIds = MutableStateFlow<Set<Long>>(emptySet())
    private val isScanning = MutableStateFlow(false)
    private val isCleaning = MutableStateFlow(false)
    private val totalTrashedCount = MutableStateFlow(0)
    private val totalTrashedBytes = MutableStateFlow(0L)
    private val snackbarMessage = MutableStateFlow<String?>(null)

    private var pendingTrashIds: List<Long> = emptyList()
    private var pendingTrashBytes: Long = 0L

    init {
        refreshScan()
    }

    val uiState: StateFlow<SmartCleanupUiState> = combine(
        repository.smartCleanupResult,
        uncheckedIds,
        isScanning,
        isCleaning,
        totalTrashedCount,
        totalTrashedBytes,
        snackbarMessage
    ) { values ->
        val result = values[0] as SmartCleanupResult
        @Suppress("UNCHECKED_CAST")
        val unchecked = values[1] as Set<Long>
        val scanning = values[2] as Boolean
        val cleaning = values[3] as Boolean
        val trashedCount = values[4] as Int
        val trashedBytes = values[5] as Long
        val message = values[6] as String?

        val validCandidateIds = result.candidates.mapTo(HashSet()) { it.entity.id }
        val activeUnchecked = unchecked.filterTo(HashSet()) { it in validCandidateIds }

        SmartCleanupUiState(
            result = result,
            uncheckedIds = activeUnchecked,
            isScanning = scanning,
            isCleaning = cleaning,
            totalTrashedCount = trashedCount,
            totalTrashedBytes = trashedBytes,
            snackbarMessage = message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SmartCleanupUiState(isScanning = true)
    )

    fun refreshScan() {
        if (isScanning.value) return
        viewModelScope.launch {
            isScanning.value = true
            try {
                repository.scanSmartCleanupNow(backfillSizes = true)
            } finally {
                isScanning.value = false
            }
        }
    }

    fun toggleItemChecked(id: Long) {
        uncheckedIds.update { current ->
            if (id in current) current - id else current + id
        }
    }

    fun selectAll() {
        uncheckedIds.value = emptySet()
    }

    fun clearAllChecks() {
        val allIds = uiState.value.result.candidates.mapTo(HashSet()) { it.entity.id }
        uncheckedIds.value = allIds
    }

    fun keepItem(id: Long) {
        viewModelScope.launch {
            repository.dismissSmartCleanupItem(id)
            uncheckedIds.update { it - id }
            snackbarMessage.value = "Kept — won't be suggested again"
        }
    }

    fun requestCleanChecked(onLaunchIntentSender: (IntentSender) -> Unit) {
        val checkedItems = uiState.value.checkedCandidates.map { it.entity }
        if (checkedItems.isEmpty() || isCleaning.value) return

        viewModelScope.launch {
            isCleaning.value = true
            try {
                val prep = repository.prepareBatchTrash(checkedItems)
                val immediateIds = (prep.legacyDeletedIds + prep.alreadyMissingIds).distinct()
                val bytesById = checkedItems.associate { it.id to it.fileSizeBytes.coerceAtLeast(0L) }

                if (immediateIds.isNotEmpty()) {
                    val immediateBytes = immediateIds.sumOf { bytesById[it] ?: 0L }
                    repository.finalizeBatchTrash(immediateIds)
                    uncheckedIds.update { it - immediateIds.toSet() }
                    totalTrashedCount.update { it + immediateIds.size }
                    totalTrashedBytes.update { it + immediateBytes }
                }

                if (prep.intentSender != null && prep.pendingConfirmationIds.isNotEmpty()) {
                    pendingTrashIds = prep.pendingConfirmationIds
                    pendingTrashBytes = prep.pendingConfirmationIds.sumOf { bytesById[it] ?: 0L }
                    onLaunchIntentSender(prep.intentSender)
                } else {
                    isCleaning.value = false
                    if (immediateIds.isNotEmpty()) {
                        val freedLabel = DateFormatters.formatStorageMb(
                            immediateIds.sumOf { bytesById[it] ?: 0L }
                        )
                        snackbarMessage.value =
                            "Moved ${immediateIds.size} item${if (immediateIds.size == 1) "" else "s"} to Trash • $freedLabel"
                    }
                }
            } catch (e: Exception) {
                isCleaning.value = false
                snackbarMessage.value = "Could not move items to Trash: ${e.message ?: "error"}"
            }
        }
    }

    fun onTrashResult(confirmed: Boolean) {
        val ids = pendingTrashIds
        val bytes = pendingTrashBytes
        pendingTrashIds = emptyList()
        pendingTrashBytes = 0L

        viewModelScope.launch {
            try {
                if (confirmed && ids.isNotEmpty()) {
                    repository.finalizeBatchTrash(ids)
                    uncheckedIds.update { it - ids.toSet() }
                    totalTrashedCount.update { it + ids.size }
                    totalTrashedBytes.update { it + bytes }
                    snackbarMessage.value =
                        "Moved ${ids.size} item${if (ids.size == 1) "" else "s"} to Trash • ${DateFormatters.formatStorageMb(bytes)}"
                } else if (!confirmed) {
                    snackbarMessage.value = "Move to Trash cancelled — nothing was deleted"
                }
            } finally {
                isCleaning.value = false
            }
        }
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    class Factory(
        private val repository: ScreenshotRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SmartCleanupViewModel(repository) as T
        }
    }
}
