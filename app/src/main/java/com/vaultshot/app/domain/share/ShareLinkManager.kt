package com.vaultshot.app.domain.share

import android.content.Context
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.preferences.VaultPreferences
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt

class ShareLinkManager(
    context: Context,
    preferences: VaultPreferences
) {
    private val appContext = context.applicationContext
    private val sendVisEeClient = SendVisEeClient(appContext)
    private val storageToClient = StorageToClient(appContext, preferences)
    private val goFileClient = GoFileClient(appContext)
    private val litterboxClient = LitterboxClient(appContext)

    fun evaluateSensitivity(items: List<ScreenshotEntity>): SelectionSensitivityResult {
        return SensitivityDetector.evaluate(items)
    }

    fun resolveBackend(
        mode: SharingMode,
        sensitivity: SelectionSensitivityResult,
        totalBytes: Long = 0L,
        expiry: ShareExpiryOption = ShareExpiryOption.THREE_DAYS
    ): ResolvedShareBackend {
        return Companion.resolveBackend(
            mode = mode,
            sensitivity = sensitivity,
            totalBytes = totalBytes,
            expiry = expiry
        )
    }

    suspend fun createShareLink(
        items: List<ScreenshotEntity>,
        mode: SharingMode,
        expiry: ShareExpiryOption,
        stripExif: Boolean = true,
        onProgress: (ShareUploadProgress) -> Unit
    ): ShareLinkUiState.Success {
        if (items.isEmpty()) {
            throw IllegalArgumentException("No items selected to upload")
        }

        var preparedPayload: ResolvedUploadFile? = null
        return try {
            val sensitivity = evaluateSensitivity(items)

            if (items.size >= 2) {
                onProgress(
                    ShareUploadProgress(
                        stage = "Packaging ${items.size} items into ${MediaUploadSource.buildShareZipFileName()}…",
                        fraction = 0.04f,
                        currentItem = 0,
                        totalItems = items.size
                    )
                )
            } else {
                onProgress(
                    ShareUploadProgress(
                        stage = "Preparing file…",
                        fraction = 0.04f,
                        currentItem = 0,
                        totalItems = 1
                    )
                )
            }

            val payload = MediaUploadSource.prepareUploadPayload(
                context = appContext,
                items = items,
                stripExif = stripExif
            ) { done, total ->
                onProgress(
                    ShareUploadProgress(
                        stage = "Packaging $done of $total into ${MediaUploadSource.buildShareZipFileName()}…",
                        fraction = (0.04f + 0.14f * (done.toFloat() / total.coerceAtLeast(1))).coerceIn(0.04f, 0.18f),
                        currentItem = done,
                        totalItems = total
                    )
                )
            }
            preparedPayload = payload

            if (payload.sizeBytes > MAX_LITTERBOX_BYTES) {
                throw IOException(
                    "Selected payload (${formatSizeLabel(payload.sizeBytes)}) exceeds the 1 GB maximum upload limit."
                )
            }

            val result = executeWithFallback(
                payload = payload,
                itemCount = items.size,
                mode = mode,
                sensitivity = sensitivity,
                expiry = expiry,
                onProgress = onProgress
            )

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
            runCatching { preparedPayload?.cleanup() }
            ExifStripper.cleanupOldFiles(appContext)
        }
    }

    private suspend fun executeWithFallback(
        payload: ResolvedUploadFile,
        itemCount: Int,
        mode: SharingMode,
        sensitivity: SelectionSensitivityResult,
        expiry: ShareExpiryOption,
        onProgress: (ShareUploadProgress) -> Unit
    ): ShareLinkResult {
        val candidateBackends = buildCandidateBackends(
            mode = mode,
            sensitivity = sensitivity,
            totalBytes = payload.sizeBytes,
            expiry = expiry
        )

        var lastError: Throwable? = null
        for ((index, backend) in candidateBackends.withIndex()) {
            try {
                return uploadToBackend(
                    backend = backend,
                    payload = payload,
                    itemCount = itemCount,
                    expiry = expiry,
                    onProgress = onProgress
                )
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                lastError = t
                val hasNext = index + 1 < candidateBackends.size
                if (!hasNext) {
                    throw t
                }
                val nextBackend = candidateBackends[index + 1]
                onProgress(
                    ShareUploadProgress(
                        stage = "${backend.hostName} unavailable, switching to ${nextBackend.displayName} (${nextBackend.hostName})…",
                        fraction = 0.18f,
                        currentItem = 0,
                        totalItems = itemCount
                    )
                )
            }
        }

        throw (lastError ?: IOException("All share link hosts failed"))
    }

    private suspend fun uploadToBackend(
        backend: ResolvedShareBackend,
        payload: ResolvedUploadFile,
        itemCount: Int,
        expiry: ShareExpiryOption,
        onProgress: (ShareUploadProgress) -> Unit
    ): ShareLinkResult {
        return when (backend) {
            ResolvedShareBackend.SEND_VIS_EE ->
                sendVisEeClient.uploadPayload(
                    payload = payload,
                    itemCount = itemCount,
                    expiry = expiry,
                    onProgress = onProgress
                )
            ResolvedShareBackend.STORAGE_TO ->
                storageToClient.uploadPayload(
                    payload = payload,
                    itemCount = itemCount,
                    onProgress = onProgress
                )
            ResolvedShareBackend.GOFILE_IO ->
                goFileClient.uploadPayload(
                    payload = payload,
                    itemCount = itemCount,
                    onProgress = onProgress
                )
            ResolvedShareBackend.LITTERBOX ->
                litterboxClient.uploadPayload(
                    payload = payload,
                    itemCount = itemCount,
                    onProgress = onProgress
                )
        }
    }

    companion object {
        const val MAX_STORAGE_TO_BYTES = 25L * 1024L * 1024L      // 25 MB
        const val MAX_GOFILE_BYTES = 100L * 1024L * 1024L         // 100 MB
        const val MAX_TMPFILE_BYTES = MAX_GOFILE_BYTES            // 100 MB (legacy alias)
        const val MAX_LITTERBOX_BYTES = 1024L * 1024L * 1024L     // 1 GB

        private val UNENCRYPTED_FALLBACK_ORDER = listOf(
            ResolvedShareBackend.STORAGE_TO,
            ResolvedShareBackend.GOFILE_IO,
            ResolvedShareBackend.LITTERBOX
        )

        /**
         * Smart Auto routing in exact priority order:
         * 1. Sensitive item flagged by [SensitivityDetector] -> `send.vis.ee`
         * 2. Selected expiry is 7 days and size <= 100 MB -> `gofile.io`
         * 3. Size <= 25 MB -> `storage.to`
         * 4. Size <= 100 MB -> `gofile.io`
         * 5. Else (up to 1 GB) -> `litterbox.catbox.moe`
         */
        fun resolveBackend(
            mode: SharingMode,
            sensitivity: SelectionSensitivityResult,
            totalBytes: Long = 0L,
            expiry: ShareExpiryOption = ShareExpiryOption.THREE_DAYS
        ): ResolvedShareBackend {
            return when (mode) {
                SharingMode.AUTO -> {
                    when {
                        sensitivity.isSensitive -> ResolvedShareBackend.SEND_VIS_EE
                        expiry == ShareExpiryOption.SEVEN_DAYS && totalBytes <= MAX_GOFILE_BYTES ->
                            ResolvedShareBackend.GOFILE_IO
                        totalBytes <= MAX_STORAGE_TO_BYTES ->
                            ResolvedShareBackend.STORAGE_TO
                        totalBytes <= MAX_GOFILE_BYTES ->
                            ResolvedShareBackend.GOFILE_IO
                        else ->
                            ResolvedShareBackend.LITTERBOX
                    }
                }
                SharingMode.PRIVATE_ENCRYPTED -> ResolvedShareBackend.SEND_VIS_EE
                SharingMode.QUICK_PREVIEW -> ResolvedShareBackend.STORAGE_TO
                SharingMode.EXTENDED_LINK -> ResolvedShareBackend.GOFILE_IO
                SharingMode.LARGE_FILES -> ResolvedShareBackend.LITTERBOX
            }
        }

        /**
         * Returns the ordered candidate backends for an upload.
         * - Sensitive items on Auto NEVER fall back to an unencrypted host.
         * - Explicit (non-Auto) modes only attempt the explicitly chosen host.
         * - Non-sensitive Auto uploads start at the primary host and fall back along
         *   `storage.to` -> `gofile.io` -> `litterbox.catbox.moe` for eligible file sizes.
         */
        fun buildCandidateBackends(
            mode: SharingMode,
            sensitivity: SelectionSensitivityResult,
            totalBytes: Long,
            expiry: ShareExpiryOption
        ): List<ResolvedShareBackend> {
            val primary = resolveBackend(
                mode = mode,
                sensitivity = sensitivity,
                totalBytes = totalBytes,
                expiry = expiry
            )
            if (mode != SharingMode.AUTO || sensitivity.isSensitive || primary == ResolvedShareBackend.SEND_VIS_EE) {
                return listOf(primary)
            }

            if (primary == ResolvedShareBackend.LITTERBOX) {
                return listOf(ResolvedShareBackend.LITTERBOX, ResolvedShareBackend.GOFILE_IO)
            }

            val startIdx = UNENCRYPTED_FALLBACK_ORDER.indexOf(primary).coerceAtLeast(0)
            return UNENCRYPTED_FALLBACK_ORDER
                .subList(startIdx, UNENCRYPTED_FALLBACK_ORDER.size)
                .filter { candidate -> isEligibleUnencryptedHost(candidate, totalBytes) }
                .ifEmpty { listOf(primary) }
        }

        fun isEligibleUnencryptedHost(backend: ResolvedShareBackend, totalBytes: Long): Boolean {
            return when (backend) {
                ResolvedShareBackend.STORAGE_TO -> totalBytes <= MAX_STORAGE_TO_BYTES
                ResolvedShareBackend.GOFILE_IO -> totalBytes <= MAX_GOFILE_BYTES
                ResolvedShareBackend.LITTERBOX -> totalBytes <= MAX_LITTERBOX_BYTES
                ResolvedShareBackend.SEND_VIS_EE -> false
            }
        }

        /**
         * Formats live helper text shown directly below the Sharing Mode dropdown when Auto is selected.
         * Examples:
         * - "Sensitive info detected → Private Encrypted"
         * - "Photo (3.2 MB) → Quick Preview"
         * - "7-day expiry → Extended Link"
         * - "Large video (180 MB) → Large Files"
         */
        fun buildAutoStatusText(
            sensitivity: SelectionSensitivityResult,
            totalBytes: Long,
            expiry: ShareExpiryOption,
            itemCount: Int = 1,
            hasVideo: Boolean = false
        ): String {
            if (sensitivity.isSensitive) {
                return "Sensitive info detected → Private Encrypted"
            }
            if (expiry == ShareExpiryOption.SEVEN_DAYS && totalBytes <= MAX_GOFILE_BYTES) {
                return "7-day expiry → Extended Link"
            }

            val sizeLabel = formatSizeLabel(totalBytes)
            return when {
                totalBytes <= MAX_STORAGE_TO_BYTES -> {
                    val subject = when {
                        itemCount <= 1 && hasVideo -> "Video"
                        itemCount <= 1 -> "Photo"
                        else -> "$itemCount items"
                    }
                    "$subject ($sizeLabel) → Quick Preview"
                }
                totalBytes <= MAX_GOFILE_BYTES -> {
                    val subject = when {
                        itemCount <= 1 && hasVideo -> "Video"
                        itemCount <= 1 -> "Photo"
                        else -> "$itemCount items"
                    }
                    "$subject ($sizeLabel) → Extended Link"
                }
                else -> {
                    val subject = when {
                        itemCount <= 1 && hasVideo -> "Large video"
                        itemCount <= 1 -> "Large file"
                        else -> "Large archive"
                    }
                    "$subject ($sizeLabel) → Large Files"
                }
            }
        }

        fun formatSizeLabel(bytes: Long): String {
            if (bytes <= 0L) return "0.1 MB"
            val mb = bytes.toDouble() / (1024.0 * 1024.0)
            return when {
                mb >= 1024.0 -> String.format(Locale.US, "%.2f GB", mb / 1024.0)
                mb >= 100.0 -> "${mb.roundToInt()} MB"
                mb >= 0.1 -> String.format(Locale.US, "%.1f MB", mb)
                else -> "${(bytes / 1024L).coerceAtLeast(1L)} KB"
            }
        }
    }
}
