package com.vaultshot.app.domain.share

import android.graphics.Bitmap

enum class SharingMode {
    AUTO,
    PRIVATE_ENCRYPTED,
    QUICK_PREVIEW,
    EXTENDED_LINK,
    LARGE_FILES
}

enum class ResolvedShareBackend(
    val displayName: String,
    val hostName: String,
    val isEncrypted: Boolean,
    val defaultExpiryLabel: String
) {
    SEND_VIS_EE(
        displayName = "Private Encrypted",
        hostName = "send.vis.ee",
        isEncrypted = true,
        defaultExpiryLabel = "Expires in 3 days"
    ),
    STORAGE_TO(
        displayName = "Quick Preview",
        hostName = "storage.to",
        isEncrypted = false,
        defaultExpiryLabel = "Expires in 3 days"
    ),
    GOFILE_IO(
        displayName = "Extended Link",
        hostName = "gofile.io",
        isEncrypted = false,
        defaultExpiryLabel = "Expires in 7 days"
    ),
    LITTERBOX(
        displayName = "Large Files",
        hostName = "litterbox.catbox.moe",
        isEncrypted = false,
        defaultExpiryLabel = "Expires in 3 days"
    );

    companion object {
        val GOFILE: ResolvedShareBackend = GOFILE_IO
        val TMPFILE_LINK: ResolvedShareBackend = GOFILE_IO
    }
}

enum class ShareExpiryOption(
    val label: String,
    val seconds: Long,
    val storageToDays: Int
) {
    ONE_HOUR("1 Hour", 3_600L, 1),
    ONE_DAY("24 Hours", 86_400L, 1),
    THREE_DAYS("3 Days", 259_200L, 3),
    SEVEN_DAYS("7 Days", 604_800L, 7)
}

data class ShareUploadProgress(
    val stage: String,
    val fraction: Float,
    val currentItem: Int = 0,
    val totalItems: Int = 0
)

data class ShareLinkResult(
    val url: String,
    val backend: ResolvedShareBackend,
    val itemCount: Int,
    val expiryLabel: String,
    val isEncrypted: Boolean,
    val totalBytes: Long
)

sealed interface ShareLinkUiState {
    data object Idle : ShareLinkUiState
    data class Uploading(val progress: ShareUploadProgress) : ShareLinkUiState
    data class Success(
        val result: ShareLinkResult,
        val qrBitmap: Bitmap?
    ) : ShareLinkUiState
    data class Error(val message: String) : ShareLinkUiState
}
