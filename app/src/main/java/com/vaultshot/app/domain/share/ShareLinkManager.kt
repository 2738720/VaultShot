package com.vaultshot.app.domain.share

import android.content.Context
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.preferences.VaultPreferences

class ShareLinkManager(
    context: Context,
    preferences: VaultPreferences
) {
    private val appContext = context.applicationContext
    private val storageToClient = StorageToClient(appContext, preferences)
    private val sendVisEeClient = SendVisEeClient(appContext)

    fun evaluateSensitivity(items: List<ScreenshotEntity>): SelectionSensitivityResult {
        return SensitivityDetector.evaluate(items)
    }

    fun resolveBackend(
        mode: SharingMode,
        sensitivity: SelectionSensitivityResult
    ): ResolvedShareBackend {
        return when (mode) {
            SharingMode.AUTO -> {
                if (sensitivity.isSensitive) {
                    ResolvedShareBackend.SEND_VIS_EE
                } else {
                    ResolvedShareBackend.STORAGE_TO
                }
            }
            SharingMode.QUICK_GALLERY -> ResolvedShareBackend.STORAGE_TO
            SharingMode.PRIVATE_ENCRYPTED -> ResolvedShareBackend.SEND_VIS_EE
        }
    }

    suspend fun createShareLink(
        items: List<ScreenshotEntity>,
        mode: SharingMode,
        expiry: ShareExpiryOption,
        stripExif: Boolean = true,
        onProgress: (ShareUploadProgress) -> Unit
    ): ShareLinkUiState.Success {
        return try {
            val sensitivity = evaluateSensitivity(items)
            val backend = resolveBackend(mode, sensitivity)
            val result = when (backend) {
                ResolvedShareBackend.STORAGE_TO ->
                    storageToClient.upload(
                        items = items,
                        expiry = expiry,
                        stripExif = stripExif,
                        onProgress = onProgress
                    )
                ResolvedShareBackend.SEND_VIS_EE ->
                    sendVisEeClient.upload(
                        items = items,
                        expiry = expiry,
                        stripExif = stripExif,
                        onProgress = onProgress
                    )
            }
            onProgress(
                ShareUploadProgress(
                    stage = "Generating QR code…",
                    fraction = 0.99f,
                    currentItem = items.size,
                    totalItems = items.size
                )
            )
            val qrBitmap = QrCodeGenerator.generateQrBitmap(result.url)
            ShareLinkUiState.Success(result = result, qrBitmap = qrBitmap)
        } finally {
            ExifStripper.cleanupOldFiles(appContext)
        }
    }
}
