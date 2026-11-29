package com.example.domain.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.VaultShotApplication
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first

class ScreenshotIndexWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? VaultShotApplication ?: return Result.failure()
        val settings = app.container.preferences.settingsFlow.first()
        if (!settings.hasCompletedInitialSetup || !settings.autoIndexEnabled) {
            return Result.success()
        }
        val repo = app.container.repository
        return try {
            repo.scanAndIndexDeviceScreenshots()
            repo.applyExpiredHandlingPolicy()
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        } finally {
            repo.releaseAiEngine()
        }
    }

    companion object {
        private const val PERIODIC_WORK_NAME = "vaultshot_periodic_index"
        private const val IMMEDIATE_WORK_NAME = "vaultshot_immediate_index"

        fun schedulePeriodic(
            context: Context,
            enabled: Boolean,
            repeatIntervalMinutes: Long = 60L,
            requiresCharging: Boolean = false,
            requiresBatteryNotLow: Boolean = true
        ) {
            val manager = WorkManager.getInstance(context)
            if (!enabled) {
                manager.cancelUniqueWork(PERIODIC_WORK_NAME)
                return
            }

            val constraints = Constraints.Builder()
                .setRequiresCharging(requiresCharging)
                .setRequiresBatteryNotLow(requiresBatteryNotLow)
                .build()

            val interval = repeatIntervalMinutes.coerceAtLeast(15L)
            val request = PeriodicWorkRequestBuilder<ScreenshotIndexWorker>(
                repeatInterval = interval,
                repeatIntervalTimeUnit = TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .build()

            manager.enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        fun enqueueImmediate(
            context: Context,
            requiresCharging: Boolean = false,
            requiresBatteryNotLow: Boolean = true
        ) {
            val constraints = Constraints.Builder()
                .setRequiresCharging(requiresCharging)
                .setRequiresBatteryNotLow(requiresBatteryNotLow)
                .build()
            val request = OneTimeWorkRequestBuilder<ScreenshotIndexWorker>()
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                IMMEDIATE_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}
