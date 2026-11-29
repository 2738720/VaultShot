package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.ScreenshotEntity
import com.example.data.model.QuickAction
import com.example.data.model.ScreenshotCategory
import com.example.data.repository.ScreenshotRepository
import com.example.domain.ai.ModelStatus
import com.example.domain.ai.QuickActionExtractor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DetailUiState(
    val screenshot: ScreenshotEntity? = null,
    val quickActions: List<QuickAction> = emptyList(),
    val isReanalyzing: Boolean = false,
    val modelStatus: ModelStatus = ModelStatus.NOT_INSTALLED,
    val snackbarMessage: String? = null,
    val isDeleted: Boolean = false
)

class DetailViewModel(
    private val screenshotId: Long,
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val isReanalyzing = MutableStateFlow(false)
    private val snackbarMessage = MutableStateFlow<String?>(null)
    private val isDeleted = MutableStateFlow(false)

    val uiState: StateFlow<DetailUiState> = combine(
        repository.observeById(screenshotId),
        isReanalyzing,
        repository.aiAnalyzer.modelStatus,
        snackbarMessage,
        isDeleted
    ) { entity, reanalyzing, modelStatus, message, deleted ->
        val actions = entity?.let { QuickActionExtractor.extract(it.ocrText) }.orEmpty()
        DetailUiState(
            screenshot = entity,
            quickActions = actions,
            isReanalyzing = reanalyzing,
            modelStatus = modelStatus,
            snackbarMessage = message,
            isDeleted = deleted
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DetailUiState()
    )

    fun updateCategory(category: ScreenshotCategory) {
        viewModelScope.launch {
            repository.updateCategory(screenshotId, category)
            snackbarMessage.value = "Category updated to ${category.displayName}"
        }
    }

    fun updateSummary(summary: String) {
        viewModelScope.launch {
            repository.updateSummary(screenshotId, summary)
            snackbarMessage.value = "Summary updated"
        }
    }

    fun toggleReminder(enabled: Boolean, leadHours: Int? = null) {
        viewModelScope.launch {
            repository.setReminder(screenshotId, enabled, leadHours)
            val hours = leadHours ?: uiState.value.screenshot?.reminderLeadHours ?: 24
            snackbarMessage.value = if (enabled) {
                "Offline reminder scheduled (${hours}h before)"
            } else {
                "Reminder cancelled"
            }
        }
    }

    fun reanalyze() {
        viewModelScope.launch {
            isReanalyzing.value = true
            try {
                repository.reanalyzeScreenshot(screenshotId)
                snackbarMessage.value = if (repository.aiAnalyzer.modelStatus.value == ModelStatus.READY) {
                    "Re-analyzed on-device with LiteRT-LM"
                } else {
                    "Re-analyzed on-device with Local Heuristic Engine"
                }
            } finally {
                isReanalyzing.value = false
            }
        }
    }

    fun toggleArchive() {
        viewModelScope.launch {
            val current = uiState.value.screenshot ?: return@launch
            val nextArchived = !current.isArchived
            repository.setArchived(screenshotId, nextArchived)
            snackbarMessage.value = if (nextArchived) "Moved to Archive" else "Restored to Vault"
        }
    }

    fun delete() {
        viewModelScope.launch {
            repository.deleteScreenshot(screenshotId)
            isDeleted.value = true
        }
    }

    fun showMessage(msg: String) {
        snackbarMessage.value = msg
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    class Factory(
        private val screenshotId: Long,
        private val repository: ScreenshotRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DetailViewModel(screenshotId, repository) as T
        }
    }
}
