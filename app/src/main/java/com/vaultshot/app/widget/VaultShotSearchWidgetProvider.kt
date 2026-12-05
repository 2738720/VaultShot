package com.vaultshot.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import com.vaultshot.app.R

/**
 * 4x1 "VaultShot Search" pill widget:
 * - Tapping the search bar opens VaultShot directly into the active Search bar.
 * - Tapping the lock icon on the right jumps straight into the Biometric Lockbox.
 */
class VaultShotSearchWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { widgetId ->
            val views = RemoteViews(context.packageName, R.layout.widget_vaultshot_search)
            views.setOnClickPendingIntent(
                R.id.widget_search_bar_area,
                WidgetDeepLinks.openSearchPendingIntent(context, requestCode = 1001 + widgetId)
            )
            views.setOnClickPendingIntent(
                R.id.widget_lockbox_button,
                WidgetDeepLinks.openLockboxPendingIntent(context, requestCode = 2001 + widgetId)
            )
            appWidgetManager.updateAppWidget(widgetId, views)
        }
    }
}
