package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.ScreenshotEntity
import com.example.data.preferences.ExpiredHandlingMode
import com.example.data.repository.ScreenshotRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ExpiringUiState(
    val upcomingItems: List<ScreenshotEntity> = emptyList(),
    val expiredItems: List<ScreenshotEntity> = emptyList(),
    val defaultLeadHours: Int = 24,
    val expiredHandlingMode: ExpiredHandlingMode = ExpiredHandlingMode.KEEP,
    val snackbarMessage: String? = null
)

class ExpiringViewModel(
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val snackbarMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ExpiringUiState> = combine(
        repository.expiringScreenshots,
        repository.settings,
        snackbarMessage
    ) { expiring, settings, message ->
        val now = System.currentTimeMillis()
        val upcoming = expiring
            .filter { (it.expirationDateMillis ?: 0L) >= now }
            .sortedBy { it.expirationDateMillis }
        val expired = expiring
            .filter { (it.expirationDateMillis ?: Long.MAX_VALUE) < now }
            .sortedByDescending { it.expirationDateMillis }

        ExpiringUiState(
            upcomingItems = upcoming,
            expiredItems = expired,
            defaultLeadHours = settings.defaultReminderLeadHours,
            expiredHandlingMode = settings.expiredHandlingMode,
            snackbarMessage = message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ExpiringUiState()
    )

    fun toggleReminder(item: ScreenshotEntity, leadHours: Int? = null) {
        viewModelScope.launch {
            val enable = !item.reminderEnabled || (leadHours != null && leadHours != item.reminderLeadHours)
            val effectiveHours = leadHours ?: item.reminderLeadHours
            repository.setReminder(item.id, enable, effectiveHours)
            snackbarMessage.value = if (enable) {
                "Local reminder set for ${effectiveHours}h before deadline"
            } else {
                "Reminder turned off"
            }
        }
    }

    fun archiveItem(id: Long) {
        viewModelScope.launch {
            repository.setArchived(id, true)
            snackbarMessage.value = "Screenshot archived"
        }
    }

    fun deleteItem(id: Long) {
        viewModelScope.launch {
            repository.deleteScreenshot(id)
            snackbarMessage.value = "Removed from VaultShot"
        }
    }

    fun archiveAllExpired() {
        viewModelScope.launch {
            repository.archiveAllExpired()
            snackbarMessage.value = "Archived all expired screenshots"
        }
    }

    fun deleteAllExpired() {
        viewModelScope.launch {
            repository.deleteAllExpired()
            snackbarMessage.value = "Deleted all expired screenshots"
        }
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    class Factory(private val repository: ScreenshotRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ExpiringViewModel(repository) as T
        }
    }
}
