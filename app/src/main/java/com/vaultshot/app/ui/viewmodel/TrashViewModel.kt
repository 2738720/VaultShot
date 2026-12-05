package com.vaultshot.app.ui.viewmodel

import android.content.Intent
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

data class TrashUiState(
    val trashedItems: List<ScreenshotEntity> = emptyList(),
    val isBusy: Boolean = false,
    val snackbarMessage: String? = null,
    val canManageMedia: Boolean = false,
    val showManageMediaBanner: Boolean = false
)

class TrashViewModel(
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val isBusy = MutableStateFlow(false)
    private val snackbarMessage = MutableStateFlow<String?>(null)
    private val canManageMediaFlow = MutableStateFlow(repository.canManageMedia())
    private var pendingRestoreIds: List<Long> = emptyList()
    private var pendingDeleteIds: List<Long> = emptyList()

    init {
        refresh()
    }

    fun refresh() {
        canManageMediaFlow.value = repository.canManageMedia()
        viewModelScope.launch {
            repository.syncTrashedMediaStoreItems()
            repository.purgeExpiredTrashIfNeeded()
        }
    }

    fun refreshManageMediaState() {
        canManageMediaFlow.value = repository.canManageMedia()
        viewModelScope.launch {
            repository.syncTrashedMediaStoreItems()
        }
    }

    fun createManageMediaIntent(): Intent = repository.createManageMediaIntent()

    fun dismissManageMediaBanner() {
        viewModelScope.launch {
            repository.dismissManageMediaBanner()
        }
    }

    val uiState: StateFlow<TrashUiState> = combine(
        repository.trashedScreenshots,
        isBusy,
        snackbarMessage,
        canManageMediaFlow,
        repository.settings
    ) { items, busy, message, canManage, settings ->
        TrashUiState(
            trashedItems = items,
            isBusy = busy,
            snackbarMessage = message,
            canManageMedia = canManage,
            showManageMediaBanner = !canManage && !settings.dismissedManageMediaBanner
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TrashUiState(canManageMedia = repository.canManageMedia())
    )

    fun restoreItem(
        item: ScreenshotEntity,
        onNeedsConfirmation: (IntentSender) -> Unit
    ) {
        restoreBatch(listOf(item), onNeedsConfirmation)
    }

    fun restoreAll(onNeedsConfirmation: (IntentSender) -> Unit) {
        restoreBatch(uiState.value.trashedItems, onNeedsConfirmation)
    }

    private fun restoreBatch(
        items: List<ScreenshotEntity>,
        onNeedsConfirmation: (IntentSender) -> Unit
    ) {
        if (items.isEmpty() || isBusy.value) return
        viewModelScope.launch {
            isBusy.value = true
            try {
                val prep = repository.prepareBatchRestoreFromTrash(items)
                val directRestoreIds = prep.legacyDeletedIds.distinct()
                val missingIds = prep.alreadyMissingIds.distinct()

                if (directRestoreIds.isNotEmpty()) {
                    repository.finalizeBatchRestoreFromTrash(directRestoreIds)
                }
                if (missingIds.isNotEmpty()) {
                    repository.finalizeBatchDelete(missingIds)
                }

                if (prep.intentSender != null && prep.pendingConfirmationIds.isNotEmpty()) {
                    pendingRestoreIds = prep.pendingConfirmationIds
                    onNeedsConfirmation(prep.intentSender)
                } else {
                    isBusy.value = false
                    snackbarMessage.value = when {
                        directRestoreIds.isNotEmpty() ->
                            "Restored ${directRestoreIds.size} item${if (directRestoreIds.size == 1) "" else "s"} to Vault"
                        missingIds.isNotEmpty() ->
                            "Removed ${missingIds.size} item${if (missingIds.size == 1) "" else "s"} already deleted from device"
                        else -> null
                    }
                }
            } catch (e: Exception) {
                isBusy.value = false
                snackbarMessage.value = "Could not restore items: ${e.message ?: "error"}"
            }
        }
    }

    fun onRestoreConfirmationResult(confirmed: Boolean) {
        val ids = pendingRestoreIds
        pendingRestoreIds = emptyList()

        viewModelScope.launch {
            try {
                if (confirmed && ids.isNotEmpty()) {
                    repository.finalizeBatchRestoreFromTrash(ids)
                    snackbarMessage.value =
                        "Restored ${ids.size} item${if (ids.size == 1) "" else "s"} to Vault"
                } else if (!confirmed) {
                    snackbarMessage.value = "Restore cancelled"
                }
            } finally {
                isBusy.value = false
            }
        }
    }

    fun requestPermanentDelete(
        item: ScreenshotEntity,
        onNeedsConfirmation: (IntentSender) -> Unit
    ) {
        requestPermanentDeleteBatch(listOf(item), onNeedsConfirmation)
    }

    fun requestEmptyTrash(onNeedsConfirmation: (IntentSender) -> Unit) {
        requestPermanentDeleteBatch(uiState.value.trashedItems, onNeedsConfirmation)
    }

    private fun requestPermanentDeleteBatch(
        items: List<ScreenshotEntity>,
        onNeedsConfirmation: (IntentSender) -> Unit
    ) {
        if (items.isEmpty() || isBusy.value) return
        viewModelScope.launch {
            isBusy.value = true
            try {
                val prep = repository.prepareBatchMediaDelete(items, includeTrashed = true)
                val immediateIds = (prep.legacyDeletedIds + prep.alreadyMissingIds).distinct()
                if (immediateIds.isNotEmpty()) {
                    repository.finalizeBatchDelete(immediateIds)
                }

                if (prep.intentSender != null && prep.pendingConfirmationIds.isNotEmpty()) {
                    pendingDeleteIds = prep.pendingConfirmationIds
                    onNeedsConfirmation(prep.intentSender)
                } else {
                    isBusy.value = false
                    if (immediateIds.isNotEmpty()) {
                        snackbarMessage.value =
                            "Permanently deleted ${immediateIds.size} item${if (immediateIds.size == 1) "" else "s"}"
                    }
                }
            } catch (e: Exception) {
                isBusy.value = false
                snackbarMessage.value = "Could not delete permanently: ${e.message ?: "error"}"
            }
        }
    }

    fun onPermanentDeleteResult(confirmed: Boolean) {
        val ids = pendingDeleteIds
        pendingDeleteIds = emptyList()

        viewModelScope.launch {
            try {
                if (confirmed && ids.isNotEmpty()) {
                    repository.finalizeBatchDelete(ids)
                    snackbarMessage.value =
                        "Permanently deleted ${ids.size} item${if (ids.size == 1) "" else "s"}"
                } else if (!confirmed) {
                    snackbarMessage.value = "Permanent deletion cancelled"
                }
            } finally {
                isBusy.value = false
            }
        }
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    class Factory(private val repository: ScreenshotRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return TrashViewModel(repository) as T
        }
    }
}
