package com.vaultshot.app.domain.spacesaver

import android.content.IntentSender
import com.vaultshot.app.data.local.ScreenshotEntity

enum class SpaceSaverFilter(val label: String) {
    ALL("All"),
    PHOTOS("Photos"),
    VIDEOS("Videos")
}

data class SpaceSaverCandidate(
    val entity: ScreenshotEntity,
    val originalSizeBytes: Long,
    val estimatedCompressedBytes: Long,
    val estimatedSavingsBytes: Long,
    val formatLabel: String
) {
    val id: Long get() = entity.id
    val isVideo: Boolean get() = entity.isVideo
    val estimatedSavingsPercent: Int
        get() = if (originalSizeBytes > 0L) {
            ((estimatedSavingsBytes.toDouble() / originalSizeBytes.toDouble()) * 100.0)
                .toInt()
                .coerceIn(1, 95)
        } else {
            0
        }
}

data class SpaceSaverBatchProgress(
    val isRunning: Boolean = false,
    val currentIndex: Int = 0,
    val totalCount: Int = 0,
    val currentItemName: String = "",
    val currentItemPercent: Int = 0,
    val savedBytesSoFar: Long = 0L,
    val compressedCount: Int = 0,
    val skippedCount: Int = 0,
    val failedCount: Int = 0
)

sealed interface SpaceSaverItemOutcome {
    data class Compressed(
        val itemId: Long,
        val originalSizeBytes: Long,
        val newSizeBytes: Long,
        val savedBytes: Long,
        val newContentUri: String,
        val newDisplayName: String,
        val usedCodecLabel: String
    ) : SpaceSaverItemOutcome

    data class SkippedNotSmaller(
        val itemId: Long,
        val reason: String
    ) : SpaceSaverItemOutcome

    data class Failed(
        val itemId: Long,
        val message: String
    ) : SpaceSaverItemOutcome

    data class NeedsConsent(
        val itemId: Long,
        val intentSender: IntentSender
    ) : SpaceSaverItemOutcome
}
