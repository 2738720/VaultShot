package com.vaultshot.app.ui.viewmodel

import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.repository.ScreenshotRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ArchivedUiState(
    val archivedItems: List<ScreenshotEntity> = emptyList(),
    val isDeleting: Boolean = false,
    val snackbarMessage: String? = null
)

class ArchivedViewModel(
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val isDeleting = MutableStateFlow(false)
    private val snackbarMessage = MutableStateFlow<String?>(null)
    private var pendingDeleteIds: List<Long> = emptyList()

    val uiState: StateFlow<ArchivedUiState> = combine(
        repository.archivedScreenshots,
        isDeleting,
        snackbarMessage
    ) { items, deleting, message ->
        ArchivedUiState(
            archivedItems = items,
            isDeleting = deleting,
            snackbarMessage = message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ArchivedUiState()
    )

    fun unarchiveItem(id: Long) {
        viewModelScope.launch {
            repository.setArchived(id, archived = false)
            snackbarMessage.value = "Restored to Vault"
        }
    }

    fun unarchiveAll() {
        val items = uiState.value.archivedItems
        if (items.isEmpty()) return
        viewModelScope.launch {
            items.forEach { item ->
                repository.setArchived(item.id, archived = false)
            }
            snackbarMessage.value = "Restored ${items.size} item${if (items.size == 1) "" else "s"} to Vault"
        }
    }

    fun requestPermanentDelete(
        item: ScreenshotEntity,
        onNeedsConfirmation: (IntentSender) -> Unit
    ) {
        if (isDeleting.value) return
        viewModelScope.launch {
            isDeleting.value = true
            try {
                val prep = repository.prepareBatchMediaDelete(listOf(item))
                val immediateIds = (prep.legacyDeletedIds + prep.alreadyMissingIds).distinct()
                if (immediateIds.isNotEmpty()) {
                    repository.finalizeBatchDelete(immediateIds)
                }

                if (prep.intentSender != null && prep.pendingConfirmationIds.isNotEmpty()) {
                    pendingDeleteIds = prep.pendingConfirmationIds
                    onNeedsConfirmation(prep.intentSender)
                } else {
                    isDeleting.value = false
                    if (immediateIds.isNotEmpty()) {
                        snackbarMessage.value = "Deleted permanently"
                    }
                }
            } catch (e: Exception) {
                isDeleting.value = false
                snackbarMessage.value = "Could not delete item: ${e.message ?: "error"}"
            }
        }
    }

    fun onDeleteConfirmationResult(confirmed: Boolean) {
        val ids = pendingDeleteIds
        pendingDeleteIds = emptyList()

        viewModelScope.launch {
            try {
                if (confirmed && ids.isNotEmpty()) {
                    repository.finalizeBatchDelete(ids)
                    snackbarMessage.value = "Deleted permanently"
                } else if (!confirmed) {
                    snackbarMessage.value = "Deletion cancelled"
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
            return ArchivedViewModel(repository) as T
        }
    }
}
