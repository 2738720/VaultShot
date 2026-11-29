package com.example.ui.viewmodel

import android.content.Context
import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.ScreenshotEntity
import com.example.data.model.QuickAction
import com.example.data.model.ScreenshotCategory
import com.example.data.preferences.VaultSettingsState
import com.example.data.repository.ScreenshotRepository
import com.example.domain.ai.AskImageMessage
import com.example.domain.ai.ModelStatus
import com.example.domain.ai.QuickActionExtractor
import com.example.domain.cleanup.SelfDestructPreset
import com.example.domain.live.BarcodePassScanner
import com.example.domain.live.ChecklistExtractor
import com.example.domain.live.ChecklistItem
import com.example.domain.live.DetectedBarcodePass
import com.example.domain.lockbox.SensitiveContentClassifier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DetailUiState(
    val screenshot: ScreenshotEntity? = null,
    val quickActions: List<QuickAction> = emptyList(),
    val barcodePass: DetectedBarcodePass? = null,
    val checklistItems: List<ChecklistItem> = emptyList(),
    val isSensitiveDetected: Boolean = false,
    val sensitiveReason: String? = null,
    val lockboxAutoPromptEnabled: Boolean = true,
    val isReanalyzing: Boolean = false,
    val isLockboxBusy: Boolean = false,
    val modelStatus: ModelStatus = ModelStatus.NOT_INSTALLED,
    val askMessages: List<AskImageMessage> = emptyList(),
    val isAskingAi: Boolean = false,
    val snackbarMessage: String? = null,
    val isDeleted: Boolean = false
)

class DetailViewModel(
    private val appContext: Context,
    private val screenshotId: Long,
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val isReanalyzing = MutableStateFlow(false)
    private val isLockboxBusy = MutableStateFlow(false)
    private val barcodePass = MutableStateFlow<DetectedBarcodePass?>(null)
    private val askMessages = MutableStateFlow<List<AskImageMessage>>(emptyList())
    private val isAskingAi = MutableStateFlow(false)
    private val snackbarMessage = MutableStateFlow<String?>(null)
    private val isDeleted = MutableStateFlow(false)

    private var lastScannedMediaUri: String? = null

    init {
        viewModelScope.launch {
            repository.observeById(screenshotId).collect { entity ->
                if (entity != null && !entity.isVideo) {
                    val uri = entity.effectiveMediaUri
                    if (uri != lastScannedMediaUri) {
                        lastScannedMediaUri = uri
                        val detected = BarcodePassScanner.scan(appContext, uri)
                        val old = barcodePass.value
                        barcodePass.value = detected
                        if (old != null && old !== detected && !old.croppedBitmap.isRecycled) {
                            old.croppedBitmap.recycle()
                        }
                    }
                }
            }
        }
    }

    private val askStateFlow = combine(askMessages, isAskingAi) { messages, asking ->
        messages to asking
    }

    val uiState: StateFlow<DetailUiState> = combine(
        repository.observeById(screenshotId),
        repository.settings,
        isReanalyzing,
        isLockboxBusy,
        repository.aiAnalyzer.modelStatus,
        barcodePass,
        askStateFlow,
        snackbarMessage,
        isDeleted
    ) { values ->
        val entity = values[0] as ScreenshotEntity?
        val settings = values[1] as VaultSettingsState
        val reanalyzing = values[2] as Boolean
        val lockboxBusy = values[3] as Boolean
        val modelStatus = values[4] as ModelStatus
        val pass = values[5] as DetectedBarcodePass?
        @Suppress("UNCHECKED_CAST")
        val askPair = values[6] as Pair<List<AskImageMessage>, Boolean>
        val message = values[7] as String?
        val deleted = values[8] as Boolean

        val actions = entity?.let { QuickActionExtractor.extract(it.ocrText) }.orEmpty()
        val checklist = entity?.let { ChecklistExtractor.extract(it) }.orEmpty()
        val classification = entity?.let {
            SensitiveContentClassifier.evaluate(it.ocrText, it.displayName, it.aiSummary)
        }
        val sensitive = entity != null && (entity.isSensitive || classification?.isSensitive == true)

        DetailUiState(
            screenshot = entity,
            quickActions = actions,
            barcodePass = pass,
            checklistItems = checklist,
            isSensitiveDetected = sensitive,
            sensitiveReason = classification?.reason ?: if (sensitive) "Sensitive content detected" else null,
            lockboxAutoPromptEnabled = settings.lockboxAutoPromptEnabled,
            isReanalyzing = reanalyzing,
            isLockboxBusy = lockboxBusy,
            modelStatus = modelStatus,
            askMessages = askPair.first,
            isAskingAi = askPair.second,
            snackbarMessage = message,
            isDeleted = deleted
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DetailUiState()
    )

    fun askQuestion(rawQuestion: String) {
        val question = rawQuestion.trim()
        val entity = uiState.value.screenshot ?: return
        if (question.isEmpty() || isAskingAi.value) return

        val previousMessages = askMessages.value
        val recentTurns = buildList {
            var i = 0
            while (i + 1 < previousMessages.size) {
                val first = previousMessages[i]
                val second = previousMessages[i + 1]
                if (first.isUser && !second.isUser) {
                    add(first.text to second.text)
                    i += 2
                } else {
                    i += 1
                }
            }
        }

        val userMsg = AskImageMessage(isUser = true, text = question)
        askMessages.value = previousMessages + userMsg
        isAskingAi.value = true

        viewModelScope.launch {
            try {
                val result = repository.askAboutMedia(
                    entity = entity,
                    question = question,
                    recentTurns = recentTurns
                )
                result.fold(
                    onSuccess = { answer ->
                        askMessages.value = askMessages.value + AskImageMessage(
                            isUser = false,
                            text = answer
                        )
                    },
                    onFailure = { err ->
                        val errorText = err.message ?: "Could not generate an answer on-device."
                        askMessages.value = askMessages.value + AskImageMessage(
                            isUser = false,
                            text = "Sorry, I couldn't answer that: $errorText"
                        )
                        snackbarMessage.value = errorText
                    }
                )
            } finally {
                isAskingAi.value = false
            }
        }
    }

    fun clearAskChat() {
        if (!isAskingAi.value) {
            askMessages.value = emptyList()
        }
    }

    fun toggleChecklistItem(index: Int) {
        val current = uiState.value.screenshot ?: return
        val nextSet = current.checkedIndexSet.toMutableSet().apply {
            if (!add(index)) remove(index)
        }
        viewModelScope.launch {
            repository.updateCheckedLines(screenshotId, nextSet)
        }
    }

    fun resetChecklist() {
        viewModelScope.launch {
            repository.updateCheckedLines(screenshotId, emptySet())
            snackbarMessage.value = "Checklist reset"
        }
    }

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

    fun setSelfDestructPreset(preset: SelfDestructPreset) {
        viewModelScope.launch {
            repository.setSelfDestructPreset(screenshotId, preset)
            snackbarMessage.value = when (preset) {
                SelfDestructPreset.NEVER -> "Marked as Permanent (no self-destruct)"
                else -> "Self-destruct timer set to ${preset.label}"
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

    fun moveToLockbox(
        onNeedsPublicDeletePrompt: (IntentSender) -> Unit,
        onMovedWithoutPrompt: (Boolean) -> Unit
    ) {
        if (isLockboxBusy.value) return
        viewModelScope.launch {
            isLockboxBusy.value = true
            try {
                val result = repository.moveToLockbox(screenshotId)
                result.fold(
                    onSuccess = { moveResult ->
                        if (moveResult.publicDeleteIntentSender != null) {
                            onNeedsPublicDeletePrompt(moveResult.publicDeleteIntentSender)
                        } else {
                            onMovedWithoutPrompt(moveResult.deletedPublicCopyLegacy)
                        }
                    },
                    onFailure = { err ->
                        snackbarMessage.value = "Failed to move to Lockbox: ${err.message ?: "error"}"
                    }
                )
            } finally {
                isLockboxBusy.value = false
            }
        }
    }

    fun exportFromLockboxToGallery() {
        if (isLockboxBusy.value) return
        viewModelScope.launch {
            isLockboxBusy.value = true
            try {
                val result = repository.exportFromLockboxToGallery(screenshotId)
                snackbarMessage.value = result.fold(
                    onSuccess = { "Exported back to gallery and unlocked" },
                    onFailure = { err -> err.message ?: "Failed to export to gallery" }
                )
            } finally {
                isLockboxBusy.value = false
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

    fun releaseAiEngineOnExit() {
        repository.releaseAiEngineAsync()
    }

    override fun onCleared() {
        super.onCleared()
        repository.releaseAiEngineAsync()
        barcodePass.value?.croppedBitmap?.let { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    class Factory(
        private val appContext: Context,
        private val screenshotId: Long,
        private val repository: ScreenshotRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DetailViewModel(appContext, screenshotId, repository) as T
        }
    }
}
