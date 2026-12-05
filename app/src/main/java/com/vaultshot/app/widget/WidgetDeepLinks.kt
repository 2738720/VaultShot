package com.vaultshot.app.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.vaultshot.app.MainActivity
import com.vaultshot.app.domain.worker.ReminderScheduler
import java.util.UUID

enum class WidgetDeepLinkTarget {
    OPEN_SEARCH,
    OPEN_LOCKBOX,
    OPEN_EXPIRING,
    OPEN_DETAIL,
    OPEN_SHARE_SAFE,
    OPEN_SMART_CROP,
    COPY_LATEST_MEDIA
}

data class WidgetDeepLinkRequest(
    val target: WidgetDeepLinkTarget,
    val screenshotId: Long? = null,
    val nonce: String = UUID.randomUUID().toString()
)

object WidgetDeepLinks {

    const val EXTRA_WIDGET_ACTION = "com.vaultshot.app.vaultshot.EXTRA_WIDGET_ACTION"
    const val EXTRA_WIDGET_ITEM_ID = "com.vaultshot.app.vaultshot.EXTRA_WIDGET_ITEM_ID"

    private const val ACTION_OPEN_SEARCH = "open_search"
    private const val ACTION_OPEN_LOCKBOX = "open_lockbox"
    private const val ACTION_OPEN_EXPIRING = "open_expiring"
    private const val ACTION_OPEN_DETAIL = "open_detail"
    private const val ACTION_OPEN_SHARE_SAFE = "open_share_safe"
    private const val ACTION_OPEN_SMART_CROP = "open_smart_crop"
    private const val ACTION_COPY_LATEST = "copy_latest"

    fun parseIntent(intent: Intent?): WidgetDeepLinkRequest? {
        if (intent == null) return null
        val action = intent.getStringExtra(EXTRA_WIDGET_ACTION)
        val itemId = intent.getLongExtra(EXTRA_WIDGET_ITEM_ID, -1L).takeIf { it > 0L }

        if (!action.isNullOrBlank()) {
            val target = when (action) {
                ACTION_OPEN_SEARCH -> WidgetDeepLinkTarget.OPEN_SEARCH
                ACTION_OPEN_LOCKBOX -> WidgetDeepLinkTarget.OPEN_LOCKBOX
                ACTION_OPEN_EXPIRING -> WidgetDeepLinkTarget.OPEN_EXPIRING
                ACTION_OPEN_DETAIL -> WidgetDeepLinkTarget.OPEN_DETAIL
                ACTION_OPEN_SHARE_SAFE -> WidgetDeepLinkTarget.OPEN_SHARE_SAFE
                ACTION_OPEN_SMART_CROP -> WidgetDeepLinkTarget.OPEN_SMART_CROP
                ACTION_COPY_LATEST -> WidgetDeepLinkTarget.COPY_LATEST_MEDIA
                else -> null
            }
            if (target != null) {
                return WidgetDeepLinkRequest(target = target, screenshotId = itemId)
            }
        }

        // Preserve existing reminder notification deep-link support
        val reminderId = intent.getLongExtra(ReminderScheduler.EXTRA_SCREENSHOT_ID, -1L)
            .takeIf { it > 0L }
        if (reminderId != null) {
            return WidgetDeepLinkRequest(
                target = WidgetDeepLinkTarget.OPEN_DETAIL,
                screenshotId = reminderId
            )
        }
        return null
    }

    fun openSearchPendingIntent(context: Context, requestCode: Int = 1001): PendingIntent =
        buildActivityPendingIntent(context, requestCode, ACTION_OPEN_SEARCH, null)

    fun openLockboxPendingIntent(context: Context, requestCode: Int = 1002): PendingIntent =
        buildActivityPendingIntent(context, requestCode, ACTION_OPEN_LOCKBOX, null)

    fun openExpiringPendingIntent(context: Context, requestCode: Int = 1003): PendingIntent =
        buildActivityPendingIntent(context, requestCode, ACTION_OPEN_EXPIRING, null)

    fun openDetailPendingIntent(
        context: Context,
        screenshotId: Long,
        requestCode: Int
    ): PendingIntent = buildActivityPendingIntent(context, requestCode, ACTION_OPEN_DETAIL, screenshotId)

    fun openShareSafePendingIntent(
        context: Context,
        screenshotId: Long,
        requestCode: Int = 1020
    ): PendingIntent = buildActivityPendingIntent(context, requestCode, ACTION_OPEN_SHARE_SAFE, screenshotId)

    fun openSmartCropPendingIntent(
        context: Context,
        screenshotId: Long,
        requestCode: Int = 1021
    ): PendingIntent = buildActivityPendingIntent(context, requestCode, ACTION_OPEN_SMART_CROP, screenshotId)

    fun copyLatestPendingIntent(
        context: Context,
        screenshotId: Long,
        requestCode: Int = 1022
    ): PendingIntent = buildActivityPendingIntent(context, requestCode, ACTION_COPY_LATEST, screenshotId)

    fun openAppHomePendingIntent(context: Context, requestCode: Int = 1099): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildActivityPendingIntent(
        context: Context,
        requestCode: Int,
        action: String,
        screenshotId: Long?
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            this.action = "com.vaultshot.app.vaultshot.WIDGET_$action"
            putExtra(EXTRA_WIDGET_ACTION, action)
            if (screenshotId != null && screenshotId > 0L) {
                putExtra(EXTRA_WIDGET_ITEM_ID, screenshotId)
            }
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
