package com.vaultshot.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import com.vaultshot.app.R
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.local.VaultShotDatabase
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 4x2 "Latest Media Quick Actions" widget:
 * Shows a thumbnail preview of the most recently indexed photo/screenshot alongside
 * 3 one-tap action buttons: "Share Safe", "Smart Crop", and "Copy".
 */
class LatestMediaWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val dao = VaultShotDatabase.getInstance(appContext).screenshotDao()
                val latest = dao.getLatestActiveImageOnce() ?: dao.getLatestActiveMediaOnce()
                val thumbBitmap = latest?.let { loadRoundedWidgetThumbnail(appContext, it.previewUri) }

                appWidgetIds.forEach { widgetId ->
                    val views = buildViews(appContext, widgetId, latest, thumbBitmap)
                    appWidgetManager.updateAppWidget(widgetId, views)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun buildViews(
        context: Context,
        widgetId: Int,
        latest: ScreenshotEntity?,
        thumbnail: Bitmap?
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_latest_media)

        if (latest == null) {
            views.setViewVisibility(R.id.widget_latest_thumbnail, View.GONE)
            views.setViewVisibility(R.id.widget_latest_placeholder_icon, View.VISIBLE)
            views.setTextViewText(R.id.widget_latest_title, context.getString(R.string.widget_latest_empty_title))
            views.setTextViewText(R.id.widget_latest_subtitle, context.getString(R.string.widget_latest_empty_sub))

            val openHome = WidgetDeepLinks.openAppHomePendingIntent(context, requestCode = 4000 + widgetId)
            views.setOnClickPendingIntent(R.id.widget_latest_thumb_container, openHome)
            views.setOnClickPendingIntent(R.id.widget_btn_share_safe, openHome)
            views.setOnClickPendingIntent(R.id.widget_btn_smart_crop, openHome)
            views.setOnClickPendingIntent(R.id.widget_btn_copy, openHome)
            return views
        }

        if (thumbnail != null) {
            views.setImageViewBitmap(R.id.widget_latest_thumbnail, thumbnail)
            views.setViewVisibility(R.id.widget_latest_thumbnail, View.VISIBLE)
            views.setViewVisibility(R.id.widget_latest_placeholder_icon, View.GONE)
        } else {
            views.setViewVisibility(R.id.widget_latest_thumbnail, View.GONE)
            views.setViewVisibility(R.id.widget_latest_placeholder_icon, View.VISIBLE)
        }

        val headline = latest.aiSummary.takeIf { it.isNotBlank() } ?: latest.displayName
        val subtitle = "${latest.categoryEnum.displayName} • Latest"
        views.setTextViewText(R.id.widget_latest_title, headline)
        views.setTextViewText(R.id.widget_latest_subtitle, subtitle)

        views.setOnClickPendingIntent(
            R.id.widget_latest_thumb_container,
            WidgetDeepLinks.openDetailPendingIntent(
                context = context,
                screenshotId = latest.id,
                requestCode = 4100 + widgetId
            )
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_share_safe,
            WidgetDeepLinks.openShareSafePendingIntent(
                context = context,
                screenshotId = latest.id,
                requestCode = 4200 + widgetId
            )
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_smart_crop,
            WidgetDeepLinks.openSmartCropPendingIntent(
                context = context,
                screenshotId = latest.id,
                requestCode = 4300 + widgetId
            )
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_copy,
            WidgetDeepLinks.copyLatestPendingIntent(
                context = context,
                screenshotId = latest.id,
                requestCode = 4400 + widgetId
            )
        )

        return views
    }

    private fun loadRoundedWidgetThumbnail(context: Context, uriString: String): Bitmap? {
        val raw = decodeSmallBitmap(context, uriString) ?: return null
        return try {
            centerCropAndRound(raw, targetW = 220, targetH = 260, cornerRadiusPx = 32f)
        } finally {
            raw.recycle()
        }
    }

    private fun decodeSmallBitmap(context: Context, uriString: String): Bitmap? {
        val uri = Uri.parse(uriString)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = if (uri.scheme == "file" && uri.path != null) {
                    ImageDecoder.createSource(File(uri.path!!))
                } else {
                    ImageDecoder.createSource(context.contentResolver, uri)
                }
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val maxSide = max(info.size.width, info.size.height).coerceAtLeast(1)
                    if (maxSide > 320) {
                        val scale = 320f / maxSide.toFloat()
                        decoder.setTargetSize(
                            (info.size.width * scale).toInt().coerceAtLeast(1),
                            (info.size.height * scale).toInt().coerceAtLeast(1)
                        )
                    }
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                openStream(context, uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                val maxSide = max(bounds.outWidth, bounds.outHeight)
                var sample = 1
                while (maxSide / sample > 320) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                openStream(context, uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            }
        }.getOrNull()
    }

    private fun openStream(context: Context, uri: Uri) =
        if (uri.scheme == "file" && uri.path != null) {
            File(uri.path!!).inputStream()
        } else {
            context.contentResolver.openInputStream(uri)
        }

    private fun centerCropAndRound(
        source: Bitmap,
        targetW: Int,
        targetH: Int,
        cornerRadiusPx: Float
    ): Bitmap {
        val output = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rectF = RectF(0f, 0f, targetW.toFloat(), targetH.toFloat())
        canvas.drawRoundRect(rectF, cornerRadiusPx, cornerRadiusPx, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)

        val scale = max(
            targetW.toFloat() / source.width.toFloat(),
            targetH.toFloat() / source.height.toFloat()
        )
        val srcW = (targetW / scale).toInt().coerceIn(1, source.width)
        val srcH = (targetH / scale).toInt().coerceIn(1, source.height)
        val srcLeft = ((source.width - srcW) / 2).coerceAtLeast(0)
        val srcTop = ((source.height - srcH) / 2).coerceAtLeast(0)
        val srcRect = Rect(srcLeft, srcTop, min(source.width, srcLeft + srcW), min(source.height, srcTop + srcH))
        val dstRect = Rect(0, 0, targetW, targetH)
        canvas.drawBitmap(source, srcRect, dstRect, paint)
        return output
    }
}
