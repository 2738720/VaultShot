package com.vaultshot.app.domain.video

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Lightweight PCM volume scaling AudioProcessor for Media3 Transformer export so
 * original clip audio vs. background music track levels mix cleanly offline.
 */
@OptIn(UnstableApi::class)
class VolumeGainAudioProcessor(
    private val gain: Float
) : BaseAudioProcessor() {

    private val clampedGain = gain.coerceIn(0f, 1.5f)

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (abs(clampedGain - 1.0f) < 0.01f) {
            return AudioFormat.NOT_SET
        }
        val encoding = inputAudioFormat.encoding
        if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val outputBuffer = replaceOutputBuffer(remaining)
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> {
                while (inputBuffer.remaining() >= 2) {
                    val sample = inputBuffer.short
                    val scaled = (sample * clampedGain).roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    outputBuffer.putShort(scaled.toShort())
                }
            }

            C.ENCODING_PCM_FLOAT -> {
                while (inputBuffer.remaining() >= 4) {
                    val sample = inputBuffer.float
                    val scaled = (sample * clampedGain).coerceIn(-1f, 1f)
                    outputBuffer.putFloat(scaled)
                }
            }

            else -> {
                outputBuffer.put(inputBuffer)
            }
        }
        outputBuffer.flip()
    }
}
