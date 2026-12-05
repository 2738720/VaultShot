package com.vaultshot.app.ui.viewmodel

import android.content.Context
import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.preferences.VaultSettingsState
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.spacesaver.SpaceSaverBatchProgress
import com.vaultshot.app.domain.spacesaver.SpaceSaverCandidate
import com.vaultshot.app.domain.spacesaver.SpaceSaverCatalog
import com.vaultshot.app.domain.spacesaver.SpaceSaverCompressor
import com.vaultshot.app.domain.spacesaver.SpaceSaverFilter
import com.vaultshot.app.domain.spacesaver.SpaceSaverItemOutcome
import com.vaultshot.app.ui.util.DateFormatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SpaceSaverUiState(
    val isScanning: Boolean = true,
    val allCandidates: List<SpaceSaverCandidate> = emptyList(),
    val filteredCandidates: List<SpaceSaverCandidate> = emptyList(),
    val selectedFilter: SpaceSaverFilter = SpaceSaverFilter.ALL,
    val selectedIds: Set<Long> = emptySet(),
    val photoCandidateCount: Int = 0,
    val videoCandidateCount: Int = 0,
    val totalEstimatedSavingsBytes: Long = 0L,
    val selectedCount: Int = 0,
    val selectedEstimatedSavingsBytes: Long = 0L,
    val progress: SpaceSaverBatchProgress = SpaceSaverBatchProgress(),
    val sessionCompressedCount: Int = 0,
    val sessionSkippedCount: Int = 0,
    val sessionFailedCount: Int = 0,
    val sessionSavedBytes: Long = 0L,
    val snackbarMessage: String? = null
)

class SpaceSaverViewModel(
    appContext: Context,
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val compressor = SpaceSaverCompressor(appContext.applicationContext, repository)

    private val isScanning = MutableStateFlow(true)
    private val selectedFilter = MutableStateFlow(SpaceSaverFilter.ALL)
    private val selectedIds = MutableStateFlow<Set<Long>>(emptySet())
    private val progress = MutableStateFlow(SpaceSaverBatchProgress())
    private val sessionStats = MutableStateFlow(SessionStats())
    private val snackbarMessage = MutableStateFlow<String?>(null)

    private val itemConsentChannel = Channel<IntentSender>(Channel.BUFFERED)
    val itemConsentEvents: Flow<IntentSender> = itemConsentChannel.receiveAsFlow()

    private var hasUserEditedSelection = false
    private var initialScanFinished = false
    private var pendingBatchCandidates: List<SpaceSaverCandidate> = emptyList()
    private var pendingItemConsentDeferred: CompletableDeferred<Boolean>? = null
    private var compressionJob: Job? = null

    private data class SessionStats(
        val compressedCount: Int = 0,
        val skippedCount: Int = 0,
        val failedCount: Int = 0,
        val savedBytes: Long = 0L
    )

    private val candidatesFlow = combine(
        repository.nonLockedMedia,
        repository.settings
    ) { media: List<ScreenshotEntity>, settings: VaultSettingsState ->
        SpaceSaverCatalog.buildCandidates(
            nonLockedItems = media,
            optimizedSignatures = settings.spaceSaverOptimizedSignatures
        )
    }

    init {
        viewModelScope.launch {
            try {
                val allNonLocked = repository.getNonLockedMediaOnce()
                val needSize = allNonLocked.filter { it.fileSizeBytes <= 0L }
                if (needSize.isNotEmpty()) {
                    repository.backfillMissingFileSizes(needSize)
                }
            } finally {
                initialScanFinished = true
                isScanning.value = false
            }
        }

        viewModelScope.launch {
            candidatesFlow.collect { candidates ->
                val validIds = candidates.map { it.id }.toSet()
                val currentSelection = selectedIds.value
                selectedIds.value = if (!hasUserEditedSelection && (!initialScanFinished || currentSelection.isEmpty())) {
                    validIds
                } else {
                    currentSelection.intersect(validIds)
                }
            }
        }
    }

    private data class CoreBundle(
        val isScanning: Boolean,
        val candidates: List<SpaceSaverCandidate>,
        val filter: SpaceSaverFilter,
        val selectedIds: Set<Long>,
        val progress: SpaceSaverBatchProgress
    )

    private val coreBundleFlow = combine(
        isScanning,
        candidatesFlow,
        selectedFilter,
        selectedIds,
        progress
    ) { scanning, candidates, filter, selected, batchProgress ->
        CoreBundle(
            isScanning = scanning,
            candidates = candidates,
            filter = filter,
            selectedIds = selected,
            progress = batchProgress
        )
    }

    val uiState: StateFlow<SpaceSaverUiState> = combine(
        coreBundleFlow,
        sessionStats,
        snackbarMessage
    ) { core, stats, message ->
        val filtered = when (core.filter) {
            SpaceSaverFilter.ALL -> core.candidates
            SpaceSaverFilter.PHOTOS -> core.candidates.filter { !it.isVideo }
            SpaceSaverFilter.VIDEOS -> core.candidates.filter { it.isVideo }
        }
        val selectedCandidates = core.candidates.filter { it.id in core.selectedIds }
        val photoCount = core.candidates.count { !it.isVideo }
        val videoCount = core.candidates.count { it.isVideo }

        SpaceSaverUiState(
            isScanning = core.isScanning,
            allCandidates = core.candidates,
            filteredCandidates = filtered,
            selectedFilter = core.filter,
            selectedIds = core.selectedIds,
            photoCandidateCount = photoCount,
            videoCandidateCount = videoCount,
            totalEstimatedSavingsBytes = core.candidates.sumOf { it.estimatedSavingsBytes },
            selectedCount = selectedCandidates.size,
            selectedEstimatedSavingsBytes = selectedCandidates.sumOf { it.estimatedSavingsBytes },
            progress = core.progress,
            sessionCompressedCount = stats.compressedCount,
            sessionSkippedCount = stats.skippedCount,
            sessionFailedCount = stats.failedCount,
            sessionSavedBytes = stats.savedBytes,
            snackbarMessage = message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SpaceSaverUiState()
    )

    fun setFilter(filter: SpaceSaverFilter) {
        selectedFilter.value = filter
    }

    fun toggleCandidateSelection(id: Long) {
        if (progress.value.isRunning) return
        hasUserEditedSelection = true
        val current = selectedIds.value.toMutableSet()
        if (!current.add(id)) {
            current.remove(id)
        }
        selectedIds.value = current
    }

    fun toggleSelectAllVisible() {
        if (progress.value.isRunning) return
        hasUserEditedSelection = true
        val visibleIds = uiState.value.filteredCandidates.map { it.id }.toSet()
        if (visibleIds.isEmpty()) return
        val current = selectedIds.value
        val allVisibleSelected = visibleIds.all { it in current }
        selectedIds.value = if (allVisibleSelected) {
            current - visibleIds
        } else {
            current + visibleIds
        }
    }

    fun clearSelection() {
        if (progress.value.isRunning) return
        hasUserEditedSelection = true
        selectedIds.value = emptySet()
    }

    fun rescanCandidates() {
        if (progress.value.isRunning) return
        viewModelScope.launch {
            isScanning.value = true
            try {
                val allNonLocked = repository.getNonLockedMediaOnce()
                val needSize = allNonLocked.filter { it.fileSizeBytes <= 0L }
                if (needSize.isNotEmpty()) {
                    repository.backfillMissingFileSizes(needSize)
                }
            } finally {
                isScanning.value = false
            }
        }
    }

    fun requestCompressSelected(onNeedsBatchWriteConsent: (IntentSender) -> Unit) {
        if (progress.value.isRunning) return
        val state = uiState.value
        val targets = state.allCandidates.filter { it.id in state.selectedIds }
        if (targets.isEmpty()) {
            snackbarMessage.value = "Select at least one photo or video to compress"
            return
        }

        val consentSender = compressor.createBatchWriteConsentSender(targets)
        if (consentSender != null) {
            pendingBatchCandidates = targets
            onNeedsBatchWriteConsent(consentSender)
        } else {
            startBatchCompression(targets)
        }
    }

    fun onBatchWriteConsentResult(granted: Boolean) {
        val pending = pendingBatchCandidates
        pendingBatchCandidates = emptyList()
        if (pending.isEmpty()) return
        if (granted) {
            startBatchCompression(pending)
        } else {
            snackbarMessage.value = "Storage permission is required to replace original files"
        }
    }

    fun onItemWriteConsentResult(granted: Boolean) {
        pendingItemConsentDeferred?.complete(granted)
        pendingItemConsentDeferred = null
    }

    private fun startBatchCompression(targets: List<SpaceSaverCandidate>) {
        if (progress.value.isRunning || targets.isEmpty()) return

        compressionJob?.cancel()
        compressionJob = viewModelScope.launch {
            var compressedCount = 0
            var skippedCount = 0
            var failedCount = 0
            var savedBytesSoFar = 0L

            try {
                for ((index, candidate) in targets.withIndex()) {
                    progress.value = SpaceSaverBatchProgress(
                        isRunning = true,
                        currentIndex = index + 1,
                        totalCount = targets.size,
                        currentItemName = candidate.entity.displayName,
                        currentItemPercent = if (candidate.isVideo) 0 else 25,
                        savedBytesSoFar = savedBytesSoFar,
                        compressedCount = compressedCount,
                        skippedCount = skippedCount,
                        failedCount = failedCount
                    )

                    var outcome = compressor.compressCandidate(candidate) { itemPercent ->
                        val current = progress.value
                        if (current.isRunning && current.currentIndex == index + 1) {
                            progress.value = current.copy(currentItemPercent = itemPercent)
                        }
                    }

                    if (outcome is SpaceSaverItemOutcome.NeedsConsent) {
                        val deferred = CompletableDeferred<Boolean>()
                        pendingItemConsentDeferred = deferred
                        itemConsentChannel.send(outcome.intentSender)
                        val granted = deferred.await()
                        if (granted) {
                            outcome = compressor.compressCandidate(candidate) { itemPercent ->
                                val current = progress.value
                                if (current.isRunning && current.currentIndex == index + 1) {
                                    progress.value = current.copy(currentItemPercent = itemPercent)
                                }
                            }
                        } else {
                            outcome = SpaceSaverItemOutcome.SkippedNotSmaller(
                                itemId = candidate.id,
                                reason = "Write consent declined"
                            )
                        }
                    }

                    when (outcome) {
                        is SpaceSaverItemOutcome.Compressed -> {
                            compressedCount += 1
                            savedBytesSoFar += outcome.savedBytes
                            repository.markSpaceSaverOptimized(SpaceSaverCatalog.signatureFor(candidate.entity))
                            repository.markSpaceSaverOptimized("${candidate.id}:${outcome.newSizeBytes}")
                        }

                        is SpaceSaverItemOutcome.SkippedNotSmaller -> {
                            skippedCount += 1
                            repository.markSpaceSaverOptimized(SpaceSaverCatalog.signatureFor(candidate.entity))
                        }

                        is SpaceSaverItemOutcome.Failed -> {
                            failedCount += 1
                        }

                        is SpaceSaverItemOutcome.NeedsConsent -> {
                            failedCount += 1
                        }
                    }

                    progress.value = SpaceSaverBatchProgress(
                        isRunning = true,
                        currentIndex = index + 1,
                        totalCount = targets.size,
                        currentItemName = candidate.entity.displayName,
                        currentItemPercent = 100,
                        savedBytesSoFar = savedBytesSoFar,
                        compressedCount = compressedCount,
                        skippedCount = skippedCount,
                        failedCount = failedCount
                    )
                }

                val prevStats = sessionStats.value
                sessionStats.value = SessionStats(
                    compressedCount = prevStats.compressedCount + compressedCount,
                    skippedCount = prevStats.skippedCount + skippedCount,
                    failedCount = prevStats.failedCount + failedCount,
                    savedBytes = prevStats.savedBytes + savedBytesSoFar
                )

                snackbarMessage.value = when {
                    compressedCount > 0 ->
                        "Saved ${DateFormatters.formatStorageMb(savedBytesSoFar)} across $compressedCount item${if (compressedCount == 1) "" else "s"}"
                    skippedCount > 0 ->
                        "Skipped $skippedCount item${if (skippedCount == 1) "" else "s"} already at optimal size"
                    else ->
                        "Could not compress selected items"
                }
            } catch (_: CancellationException) {
                val prevStats = sessionStats.value
                if (compressedCount > 0 || skippedCount > 0) {
                    sessionStats.value = SessionStats(
                        compressedCount = prevStats.compressedCount + compressedCount,
                        skippedCount = prevStats.skippedCount + skippedCount,
                        failedCount = prevStats.failedCount + failedCount,
                        savedBytes = prevStats.savedBytes + savedBytesSoFar
                    )
                }
                snackbarMessage.value = if (savedBytesSoFar > 0L) {
                    "Cancelled • Saved ${DateFormatters.formatStorageMb(savedBytesSoFar)} before stopping"
                } else {
                    "Space Saver cancelled"
                }
            } finally {
                pendingItemConsentDeferred?.cancel()
                pendingItemConsentDeferred = null
                compressor.cleanupTempCache()
                progress.value = SpaceSaverBatchProgress(isRunning = false)
                compressionJob = null
            }
        }
    }

    fun cancelCompression() {
        compressionJob?.cancel()
        compressor.cleanupTempCache()
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    override fun onCleared() {
        compressionJob?.cancel()
        compressor.cleanupTempCache()
        super.onCleared()
    }

    class Factory(
        private val appContext: Context,
        private val repository: ScreenshotRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SpaceSaverViewModel(appContext, repository) as T
        }
    }
}
