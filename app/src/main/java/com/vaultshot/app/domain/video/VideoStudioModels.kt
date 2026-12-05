package com.vaultshot.app.domain.video

enum class VideoStudioToolTab(val label: String) {
    TRIM_CLIPS("Clips"),
    AUDIO("Audio"),
    FRAME_TEXT("Frame & Text"),
    SPEED_FILTER("Speed & FX")
}

data class VideoTimelineClip(
    val id: Long,
    val uri: String,
    val displayName: String,
    val isImage: Boolean,
    val sourceDurationMs: Long,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = sourceDurationMs
) {
    val trimmedDurationMs: Long
        get() = (trimEndMs - trimStartMs).coerceAtLeast(MIN_CLIP_DURATION_MS)

    companion object {
        const val MIN_CLIP_DURATION_MS = 500L
        const val DEFAULT_IMAGE_CLIP_DURATION_MS = 4_000L
    }
}

enum class VideoAspectRatio(val label: String, val ratio: Float?) {
    ORIGINAL("Original", null),
    PORTRAIT_9_16("9:16", 9f / 16f),
    LANDSCAPE_16_9("16:9", 16f / 9f),
    SQUARE_1_1("1:1", 1f),
    PORTRAIT_4_5("4:5", 4f / 5f)
}

enum class VideoFilterPreset(val label: String) {
    ORIGINAL("Original"),
    VIVID("Vivid"),
    BW("B&W"),
    WARM("Warm"),
    COOL("Cool")
}

enum class VideoExportResolution(
    val label: String,
    val shortSidePx: Int,
    val subtitle: String
) {
    HD_720P("720p HD", 720, "Faster export • Compact file size"),
    FHD_1080P("1080p Full HD", 1080, "Crisp detail • Highest quality")
}

data class VideoTextOverlayItem(
    val id: Long,
    val text: String,
    val xNorm: Float = 0.5f,
    val yNorm: Float = 0.78f,
    val scale: Float = 1f,
    val colorArgb: Int = 0xFFFFFFFF.toInt(),
    val hasBackgroundPill: Boolean = true,
    val bgColorArgb: Int = 0xCC0B111A.toInt()
)

data class VideoAudioMixState(
    val isOriginalMuted: Boolean = false,
    val originalVolume: Float = 1.0f,
    val backgroundMusicUri: String? = null,
    val backgroundMusicName: String? = null,
    val musicVolume: Float = 0.45f
) {
    val effectiveOriginalVolume: Float
        get() = if (isOriginalMuted) 0f else originalVolume.coerceIn(0f, 1.2f)
}

data class VideoEditConfig(
    val clips: List<VideoTimelineClip> = emptyList(),
    val selectedClipId: Long? = null,
    val audioMix: VideoAudioMixState = VideoAudioMixState(),
    val aspectRatio: VideoAspectRatio = VideoAspectRatio.ORIGINAL,
    val rotation90Steps: Int = 0, // 0, 1, 2, 3 clockwise
    val textOverlays: List<VideoTextOverlayItem> = emptyList(),
    val playbackSpeed: Float = 1.0f,
    val filterPreset: VideoFilterPreset = VideoFilterPreset.ORIGINAL
) {
    val activeClip: VideoTimelineClip?
        get() = clips.firstOrNull { it.id == selectedClipId } ?: clips.firstOrNull()

    val totalRawDurationMs: Long
        get() = clips.sumOf { it.trimmedDurationMs }

    val totalEffectiveDurationMs: Long
        get() = (totalRawDurationMs / playbackSpeed.coerceAtLeast(0.25f)).toLong().coerceAtLeast(0L)
}

data class SavedStudioVideo(
    val uri: android.net.Uri,
    val displayName: String,
    val durationMs: Long,
    val fileSizeBytes: Long
)
