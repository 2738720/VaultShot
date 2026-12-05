package com.vaultshot.app.ui.viewmodel

import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.ui.util.DateFormatters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private sealed interface CleanupDecision {
    val item: ScreenshotEntity

    data class StagedTrash(override val item: ScreenshotEntity) : CleanupDecision
    data class KeptPermanent(
        override val item: ScreenshotEntity,
        val previousLifespanType: String,
        val previousSelfDestructAtMillis: Long?
    ) : CleanupDecision
}

data class CleanupQueueUiState(
    val deck: List<ScreenshotEntity> = emptyList(),
    val readyCount: Int = 0,
    val scheduledCount: Int = 0,
    val includeUpcoming: Boolean = false,
    val queuedForDelete: List<ScreenshotEntity> = emptyList(),
    val queuedBytes: Long = 0L,
    val canUndo: Boolean = false,
    val isDeleting: Boolean = false,
    val totalDeletedCount: Int = 0,
    val totalFreedBytes: Long = 0L,
    val snackbarMessage: String? = null
)

class CleanupQueueViewModel(
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val stagedTrashIds = MutableStateFlow<List<Long>>(emptyList())
    private val includeUpcoming = MutableStateFlow(false)
    private var didAutoSelectUpcoming = false
    private val history = MutableStateFlow<List<CleanupDecision>>(emptyList())
    private val isDeleting = MutableStateFlow(false)
    private val totalDeletedCount = MutableStateFlow(0)
    private val totalFreedBytes = MutableStateFlow(0L)
    private val snackbarMessage = MutableStateFlow<String?>(null)

    private var pendingDeleteIds: List<Long> = emptyList()
    private var pendingDeleteBytes: Long = 0L

    init {
        viewModelScope.launch {
            repository.cleanupCandidates.collect { candidates ->
                if (candidates.any { it.fileSizeBytes <= 0L }) {
                    repository.backfillMissingFileSizes(candidates)
                }
                if (!didAutoSelectUpcoming && candidates.isNotEmpty()) {
                    val now = System.currentTimeMillis()
                    val hasReady = candidates.any { it.isReadyForCleanup(now) }
                    if (!hasReady) {
                        includeUpcoming.value = true
                    }
                    didAutoSelectUpcoming = true
                }
            }
        }
    }

    val uiState: StateFlow<CleanupQueueUiState> = combine(
        repository.cleanupCandidates,
        stagedTrashIds,
        includeUpcoming,
        history,
        isDeleting,
        totalDeletedCount,
        totalFreedBytes,
        snackbarMessage
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val candidates = values[0] as List<ScreenshotEntity>
        @Suppress("UNCHECKED_CAST")
        val trashIds = values[1] as List<Long>
        val showUpcoming = values[2] as Boolean
        @Suppress("UNCHECKED_CAST")
        val decisionHistory = values[3] as List<CleanupDecision>
        val deleting = values[4] as Boolean
        val deletedCount = values[5] as Int
        val freedBytes = values[6] as Long
        val message = values[7] as String?

        val now = System.currentTimeMillis()
        val trashIdSet = trashIds.toSet()
        val byId = candidates.associateBy { it.id }
        val queuedItems = trashIds.mapNotNull { byId[it] }

        val readyUnstaged = candidates.filter { it.id !in trashIdSet && it.isReadyForCleanup(now) }
        val scheduledUnstaged = candidates.filter { it.id !in trashIdSet && !it.isReadyForCleanup(now) }

        val activeDeck = if (showUpcoming) {
            readyUnstaged + scheduledUnstaged
        } else {
            readyUnstaged
        }

        CleanupQueueUiState(
            deck = activeDeck,
            readyCount = readyUnstaged.size,
            scheduledCount = scheduledUnstaged.size,
            includeUpcoming = showUpcoming,
            queuedForDelete = queuedItems,
            queuedBytes = queuedItems.sumOf { it.fileSizeBytes.coerceAtLeast(0L) },
            canUndo = decisionHistory.isNotEmpty(),
            isDeleting = deleting,
            totalDeletedCount = deletedCount,
            totalFreedBytes = freedBytes,
            snackbarMessage = message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = CleanupQueueUiState()
    )

    fun swipeLeftTrash(item: ScreenshotEntity) {
        if (item.id in stagedTrashIds.value) return
        stagedTrashIds.update { it + item.id }
        history.update { it + CleanupDecision.StagedTrash(item) }
    }

    fun swipeRightKeep(item: ScreenshotEntity) {
        val previousLifespan = item.lifespanType
        val previousSelfDestruct = item.selfDestructAtMillis
        history.update {
            it + CleanupDecision.KeptPermanent(
                item = item,
                previousLifespanType = previousLifespan,
                previousSelfDestructAtMillis = previousSelfDestruct
            )
        }
        viewModelScope.launch {
            repository.markAsPermanent(item.id)
        }
    }

    fun undoLast() {
        val last = history.value.lastOrNull() ?: return
        history.update { it.dropLast(1) }
        when (last) {
            is CleanupDecision.StagedTrash -> {
                stagedTrashIds.update { list -> list.filterNot { it == last.item.id } }
            }
            is CleanupDecision.KeptPermanent -> {
                viewModelScope.launch {
                    repository.restoreLifespan(
                        id = last.item.id,
                        lifespanType = last.previousLifespanType,
                        selfDestructAtMillis = last.previousSelfDestructAtMillis
                    )
                }
            }
        }
    }

    fun toggleIncludeUpcoming() {
        includeUpcoming.update { !it }
    }

    fun requestBatchDelete(onLaunchIntentSender: (IntentSender) -> Unit) {
        val queued = uiState.value.queuedForDelete
        if (queued.isEmpty() || isDeleting.value) return

        viewModelScope.launch {
            isDeleting.value = true
            try {
                val prep = repository.prepareBatchTrash(queued)
                val immediateIds = (prep.legacyDeletedIds + prep.alreadyMissingIds).distinct()
                val bytesById = queued.associate { it.id to it.fileSizeBytes.coerceAtLeast(0L) }

                if (immediateIds.isNotEmpty()) {
                    val immediateBytes = immediateIds.sumOf { bytesById[it] ?: 0L }
                    repository.finalizeBatchTrash(immediateIds)
                    stagedTrashIds.update { list -> list.filterNot { it in immediateIds } }
                    history.update { list -> list.filterNot { it.item.id in immediateIds } }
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
                        snackbarMessage.value = "Moved ${immediateIds.size} item${if (immediateIds.size == 1) "" else "s"} to Trash • $freedLabel"
                    }
                }
            } catch (e: Exception) {
                isDeleting.value = false
                snackbarMessage.value = "Could not move items to Trash: ${e.message ?: "error"}"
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
                    stagedTrashIds.update { list -> list.filterNot { it in ids } }
                    history.update { list -> list.filterNot { it.item.id in ids } }
                    totalDeletedCount.update { it + ids.size }
                    totalFreedBytes.update { it + bytes }
                    snackbarMessage.value = "Moved ${ids.size} item${if (ids.size == 1) "" else "s"} to Trash • ${DateFormatters.formatStorageMb(bytes)}"
                } else if (!confirmed) {
                    snackbarMessage.value = "Move to Trash cancelled — items remain staged"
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
            return CleanupQueueViewModel(repository) as T
        }
    }
}
