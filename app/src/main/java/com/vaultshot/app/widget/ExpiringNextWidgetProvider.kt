package com.vaultshot.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.view.View
import android.widget.RemoteViews
import com.vaultshot.app.R
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.local.VaultShotDatabase
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 4x2 "Expiring Next" widget:
 * Displays up to 3 upcoming expiring items from Room with countdown badges (e.g. "2d left").
 * Tapping any row opens that item's Detail screen. Shows "All caught up" when empty.
 */
class ExpiringNextWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val nowMillis = System.currentTimeMillis()
                val dao = VaultShotDatabase.getInstance(appContext).screenshotDao()
                val upcoming = dao.getUpcomingExpiringOnce(nowMillis = nowMillis, limit = 3)

                appWidgetIds.forEach { widgetId ->
                    val views = buildViews(appContext, widgetId, upcoming, nowMillis)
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
        items: List<ScreenshotEntity>,
        nowMillis: Long
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_expiring_next)

        views.setOnClickPendingIntent(
            R.id.widget_expiring_header,
            WidgetDeepLinks.openExpiringPendingIntent(context, requestCode = 3000 + widgetId)
        )

        if (items.isEmpty()) {
            views.setViewVisibility(R.id.widget_expiring_count, View.GONE)
            views.setViewVisibility(R.id.widget_expiring_empty, View.VISIBLE)
            views.setViewVisibility(R.id.widget_expiring_list, View.GONE)
            views.setOnClickPendingIntent(
                R.id.widget_expiring_empty,
                WidgetDeepLinks.openExpiringPendingIntent(context, requestCode = 3050 + widgetId)
            )
            return views
        }

        views.setViewVisibility(R.id.widget_expiring_count, View.VISIBLE)
        views.setTextViewText(R.id.widget_expiring_count, items.size.toString())
        views.setViewVisibility(R.id.widget_expiring_empty, View.GONE)
        views.setViewVisibility(R.id.widget_expiring_list, View.VISIBLE)

        val rowSlots = listOf(
            RowSlot(R.id.widget_expiring_row_1, R.id.widget_expiring_title_1, R.id.widget_expiring_category_1, R.id.widget_expiring_badge_1),
            RowSlot(R.id.widget_expiring_row_2, R.id.widget_expiring_title_2, R.id.widget_expiring_category_2, R.id.widget_expiring_badge_2),
            RowSlot(R.id.widget_expiring_row_3, R.id.widget_expiring_title_3, R.id.widget_expiring_category_3, R.id.widget_expiring_badge_3)
        )

        rowSlots.forEachIndexed { index, slot ->
            val item = items.getOrNull(index)
            if (item == null) {
                views.setViewVisibility(slot.rowId, View.GONE)
            } else {
                views.setViewVisibility(slot.rowId, View.VISIBLE)
                val title = item.expirationLabel?.takeIf { it.isNotBlank() }
                    ?: item.aiSummary.takeIf { it.isNotBlank() }
                    ?: item.displayName
                val subtitle = item.categoryEnum.displayName
                val countdown = formatCountdownBadge(item.expirationDateMillis ?: nowMillis, nowMillis)

                views.setTextViewText(slot.titleId, title)
                views.setTextViewText(slot.categoryId, subtitle)
                views.setTextViewText(slot.badgeId, countdown)
                views.setOnClickPendingIntent(
                    slot.rowId,
                    WidgetDeepLinks.openDetailPendingIntent(
                        context = context,
                        screenshotId = item.id,
                        requestCode = 3100 + widgetId * 10 + index
                    )
                )
            }
        }

        return views
    }

    private fun formatCountdownBadge(expiryMillis: Long, nowMillis: Long): String {
        val diff = (expiryMillis - nowMillis).coerceAtLeast(0L)
        val hours = TimeUnit.MILLISECONDS.toHours(diff)
        val days = TimeUnit.MILLISECONDS.toDays(diff)
        return when {
            hours < 1L -> "<1h left"
            hours < 24L -> "${hours}h left"
            days == 1L -> "1d left"
            else -> "${days}d left"
        }
    }

    private data class RowSlot(
        val rowId: Int,
        val titleId: Int,
        val categoryId: Int,
        val badgeId: Int
    )
}
