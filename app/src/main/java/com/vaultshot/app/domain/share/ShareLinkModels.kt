package com.vaultshot.app.domain.share

import android.graphics.Bitmap

enum class SharingMode {
    AUTO,
    QUICK_GALLERY,
    PRIVATE_ENCRYPTED
}

enum class ResolvedShareBackend {
    STORAGE_TO,
    SEND_VIS_EE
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
