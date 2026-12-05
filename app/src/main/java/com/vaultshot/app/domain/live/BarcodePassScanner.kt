package com.vaultshot.app.domain.live

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import com.vaultshot.app.domain.redaction.RedactionRenderer
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

data class DetectedBarcodePass(
    val rawValue: String?,
    val displayValue: String?,
    val formatLabel: String,
    val isTwoDimensional: Boolean,
    val croppedBitmap: Bitmap
)

data class DetectedBarcodeSummary(
    val hasBarcode: Boolean = false,
    val hasQrOrPass: Boolean = false,
    val tags: List<String> = emptyList(),
    val detectedText: String = ""
)

object BarcodePassScanner {

    private val fastBulkScanner by lazy {
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
            .build()
        BarcodeScanning.getClient(options)
    }

    /**
     * Lightweight ML Kit barcode & QR detection for bulk indexing.
     * Reuses a single scanner instance and avoids high-contrast bitmap cropping.
     */
    suspend fun detectSummary(bitmap: Bitmap): DetectedBarcodeSummary = withContext(Dispatchers.Default) {
        val barcodes = runCatching {
            suspendCancellableCoroutine<List<Barcode>> { cont ->
                val input = InputImage.fromBitmap(bitmap, 0)
                fastBulkScanner.process(input)
                    .addOnSuccessListener { list ->
                        if (cont.isActive) cont.resume(list)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(emptyList())
                    }
            }
        }.getOrDefault(emptyList())

        if (barcodes.isEmpty()) {
            return@withContext DetectedBarcodeSummary()
        }

        val hasQrOrPass = barcodes.any { is2DFormat(it.format) || it.format == Barcode.FORMAT_PDF417 }
        val tags = buildList {
            if (barcodes.any { it.format == Barcode.FORMAT_QR_CODE }) add("qr")
            if (hasQrOrPass) add("pass")
            add("barcode")
        }.distinct()

        val snippets = barcodes
            .mapNotNull { (it.displayValue ?: it.rawValue)?.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(2)
            .map { if (it.length > 120) it.take(120) else it }

        DetectedBarcodeSummary(
            hasBarcode = true,
            hasQrOrPass = hasQrOrPass,
            tags = tags,
            detectedText = snippets.joinToString(" • ")
        )
    }

    suspend fun scan(context: Context, mediaUri: String): DetectedBarcodePass? =
        withContext(Dispatchers.IO) {
            val sourceBitmap = RedactionRenderer.loadNormalizedBitmap(context, mediaUri)
                ?: return@withContext null

            val options = BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
                .build()
            val scanner = BarcodeScanning.getClient(options)

            try {
                val barcodes = suspendCancellableCoroutine<List<Barcode>> { cont ->
                    val input = InputImage.fromBitmap(sourceBitmap, 0)
                    scanner.process(input)
                        .addOnSuccessListener { list ->
                            if (cont.isActive) cont.resume(list)
                        }
                        .addOnFailureListener {
                            if (cont.isActive) cont.resume(emptyList())
                        }
                }

                val best = barcodes
                    .filter { it.boundingBox != null || !it.rawValue.isNullOrBlank() }
                    .maxByOrNull { barcode ->
                        val box = barcode.boundingBox
                        if (box != null) box.width().toLong() * box.height().toLong() else 1L
                    } ?: return@withContext null

                val cropped = buildHighContrastCrop(sourceBitmap, best.boundingBox)
                DetectedBarcodePass(
                    rawValue = best.rawValue,
                    displayValue = best.displayValue ?: best.rawValue,
                    formatLabel = formatName(best.format),
                    isTwoDimensional = is2DFormat(best.format),
                    croppedBitmap = cropped
                )
            } finally {
                runCatching { scanner.close() }
                if (!sourceBitmap.isRecycled) {
                    sourceBitmap.recycle()
                }
            }
        }

    private fun buildHighContrastCrop(source: Bitmap, boundingBox: Rect?): Bitmap {
        val srcW = source.width
        val srcH = source.height

        val cropRect = if (boundingBox != null && boundingBox.width() > 8 && boundingBox.height() > 8) {
            val padX = max(16, (boundingBox.width() * 0.14f).toInt())
            val padY = max(16, (boundingBox.height() * 0.14f).toInt())
            Rect(
                max(0, boundingBox.left - padX),
                max(0, boundingBox.top - padY),
                min(srcW, boundingBox.right + padX),
                min(srcH, boundingBox.bottom + padY)
            )
        } else {
            Rect(0, 0, srcW, srcH)
        }

        val cropW = (cropRect.width()).coerceAtLeast(1)
        val cropH = (cropRect.height()).coerceAtLeast(1)

        val quietZone = max(24, (min(cropW, cropH) * 0.08f).toInt())
        val outW = cropW + quietZone * 2
        val outH = cropH + quietZone * 2

        val output = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(Color.WHITE)

        val grayscale = ColorMatrix().apply { setSaturation(0f) }
        val contrast = 1.65f
        val translate = (-0.5f * contrast + 0.5f) * 255f + 12f
        val contrastMatrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        grayscale.postConcat(contrastMatrix)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(grayscale)
        }

        val destRect = Rect(quietZone, quietZone, quietZone + cropW, quietZone + cropH)
        canvas.drawBitmap(source, cropRect, destRect, paint)
        return output
    }

    private fun is2DFormat(format: Int): Boolean {
        return when (format) {
            Barcode.FORMAT_QR_CODE,
            Barcode.FORMAT_AZTEC,
            Barcode.FORMAT_DATA_MATRIX -> true
            else -> false
        }
    }

    private fun formatName(format: Int): String {
        return when (format) {
            Barcode.FORMAT_QR_CODE -> "QR Code"
            Barcode.FORMAT_AZTEC -> "Aztec Pass"
            Barcode.FORMAT_PDF417 -> "PDF417 Barcode"
            Barcode.FORMAT_DATA_MATRIX -> "Data Matrix"
            Barcode.FORMAT_CODE_128 -> "Code 128"
            Barcode.FORMAT_CODE_39 -> "Code 39"
            Barcode.FORMAT_EAN_13 -> "EAN-13"
            Barcode.FORMAT_EAN_8 -> "EAN-8"
            Barcode.FORMAT_UPC_A -> "UPC-A"
            Barcode.FORMAT_UPC_E -> "UPC-E"
            Barcode.FORMAT_ITF -> "ITF Barcode"
            Barcode.FORMAT_CODABAR -> "Codabar"
            else -> "Barcode / Pass"
        }
    }
}
