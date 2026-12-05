package com.vaultshot.app.domain.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.vaultshot.app.MainActivity
import com.vaultshot.app.R
import com.vaultshot.app.data.local.ScreenshotEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object ReminderScheduler {

    const val CHANNEL_ID = "vaultshot_deadlines"
    const val EXTRA_SCREENSHOT_ID = "extra_screenshot_id"
    const val KEY_SCREENSHOT_ID = "screenshot_id"
    const val KEY_TITLE = "title"
    const val KEY_BODY = "body"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.notification_channel_desc)
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    fun scheduleReminder(context: Context, screenshot: ScreenshotEntity, leadHours: Int) {
        val expiryMillis = screenshot.expirationDateMillis ?: return
        val now = System.currentTimeMillis()
        val triggerAt = expiryMillis - leadHours * 3600_000L
        val delayMs = (triggerAt - now).coerceAtLeast(5_000L)

        val dateStr = SimpleDateFormat("MMM d", Locale.US).format(Date(expiryMillis))
        val title = "${screenshot.expirationLabel ?: "Upcoming Deadline"} • $dateStr"
        val body = screenshot.aiSummary

        val input = Data.Builder()
            .putLong(KEY_SCREENSHOT_ID, screenshot.id)
            .putString(KEY_TITLE, title)
            .putString(KEY_BODY, body)
            .build()

        val request = OneTimeWorkRequestBuilder<ReminderNotificationWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setInputData(input)
            .addTag(workNameFor(screenshot.id))
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            workNameFor(screenshot.id),
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun cancelReminder(context: Context, screenshotId: Long) {
        WorkManager.getInstance(context).cancelUniqueWork(workNameFor(screenshotId))
    }

    private fun workNameFor(screenshotId: Long): String = "vaultshot_reminder_$screenshotId"
}

class ReminderNotificationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val screenshotId = inputData.getLong(ReminderScheduler.KEY_SCREENSHOT_ID, -1L)
        val title = inputData.getString(ReminderScheduler.KEY_TITLE) ?: "VaultShot Deadline Reminder"
        val body = inputData.getString(ReminderScheduler.KEY_BODY)
            ?: "You have an upcoming screenshot deadline in VaultShot."

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return Result.success()
        }

        ReminderScheduler.ensureChannel(applicationContext)

        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(ReminderScheduler.EXTRA_SCREENSHOT_ID, screenshotId)
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            screenshotId.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(applicationContext, ReminderScheduler.CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(applicationContext)
                .notify(screenshotId.toInt().coerceAtLeast(1000), notification)
        }

        return Result.success()
    }
}
