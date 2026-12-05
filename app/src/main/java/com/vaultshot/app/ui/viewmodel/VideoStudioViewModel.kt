package com.vaultshot.app.ui.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.video.VideoAspectRatio
import com.vaultshot.app.domain.video.VideoAudioMixState
import com.vaultshot.app.domain.video.VideoEditConfig
import com.vaultshot.app.domain.video.VideoExportResolution
import com.vaultshot.app.domain.video.VideoFilterPreset
import com.vaultshot.app.domain.video.VideoStudioExporter
import com.vaultshot.app.domain.video.VideoStudioToolTab
import com.vaultshot.app.domain.video.VideoTextOverlayItem
import com.vaultshot.app.domain.video.VideoTimelineClip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class VideoStudioUiState(
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val sourceDisplayName: String = "",
    val activeTab: VideoStudioToolTab = VideoStudioToolTab.TRIM_CLIPS,
    val config: VideoEditConfig = VideoEditConfig(),
    val activeClipFilmstrip: List<Bitmap> = emptyList(),
    val selectedTextOverlayId: Long? = null,
    val isExporting: Boolean = false,
    val exportProgress: Int = 0,
    val exportStatusLabel: String = "",
    val snackbarMessage: String? = null
)

class VideoStudioViewModel(
    private val appContext: Context,
    private val screenshotId: Long,
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(VideoStudioUiState())
    val uiState: StateFlow<VideoStudioUiState> = _uiState.asStateFlow()

    private val exporter = VideoStudioExporter(appContext, viewModelScope)
    private var sourceEntity: ScreenshotEntity? = null
    private var nextClipId: Long = 1L
    private var nextOverlayId: Long = 1L
    private var filmstripJob: Job? = null

    init {
        loadInitialVideo()
    }

    private fun loadInitialVideo() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, loadError = null) }
            val item = repository.observeById(screenshotId).firstOrNull()
            if (item == null) {
                _uiState.update { it.copy(isLoading = false, loadError = "Video could not be found.") }
                return@launch
            }
            sourceEntity = item

            val detectedDuration = withContext(Dispatchers.IO) {
                probeVideoDurationMs(item.effectiveMediaUri, item.durationMillis ?: 0L)
            }.coerceAtLeast(1_000L)

            val initialClip = VideoTimelineClip(
                id = nextClipId++,
                uri = item.effectiveMediaUri,
                displayName = item.displayName,
                isImage = false,
                sourceDurationMs = detectedDuration,
                trimStartMs = 0L,
                trimEndMs = detectedDuration
            )

            _uiState.update {
                it.copy(
                    isLoading = false,
                    sourceDisplayName = item.displayName,
                    config = VideoEditConfig(
                        clips = listOf(initialClip),
                        selectedClipId = initialClip.id
                    )
                )
            }
            refreshFilmstripForClip(initialClip)
        }
    }

    fun selectTab(tab: VideoStudioToolTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    // =========================================================================
    // MULTI-CLIP TIMELINE, TRIM, SPLIT, REORDER & APPEND
    // =========================================================================

    fun selectClip(clipId: Long) {
        val target = _uiState.value.config.clips.firstOrNull { it.id == clipId } ?: return
        if (_uiState.value.config.selectedClipId == clipId) return
        _uiState.update { it.copy(config = it.config.copy(selectedClipId = clipId)) }
        refreshFilmstripForClip(target)
    }

    fun updateActiveClipTrim(startMs: Long, endMs: Long) {
        val active = _uiState.value.config.activeClip ?: return
        val maxDur = active.sourceDurationMs.coerceAtLeast(VideoTimelineClip.MIN_CLIP_DURATION_MS)
        val safeStart = startMs.coerceIn(0L, (maxDur - VideoTimelineClip.MIN_CLIP_DURATION_MS).coerceAtLeast(0L))
        val safeEnd = endMs.coerceIn(safeStart + VideoTimelineClip.MIN_CLIP_DURATION_MS, maxDur)

        val updatedClips = _uiState.value.config.clips.map { clip ->
            if (clip.id == active.id) {
                clip.copy(trimStartMs = safeStart, trimEndMs = safeEnd)
            } else {
                clip
            }
        }
        _uiState.update { it.copy(config = it.config.copy(clips = updatedClips)) }
    }

    fun splitActiveClipAt(positionMsInSource: Long) {
        val config = _uiState.value.config
        val active = config.activeClip ?: return
        if (active.isImage) {
            _uiState.update { it.copy(snackbarMessage = "Photo clips can be trimmed or duplicated, not split") }
            return
        }
        val minSeg = VideoTimelineClip.MIN_CLIP_DURATION_MS
        if (positionMsInSource <= active.trimStartMs + minSeg ||
            positionMsInSource >= active.trimEndMs - minSeg
        ) {
            _uiState.update {
                it.copy(snackbarMessage = "Move the playhead away from clip edges before splitting")
            }
            return
        }

        val firstHalf = active.copy(trimEndMs = positionMsInSource)
        val secondHalf = active.copy(
            id = nextClipId++,
            trimStartMs = positionMsInSource,
            trimEndMs = active.trimEndMs
        )

        val idx = config.clips.indexOfFirst { it.id == active.id }
        if (idx < 0) return

        val updated = config.clips.toMutableList().apply {
            set(idx, firstHalf)
            add(idx + 1, secondHalf)
        }
        _uiState.update {
            it.copy(
                config = config.copy(clips = updated, selectedClipId = secondHalf.id),
                snackbarMessage = "Clip split into 2 segments"
            )
        }
        refreshFilmstripForClip(secondHalf)
    }

    fun deleteClip(clipId: Long) {
        val config = _uiState.value.config
        if (config.clips.size <= 1) {
            _uiState.update { it.copy(snackbarMessage = "Timeline needs at least one clip") }
            return
        }
        val idx = config.clips.indexOfFirst { it.id == clipId }
        if (idx < 0) return
        val remaining = config.clips.filterNot { it.id == clipId }
        val nextSelected = remaining.getOrNull(idx.coerceAtMost(remaining.lastIndex)) ?: remaining.first()
        _uiState.update {
            it.copy(
                config = config.copy(clips = remaining, selectedClipId = nextSelected.id),
                snackbarMessage = "Segment removed from timeline"
            )
        }
        refreshFilmstripForClip(nextSelected)
    }

    fun moveClipLeft(clipId: Long) {
        val config = _uiState.value.config
        val idx = config.clips.indexOfFirst { it.id == clipId }
        if (idx <= 0) return
        val updated = config.clips.toMutableList()
        val item = updated.removeAt(idx)
        updated.add(idx - 1, item)
        _uiState.update { it.copy(config = config.copy(clips = updated)) }
    }

    fun moveClipRight(clipId: Long) {
        val config = _uiState.value.config
        val idx = config.clips.indexOfFirst { it.id == clipId }
        if (idx < 0 || idx >= config.clips.lastIndex) return
        val updated = config.clips.toMutableList()
        val item = updated.removeAt(idx)
        updated.add(idx + 1, item)
        _uiState.update { it.copy(config = config.copy(clips = updated)) }
    }

    fun appendClipFromUri(uri: Uri) {
        viewModelScope.launch {
            val mime = withContext(Dispatchers.IO) {
                runCatching { appContext.contentResolver.getType(uri) }.getOrNull().orEmpty()
            }
            val displayName = withContext(Dispatchers.IO) {
                resolveDisplayName(uri)
            } ?: "Clip ${nextClipId}"
            val isImage = mime.startsWith("image/", ignoreCase = true) ||
                (!mime.startsWith("video/", ignoreCase = true) &&
                    displayName.lowercase().let {
                        it.endsWith(".jpg") || it.endsWith(".jpeg") ||
                            it.endsWith(".png") || it.endsWith(".webp")
                    })

            val durationMs = if (isImage) {
                VideoTimelineClip.DEFAULT_IMAGE_CLIP_DURATION_MS
            } else {
                withContext(Dispatchers.IO) {
                    probeVideoDurationMs(uri.toString(), 5_000L)
                }.coerceAtLeast(1_000L)
            }

            val newClip = VideoTimelineClip(
                id = nextClipId++,
                uri = uri.toString(),
                displayName = displayName,
                isImage = isImage,
                sourceDurationMs = durationMs,
                trimStartMs = 0L,
                trimEndMs = durationMs
            )

            _uiState.update {
                it.copy(
                    config = it.config.copy(
                        clips = it.config.clips + newClip,
                        selectedClipId = newClip.id
                    ),
                    snackbarMessage = "Added ${if (isImage) "photo" else "video"} clip to timeline"
                )
            }
            refreshFilmstripForClip(newClip)
        }
    }

    // =========================================================================
    // AUDIO MIXING
    // =========================================================================

    fun toggleOriginalMute() {
        _uiState.update {
            val mix = it.config.audioMix
            it.copy(config = it.config.copy(audioMix = mix.copy(isOriginalMuted = !mix.isOriginalMuted)))
        }
    }

    fun setOriginalVolume(volume: Float) {
        _uiState.update {
            val mix = it.config.audioMix
            it.copy(
                config = it.config.copy(
                    audioMix = mix.copy(
                        originalVolume = volume.coerceIn(0f, 1.2f),
                        isOriginalMuted = volume <= 0.01f
                    )
                )
            )
        }
    }

    fun setBackgroundMusic(uri: Uri) {
        viewModelScope.launch {
            val name = withContext(Dispatchers.IO) { resolveDisplayName(uri) } ?: "Background Music"
            _uiState.update {
                val mix = it.config.audioMix
                it.copy(
                    config = it.config.copy(
                        audioMix = mix.copy(
                            backgroundMusicUri = uri.toString(),
                            backgroundMusicName = name
                        )
                    ),
                    snackbarMessage = "Added music: $name"
                )
            }
        }
    }

    fun clearBackgroundMusic() {
        _uiState.update {
            val mix = it.config.audioMix
            it.copy(
                config = it.config.copy(
                    audioMix = mix.copy(
                        backgroundMusicUri = null,
                        backgroundMusicName = null
                    )
                )
            )
        }
    }

    fun setMusicVolume(volume: Float) {
        _uiState.update {
            val mix = it.config.audioMix
            it.copy(config = it.config.copy(audioMix = mix.copy(musicVolume = volume.coerceIn(0f, 1.2f))))
        }
    }

    // =========================================================================
    // FRAMING, ROTATE 90° & DRAGGABLE TEXT OVERLAYS
    // =========================================================================

    fun selectAspectRatio(ratio: VideoAspectRatio) {
        _uiState.update { it.copy(config = it.config.copy(aspectRatio = ratio)) }
    }

    fun rotate90() {
        _uiState.update {
            val next = (it.config.rotation90Steps + 1) % 4
            it.copy(config = it.config.copy(rotation90Steps = next))
        }
    }

    fun addTextOverlay(text: String, colorArgb: Int, hasPill: Boolean, bgColorArgb: Int) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val id = nextOverlayId++
        val item = VideoTextOverlayItem(
            id = id,
            text = clean,
            colorArgb = colorArgb,
            hasBackgroundPill = hasPill,
            bgColorArgb = bgColorArgb
        )
        _uiState.update {
            it.copy(
                selectedTextOverlayId = id,
                config = it.config.copy(textOverlays = it.config.textOverlays + item)
            )
        }
    }

    fun updateTextOverlay(id: Long, text: String, colorArgb: Int, hasPill: Boolean, bgColorArgb: Int) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            deleteTextOverlay(id)
            return
        }
        _uiState.update { state ->
            val updated = state.config.textOverlays.map {
                if (it.id == id) {
                    it.copy(
                        text = clean,
                        colorArgb = colorArgb,
                        hasBackgroundPill = hasPill,
                        bgColorArgb = bgColorArgb
                    )
                } else {
                    it
                }
            }
            state.copy(config = state.config.copy(textOverlays = updated))
        }
    }

    fun transformTextOverlay(id: Long, dxNorm: Float, dyNorm: Float, zoomFactor: Float) {
        _uiState.update { state ->
            val updated = state.config.textOverlays.map { layer ->
                if (layer.id == id) {
                    layer.copy(
                        xNorm = (layer.xNorm + dxNorm).coerceIn(0.08f, 0.92f),
                        yNorm = (layer.yNorm + dyNorm).coerceIn(0.08f, 0.92f),
                        scale = (layer.scale * zoomFactor).coerceIn(0.55f, 2.5f)
                    )
                } else {
                    layer
                }
            }
            state.copy(
                selectedTextOverlayId = id,
                config = state.config.copy(textOverlays = updated)
            )
        }
    }

    fun selectTextOverlay(id: Long?) {
        _uiState.update { it.copy(selectedTextOverlayId = id) }
    }

    fun deleteTextOverlay(id: Long) {
        _uiState.update { state ->
            state.copy(
                selectedTextOverlayId = if (state.selectedTextOverlayId == id) null else state.selectedTextOverlayId,
                config = state.config.copy(textOverlays = state.config.textOverlays.filterNot { it.id == id })
            )
        }
    }

    // =========================================================================
    // SPEED & COLOR FILTERS
    // =========================================================================

    fun setPlaybackSpeed(speed: Float) {
        _uiState.update { it.copy(config = it.config.copy(playbackSpeed = speed.coerceIn(0.5f, 2.0f))) }
    }

    fun selectFilterPreset(preset: VideoFilterPreset) {
        _uiState.update { it.copy(config = it.config.copy(filterPreset = preset)) }
    }

    // =========================================================================
    // HARDWARE-ACCELERATED MEDIA3 TRANSFORMER EXPORT
    // =========================================================================

    fun startExport(
        resolution: VideoExportResolution,
        onExportedAndIndexed: (Long?) -> Unit
    ) {
        val state = _uiState.value
        if (state.isExporting || state.config.clips.isEmpty()) return

        _uiState.update {
            it.copy(
                isExporting = true,
                exportProgress = 0,
                exportStatusLabel = "Encoding ${resolution.label} MP4 on-device…"
            )
        }

        exporter.startExport(
            config = state.config,
            resolution = resolution,
            originalDisplayName = state.sourceDisplayName,
            onProgress = { pct ->
                _uiState.update {
                    it.copy(
                        exportProgress = pct,
                        exportStatusLabel = if (pct >= 100) {
                            "Saving to Movies/VaultShot & indexing…"
                        } else {
                            "Encoding ${resolution.label} MP4… $pct%"
                        }
                    )
                }
            },
            onComplete = { result ->
                result.fold(
                    onSuccess = { savedVideo ->
                        viewModelScope.launch {
                            val indexedId = repository.indexEditedVideoCopy(
                                savedUri = savedVideo.uri,
                                displayName = savedVideo.displayName,
                                durationMillis = savedVideo.durationMs,
                                fileSizeBytes = savedVideo.fileSizeBytes,
                                sourceItem = sourceEntity
                            )
                            _uiState.update {
                                it.copy(
                                    isExporting = false,
                                    exportProgress = 100,
                                    exportStatusLabel = "",
                                    snackbarMessage = "Exported ${savedVideo.displayName} to Movies/VaultShot"
                                )
                            }
                            onExportedAndIndexed(indexedId.takeIf { id -> id > 0L })
                        }
                    },
                    onFailure = { err ->
                        _uiState.update {
                            it.copy(
                                isExporting = false,
                                exportProgress = 0,
                                exportStatusLabel = "",
                                snackbarMessage = "Export failed: ${err.localizedMessage ?: "Unsupported codec or stream"}"
                            )
                        }
                    }
                )
            }
        )
    }

    fun cancelExport() {
        exporter.cancel()
        _uiState.update {
            it.copy(
                isExporting = false,
                exportProgress = 0,
                exportStatusLabel = "",
                snackbarMessage = "Export cancelled"
            )
        }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    // =========================================================================
    // HELPERS (DURATION PROBE & LIGHTWEIGHT FILMSTRIP EXTRACTION)
    // =========================================================================

    private fun refreshFilmstripForClip(clip: VideoTimelineClip) {
        filmstripJob?.cancel()
        filmstripJob = viewModelScope.launch {
            val frames = withContext(Dispatchers.IO) {
                extractClipFilmstrip(clip, frameCount = 8)
            }
            val oldFrames = _uiState.value.activeClipFilmstrip
            _uiState.update { it.copy(activeClipFilmstrip = frames) }
            oldFrames.forEach { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    private fun extractClipFilmstrip(clip: VideoTimelineClip, frameCount: Int): List<Bitmap> {
        if (clip.isImage) return emptyList()
        val retriever = MediaMetadataRetriever()
        val result = mutableListOf<Bitmap>()
        try {
            val uri = Uri.parse(clip.uri)
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                retriever.setDataSource(uri.path)
            } else {
                retriever.setDataSource(appContext, uri)
            }
            val durationUs = (clip.sourceDurationMs.coerceAtLeast(1_000L)) * 1_000L
            for (i in 0 until frameCount) {
                val timeUs = (durationUs * i) / frameCount.coerceAtLeast(1)
                val raw = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (raw != null) {
                    val thumb = Bitmap.createScaledBitmap(raw, 84, 56, true)
                    if (thumb !== raw && !raw.isRecycled) raw.recycle()
                    result.add(thumb)
                }
            }
        } catch (_: Exception) {
            // Leave empty if device codec cannot extract keyframes quickly
        } finally {
            runCatching { retriever.release() }
        }
        return result
    }

    private fun probeVideoDurationMs(uriString: String, fallbackMs: Long): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                retriever.setDataSource(uri.path)
            } else {
                retriever.setDataSource(appContext, uri)
            }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
                ?: fallbackMs
        } catch (_: Exception) {
            fallbackMs
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment
    }

    override fun onCleared() {
        super.onCleared()
        filmstripJob?.cancel()
        exporter.cancel()
        _uiState.value.activeClipFilmstrip.forEach { bmp ->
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
            return VideoStudioViewModel(appContext, screenshotId, repository) as T
        }
    }
}
