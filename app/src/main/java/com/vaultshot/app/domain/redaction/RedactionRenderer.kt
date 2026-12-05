package com.vaultshot.app.domain.redaction

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class RedactionStyle(val label: String) {
    SOLID_BLACK("Solid Black"),
    BLUR("Pixel Blur")
}

object RedactionRenderer {

    private const val MAX_EDITOR_DIMENSION = 2048
    private const val SHARE_CACHE_DIR = "redacted_shares"

    suspend fun loadNormalizedBitmap(
        context: Context,
        contentUri: String,
        maxDimension: Int = MAX_EDITOR_DIMENSION
    ): Bitmap? =
        withContext(Dispatchers.IO) {
            val uri = Uri.parse(contentUri)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val source = if (uri.scheme == "file" && uri.path != null) {
                        ImageDecoder.createSource(File(uri.path!!))
                    } else {
                        ImageDecoder.createSource(context.contentResolver, uri)
                    }
                    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        val maxSide = max(info.size.width, info.size.height)
                        if (maxSide > maxDimension) {
                            val scale = maxDimension.toFloat() / maxSide.toFloat()
                            decoder.setTargetSize(
                                (info.size.width * scale).toInt().coerceAtLeast(1),
                                (info.size.height * scale).toInt().coerceAtLeast(1)
                            )
                        }
                    }
                } else {
                    decodeScaledLegacy(context, uri, maxDimension)
                }
            }.getOrNull()
        }

    suspend fun renderAndSaveShareCopy(
        context: Context,
        sourceBitmap: Bitmap,
        boxes: List<RedactionBox>,
        style: RedactionStyle
    ): Uri = withContext(Dispatchers.IO) {
        val outputBitmap = sourceBitmap.copy(Bitmap.Config.ARGB_8888, true)
        try {
            val canvas = Canvas(outputBitmap)
            val width = outputBitmap.width.toFloat()
            val height = outputBitmap.height.toFloat()
            val solidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                this.style = Paint.Style.FILL
            }
            val pixelPaint = Paint().apply {
                isFilterBitmap = false
                isAntiAlias = false
            }

            boxes.filter { it.isEnabled }.forEach { box ->
                val left = (box.rect.left * width).coerceIn(0f, width)
                val top = (box.rect.top * height).coerceIn(0f, height)
                val right = (box.rect.right * width).coerceIn(left, width)
                val bottom = (box.rect.bottom * height).coerceIn(top, height)
                if (right - left < 2f || bottom - top < 2f) return@forEach

                when (style) {
                    RedactionStyle.SOLID_BLACK -> {
                        val radius = minOf(right - left, bottom - top) * 0.12f
                        canvas.drawRoundRect(RectF(left, top, right, bottom), radius, radius, solidPaint)
                    }
                    RedactionStyle.BLUR -> {
                        drawPixelatedRegion(
                            source = sourceBitmap,
                            canvas = canvas,
                            region = Rect(left.toInt(), top.toInt(), right.toInt(), bottom.toInt()),
                            paint = pixelPaint
                        )
                    }
                }
            }

            val shareDir = File(context.cacheDir, SHARE_CACHE_DIR).apply { mkdirs() }
            cleanupOldCacheFiles(shareDir)

            val outFile = File(shareDir, "vaultshot_safe_${System.currentTimeMillis()}.jpg")
            FileOutputStream(outFile).use { stream ->
                outputBitmap.compress(Bitmap.CompressFormat.JPEG, 94, stream)
            }

            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile
            )
        } finally {
            outputBitmap.recycle()
        }
    }

    private fun drawPixelatedRegion(
        source: Bitmap,
        canvas: Canvas,
        region: Rect,
        paint: Paint
    ) {
        val clamped = Rect(
            region.left.coerceIn(0, source.width - 1),
            region.top.coerceIn(0, source.height - 1),
            region.right.coerceIn(1, source.width),
            region.bottom.coerceIn(1, source.height)
        )
        val w = clamped.width()
        val h = clamped.height()
        if (w <= 1 || h <= 1) return

        val crop = Bitmap.createBitmap(source, clamped.left, clamped.top, w, h)
        val blockSize = max(14, minOf(w, h) / 4)
        val smallW = max(2, w / blockSize)
        val smallH = max(2, h / blockSize)
        val tiny = Bitmap.createScaledBitmap(crop, smallW, smallH, true)
        val mosaic = Bitmap.createScaledBitmap(tiny, w, h, false)
        try {
            canvas.drawBitmap(mosaic, clamped.left.toFloat(), clamped.top.toFloat(), paint)
        } finally {
            crop.recycle()
            tiny.recycle()
            mosaic.recycle()
        }
    }

    private fun decodeScaledLegacy(context: Context, uri: Uri, maxDimension: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openStream(context, uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val maxSide = max(bounds.outWidth, bounds.outHeight)
        var sampleSize = 1
        while (maxSide / sampleSize > maxDimension) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return openStream(context, uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }

    private fun openStream(context: Context, uri: Uri) =
        if (uri.scheme == "file" && uri.path != null) {
            File(uri.path!!).inputStream()
        } else {
            context.contentResolver.openInputStream(uri)
        }

    private fun cleanupOldCacheFiles(dir: File) {
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) {
                file.delete()
            }
        }
    }
}
