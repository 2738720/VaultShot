package com.vaultshot.app.domain.video

import android.graphics.Typeface
import android.net.Uri
import android.text.Spannable
import android.text.SpannableString
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextOverlay
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import kotlin.math.abs

/**
 * Builds Media3 Effect lists for real-time ExoPlayer preview and full multi-sequence
 * Media3 Compositions for hardware-accelerated Transformer MP4 export.
 */
@OptIn(UnstableApi::class)
object VideoStudioCompositionBuilder {

    fun buildColorFilterEffects(preset: VideoFilterPreset): List<Effect> = when (preset) {
        VideoFilterPreset.ORIGINAL -> emptyList()
        VideoFilterPreset.VIVID -> listOf(
            HslAdjustment.Builder().adjustSaturation(38f).build(),
            Contrast(0.14f)
        )
        VideoFilterPreset.BW -> listOf(
            RgbFilter.createGrayscaleFilter(),
            Contrast(0.12f)
        )
        VideoFilterPreset.WARM -> listOf(
            RgbAdjustment.Builder()
                .setRedScale(1.14f)
                .setGreenScale(1.03f)
                .setBlueScale(0.86f)
                .build()
        )
        VideoFilterPreset.COOL -> listOf(
            RgbAdjustment.Builder()
                .setRedScale(0.88f)
                .setGreenScale(1.02f)
                .setBlueScale(1.16f)
                .build()
        )
    }

    /**
     * Real-time preview effects passed to ExoPlayer.setVideoEffects().
     * Text overlays are rendered live as draggable Compose elements over the PlayerView
     * during editing, then baked cleanly via Media3 OverlayEffect/TextOverlay during export.
     */
    fun buildPreviewVideoEffects(config: VideoEditConfig): List<Effect> {
        val effects = mutableListOf<Effect>()
        val steps = ((config.rotation90Steps % 4) + 4) % 4
        if (steps != 0) {
            // Media3 OpenGL rotation is counter-clockwise; clockwise 90° steps = negative degrees
            effects.add(
                ScaleAndRotateTransformation.Builder()
                    .setRotationDegrees(-steps * 90f)
                    .build()
            )
        }
        config.aspectRatio.ratio?.let { ratio ->
            effects.add(
                Presentation.createForAspectRatio(
                    ratio,
                    Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
                )
            )
        }
        effects.addAll(buildColorFilterEffects(config.filterPreset))
        return effects
    }

    /**
     * Builds the full Media3 Composition (video/photo clip sequence + optional looping
     * background music sequence + global framing, resolution, color filter, and text overlays).
     */
    fun buildExportComposition(
        config: VideoEditConfig,
        resolution: VideoExportResolution
    ): Composition {
        require(config.clips.isNotEmpty()) { "At least one clip is required to export." }

        val speed = config.playbackSpeed.coerceIn(0.5f, 2.0f)
        val hasSpeedChange = abs(speed - 1.0f) > 0.02f
        val origVol = config.audioMix.effectiveOriginalVolume
        val removeOriginalAudio = origVol <= 0.01f
        val hasMusic = !config.audioMix.backgroundMusicUri.isNullOrBlank() &&
            config.audioMix.musicVolume > 0.01f
        val anyVideoClip = config.clips.any { !it.isImage }
        val keepOriginalAudioTrack = !removeOriginalAudio && anyVideoClip

        // Per-clip video/audio effects (speed & original volume)
        val editedClips = config.clips.map { clip ->
            if (clip.isImage) {
                val effectiveDurationMs = (clip.trimmedDurationMs / speed).toLong().coerceAtLeast(500L)
                val mediaItem = MediaItem.Builder()
                    .setUri(Uri.parse(clip.uri))
                    .setImageDurationMs(effectiveDurationMs)
                    .build()
                EditedMediaItem.Builder(mediaItem)
                    .setFrameRate(30)
                    .setDurationUs(effectiveDurationMs * 1_000L)
                    .setRemoveAudio(true)
                    .build()
            } else {
                val mediaItemBuilder = MediaItem.Builder()
                    .setUri(Uri.parse(clip.uri))
                if (clip.trimStartMs > 0L || clip.trimEndMs < clip.sourceDurationMs) {
                    mediaItemBuilder.setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clip.trimStartMs.coerceAtLeast(0L))
                            .setEndPositionMs(clip.trimEndMs.coerceAtLeast(clip.trimStartMs + 250L))
                            .build()
                    )
                }

                val clipAudioProcessors = mutableListOf<AudioProcessor>()
                val clipVideoEffects = mutableListOf<Effect>()

                if (hasSpeedChange) {
                    clipVideoEffects.add(SpeedChangeEffect(speed))
                    if (keepOriginalAudioTrack) {
                        clipAudioProcessors.add(SonicAudioProcessor().apply { setSpeed(speed) })
                    }
                }
                if (keepOriginalAudioTrack && abs(origVol - 1.0f) > 0.02f) {
                    clipAudioProcessors.add(VolumeGainAudioProcessor(origVol))
                }

                EditedMediaItem.Builder(mediaItemBuilder.build())
                    .setRemoveAudio(!keepOriginalAudioTrack)
                    .setEffects(Effects(clipAudioProcessors, clipVideoEffects))
                    .build()
            }
        }

        val primarySequence = if (keepOriginalAudioTrack) {
            EditedMediaItemSequence.withAudioAndVideoFrom(editedClips)
        } else {
            EditedMediaItemSequence.withVideoFrom(editedClips)
        }

        // Build global composition video effects: Rotate -> Aspect Crop -> Target Resolution -> Filter -> Text Overlays
        val globalVideoEffects = mutableListOf<Effect>()
        val steps = ((config.rotation90Steps % 4) + 4) % 4
        if (steps != 0) {
            globalVideoEffects.add(
                ScaleAndRotateTransformation.Builder()
                    .setRotationDegrees(-steps * 90f)
                    .build()
            )
        }
        config.aspectRatio.ratio?.let { ratio ->
            globalVideoEffects.add(
                Presentation.createForAspectRatio(
                    ratio,
                    Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
                )
            )
        }
        globalVideoEffects.add(Presentation.createForShortSide(resolution.shortSidePx))
        globalVideoEffects.addAll(buildColorFilterEffects(config.filterPreset))

        if (config.textOverlays.isNotEmpty()) {
            val overlays: List<TextureOverlay> = config.textOverlays
                .filter { it.text.isNotBlank() }
                .map { item -> buildMedia3TextOverlay(item) }
            if (overlays.isNotEmpty()) {
                globalVideoEffects.add(OverlayEffect(overlays))
            }
        }

        val sequences = mutableListOf(primarySequence)

        // Optional local background music track (loops to match primary video sequence length)
        if (hasMusic) {
            val musicUri = Uri.parse(config.audioMix.backgroundMusicUri!!)
            val musicProcessors = mutableListOf<AudioProcessor>()
            if (abs(config.audioMix.musicVolume - 1.0f) > 0.02f) {
                musicProcessors.add(VolumeGainAudioProcessor(config.audioMix.musicVolume))
            }
            val musicItem = EditedMediaItem.Builder(MediaItem.fromUri(musicUri))
                .setRemoveVideo(true)
                .setEffects(Effects(musicProcessors, emptyList()))
                .build()
            val musicSequence = EditedMediaItemSequence.withAudioFrom(listOf(musicItem))
                .buildUpon()
                .setIsLooping(true)
                .build()
            sequences.add(musicSequence)
        }

        return Composition.Builder(sequences)
            .setEffects(Effects(emptyList(), globalVideoEffects))
            .build()
    }

    private fun buildMedia3TextOverlay(item: VideoTextOverlayItem): TextOverlay {
        val paddedText = if (item.hasBackgroundPill) "  ${item.text.trim()}  " else item.text.trim()
        val spannable = SpannableString(paddedText).apply {
            setSpan(
                ForegroundColorSpan(item.colorArgb),
                0,
                length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            setSpan(
                StyleSpan(Typeface.BOLD),
                0,
                length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            setSpan(
                RelativeSizeSpan(1.45f),
                0,
                length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            if (item.hasBackgroundPill) {
                setSpan(
                    BackgroundColorSpan(item.bgColorArgb),
                    0,
                    length,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }

        // Convert normalized [0..1] screen coords to Media3 OpenGL NDC [-1..1] (Y inverted)
        val ndcX = (item.xNorm * 2f - 1f).coerceIn(-0.92f, 0.92f)
        val ndcY = (1f - item.yNorm * 2f).coerceIn(-0.92f, 0.92f)
        val clampedScale = item.scale.coerceIn(0.5f, 2.6f)

        val settings = StaticOverlaySettings.Builder()
            .setOverlayFrameAnchor(0f, 0f)
            .setBackgroundFrameAnchor(ndcX, ndcY)
            .setScale(clampedScale, clampedScale)
            .build()

        return TextOverlay.createStaticTextOverlay(spannable, settings)
    }
}
