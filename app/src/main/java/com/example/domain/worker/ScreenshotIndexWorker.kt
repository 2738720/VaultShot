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

class ScreenshotIndexWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? VaultShotApplication ?: return Result.failure()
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
            requiresCharging: Boolean
        ) {
            val manager = WorkManager.getInstance(context)
            if (!enabled) {
                manager.cancelUniqueWork(PERIODIC_WORK_NAME)
                return
            }

            val constraints = Constraints.Builder()
                .setRequiresCharging(requiresCharging)
                .build()

            val request = PeriodicWorkRequestBuilder<ScreenshotIndexWorker>(
                repeatInterval = 1,
                repeatIntervalTimeUnit = TimeUnit.HOURS
            )
                .setConstraints(constraints)
                .build()

            manager.enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        fun enqueueImmediate(context: Context, requiresCharging: Boolean = false) {
            val constraints = Constraints.Builder()
                .setRequiresCharging(requiresCharging)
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
