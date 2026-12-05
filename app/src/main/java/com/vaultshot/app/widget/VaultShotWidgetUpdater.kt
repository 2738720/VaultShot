package com.vaultshot.app.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Triggers automatic updates across all active VaultShot Home Screen Widgets
 * whenever new media is indexed or an item is updated/deleted.
 */
object VaultShotWidgetUpdater {

    private val providerClasses = listOf(
        VaultShotSearchWidgetProvider::class.java,
        ExpiringNextWidgetProvider::class.java,
        LatestMediaWidgetProvider::class.java
    )

    fun requestRefreshAll(context: Context) {
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext)
        providerClasses.forEach { providerClass ->
            runCatching {
                val component = ComponentName(appContext, providerClass)
                val ids = manager.getAppWidgetIds(component)
                if (ids.isNotEmpty()) {
                    val intent = Intent(appContext, providerClass).apply {
                        action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                    }
                    appContext.sendBroadcast(intent)
                }
            }
        }
    }
}
