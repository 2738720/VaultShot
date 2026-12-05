package com.vaultshot.app.ui.viewmodel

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

data class LockboxUiState(
    val isUnlocked: Boolean = false,
    val lockedItems: List<ScreenshotEntity> = emptyList(),
    val lockedCount: Int = 0,
    val busyItemId: Long? = null,
    val authErrorMessage: String? = null,
    val snackbarMessage: String? = null
)

class LockboxViewModel(
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val isUnlocked = MutableStateFlow(false)
    private val busyItemId = MutableStateFlow<Long?>(null)
    private val authErrorMessage = MutableStateFlow<String?>(null)
    private val snackbarMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<LockboxUiState> = combine(
        isUnlocked,
        repository.lockedScreenshots,
        repository.lockedCount,
        busyItemId,
        authErrorMessage,
        snackbarMessage
    ) { values ->
        val unlocked = values[0] as Boolean
        @Suppress("UNCHECKED_CAST")
        val items = values[1] as List<ScreenshotEntity>
        val count = values[2] as Int
        val busyId = values[3] as Long?
        val authErr = values[4] as String?
        val snack = values[5] as String?

        LockboxUiState(
            isUnlocked = unlocked,
            lockedItems = if (unlocked) items else emptyList(),
            lockedCount = count,
            busyItemId = busyId,
            authErrorMessage = authErr,
            snackbarMessage = snack
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = LockboxUiState()
    )

    fun onUnlockSuccess() {
        authErrorMessage.value = null
        isUnlocked.value = true
    }

    fun onAuthError(message: String) {
        authErrorMessage.value = message
    }

    fun lock() {
        isUnlocked.value = false
    }

    fun exportToGallery(id: Long) {
        viewModelScope.launch {
            busyItemId.value = id
            try {
                val result = repository.exportFromLockboxToGallery(id)
                snackbarMessage.value = result.fold(
                    onSuccess = { "Exported back to gallery and main Vault" },
                    onFailure = { err -> err.message ?: "Failed to export to gallery" }
                )
            } finally {
                busyItemId.value = null
            }
        }
    }

    fun deletePermanently(id: Long) {
        viewModelScope.launch {
            busyItemId.value = id
            try {
                repository.deleteScreenshot(id)
                snackbarMessage.value = "Permanently deleted from Lockbox"
            } finally {
                busyItemId.value = null
            }
        }
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    class Factory(private val repository: ScreenshotRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return LockboxViewModel(repository) as T
        }
    }
}
