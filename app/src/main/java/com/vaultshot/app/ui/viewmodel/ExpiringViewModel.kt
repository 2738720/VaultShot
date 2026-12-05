package com.vaultshot.app.ui.viewmodel

import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.preferences.ExpiredHandlingMode
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.cleanup.DuplicateGroupFinder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ExpiringUiState(
    val upcomingItems: List<ScreenshotEntity> = emptyList(),
    val expiredItems: List<ScreenshotEntity> = emptyList(),
    val cleanupReadyCount: Int = 0,
    val cleanupReadyBytes: Long = 0L,
    val cleanupScheduledCount: Int = 0,
    val cleanupScheduledBytes: Long = 0L,
    val duplicateGroupCount: Int = 0,
    val duplicateExtraCount: Int = 0,
    val duplicateReclaimableBytes: Long = 0L,
    val isScanningDuplicates: Boolean = false,
    val defaultLeadHours: Int = 24,
    val expiredHandlingMode: ExpiredHandlingMode = ExpiredHandlingMode.KEEP,
    val snackbarMessage: String? = null
) {
    val totalCleanupCandidateCount: Int
        get() = cleanupReadyCount + cleanupScheduledCount

    val totalCleanupCandidateBytes: Long
        get() = cleanupReadyBytes + cleanupScheduledBytes
}

class ExpiringViewModel(
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val snackbarMessage = MutableStateFlow<String?>(null)
    private val isScanningDuplicates = MutableStateFlow(false)
    private val exactContentHashes = MutableStateFlow<Map<Long, String>>(emptyMap())
    private val attemptedHashIds = mutableSetOf<Long>()
    private val attemptedSizeIds = mutableSetOf<Long>()
    private var pendingTrashIds: List<Long> = emptyList()

    init {
        viewModelScope.launch {
            repository.pruneFalseHeuristicDeadlines()
            repository.healDeadlinesAndSelfDestructTimers()
        }
        viewModelScope.launch {
            repository.cleanupCandidates.collect { candidates ->
                val needSize = candidates.filter { it.fileSizeBytes <= 0L && it.id !in attemptedSizeIds }
                if (needSize.isNotEmpty()) {
                    attemptedSizeIds.addAll(needSize.map { it.id })
                    repository.backfillMissingFileSizes(needSize)
                }
            }
        }
        viewModelScope.launch {
            repository.activeScreenshots.collect { items ->
                val needHash = items.filter { it.perceptualHash == null && it.id !in attemptedHashIds }
                if (needHash.isNotEmpty()) {
                    attemptedHashIds.addAll(needHash.map { it.id })
                    isScanningDuplicates.value = true
                    try {
                        repository.backfillMissingPerceptualHashes(needHash)
                    } finally {
                        isScanningDuplicates.value = false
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

    val uiState: StateFlow<ExpiringUiState> = combine(
        repository.expiringScreenshots,
        repository.cleanupCandidates,
        repository.activeScreenshots,
        repository.settings,
        isScanningDuplicates,
        exactContentHashes,
        snackbarMessage
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val expiring = values[0] as List<ScreenshotEntity>
        @Suppress("UNCHECKED_CAST")
        val cleanupCandidates = values[1] as List<ScreenshotEntity>
        @Suppress("UNCHECKED_CAST")
        val activeItems = values[2] as List<ScreenshotEntity>
        val settings = values[3] as com.vaultshot.app.data.preferences.VaultSettingsState
        val scanningDups = values[4] as Boolean
        @Suppress("UNCHECKED_CAST")
        val exactHashes = values[5] as Map<Long, String>
        val message = values[6] as String?

        val now = System.currentTimeMillis()
        val upcoming = expiring
            .filter { (it.expirationDateMillis ?: 0L) >= now }
            .sortedBy { it.expirationDateMillis }
        val expired = expiring
            .filter { (it.expirationDateMillis ?: Long.MAX_VALUE) < now }
            .sortedByDescending { it.expirationDateMillis }

        val readyForCleanup = cleanupCandidates.filter { it.isReadyForCleanup(now) }
        val scheduledTemporary = cleanupCandidates.filter { !it.isReadyForCleanup(now) }

        val duplicateGroups = DuplicateGroupFinder.findGroups(
            items = activeItems,
            exactContentHashes = exactHashes
        )
        val duplicateExtras = duplicateGroups.sumOf { it.duplicateItems.size }
        val duplicateBytes = duplicateGroups.sumOf { it.reclaimableBytes }

        ExpiringUiState(
            upcomingItems = upcoming,
            expiredItems = expired,
            cleanupReadyCount = readyForCleanup.size,
            cleanupReadyBytes = readyForCleanup.sumOf { it.fileSizeBytes.coerceAtLeast(0L) },
            cleanupScheduledCount = scheduledTemporary.size,
            cleanupScheduledBytes = scheduledTemporary.sumOf { it.fileSizeBytes.coerceAtLeast(0L) },
            duplicateGroupCount = duplicateGroups.size,
            duplicateExtraCount = duplicateExtras,
            duplicateReclaimableBytes = duplicateBytes,
            isScanningDuplicates = scanningDups,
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

    fun deleteItem(
        item: ScreenshotEntity,
        onLaunchIntentSender: (IntentSender) -> Unit
    ) {
        trashItems(listOf(item), onLaunchIntentSender)
    }

    fun archiveAllExpired() {
        viewModelScope.launch {
            repository.archiveAllExpired()
            snackbarMessage.value = "Archived all expired screenshots"
        }
    }

    fun deleteAllExpired(onLaunchIntentSender: (IntentSender) -> Unit) {
        trashItems(uiState.value.expiredItems, onLaunchIntentSender)
    }

    private fun trashItems(
        items: List<ScreenshotEntity>,
        onLaunchIntentSender: (IntentSender) -> Unit
    ) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            try {
                val prep = repository.prepareBatchTrash(items)
                val immediateIds = (prep.legacyDeletedIds + prep.alreadyMissingIds).distinct()
                if (immediateIds.isNotEmpty()) {
                    repository.finalizeBatchTrash(immediateIds)
                }
                if (prep.intentSender != null && prep.pendingConfirmationIds.isNotEmpty()) {
                    pendingTrashIds = prep.pendingConfirmationIds
                    onLaunchIntentSender(prep.intentSender)
                } else if (immediateIds.isNotEmpty()) {
                    snackbarMessage.value =
                        "Moved ${immediateIds.size} item${if (immediateIds.size == 1) "" else "s"} to Trash"
                }
            } catch (e: Exception) {
                snackbarMessage.value = "Could not move to Trash: ${e.message ?: "error"}"
            }
        }
    }

    fun onTrashConfirmationResult(confirmed: Boolean) {
        val ids = pendingTrashIds
        pendingTrashIds = emptyList()
        viewModelScope.launch {
            if (confirmed && ids.isNotEmpty()) {
                repository.finalizeBatchTrash(ids)
                snackbarMessage.value =
                    "Moved ${ids.size} item${if (ids.size == 1) "" else "s"} to Trash"
            } else if (!confirmed) {
                snackbarMessage.value = "Move to Trash cancelled"
            }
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
