package com.example

import android.app.Application
import com.example.data.local.VaultShotDatabase
import com.example.data.preferences.VaultPreferences
import com.example.data.repository.ScreenshotRepository
import com.example.domain.ai.HeuristicScreenshotAnalyzer
import com.example.domain.ai.LiteRtLmAnalyzer
import com.example.domain.demo.DemoScreenshotGenerator
import com.example.domain.media.MediaStoreScreenshotScanner
import com.example.domain.models.DeviceCapabilityDetector
import com.example.domain.models.ModelDownloadManager
import com.example.domain.ocr.MlKitOcrEngine
import com.example.domain.worker.ReminderScheduler
import com.example.domain.worker.ScreenshotIndexWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class AppContainer(application: Application) {
    val database: VaultShotDatabase = VaultShotDatabase.getInstance(application)
    val preferences: VaultPreferences = VaultPreferences(application)
    val ocrEngine: MlKitOcrEngine = MlKitOcrEngine(application)
    val aiAnalyzer: LiteRtLmAnalyzer = LiteRtLmAnalyzer(
        context = application,
        fallback = HeuristicScreenshotAnalyzer()
    )
    val mediaScanner: MediaStoreScreenshotScanner = MediaStoreScreenshotScanner(application)
    val demoGenerator: DemoScreenshotGenerator = DemoScreenshotGenerator(application)
    val deviceCapabilityDetector: DeviceCapabilityDetector = DeviceCapabilityDetector(application)

    val repository: ScreenshotRepository = ScreenshotRepository(
        context = application,
        dao = database.screenshotDao(),
        preferences = preferences,
        ocrEngine = ocrEngine,
        aiAnalyzer = aiAnalyzer,
        mediaScanner = mediaScanner,
        demoGenerator = demoGenerator
    )
}

class VaultShotApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        ReminderScheduler.ensureChannel(this)
        ModelDownloadManager.ensureChannel(this)

        appScope.launch {
            val settings = container.preferences.settingsFlow.first()
            ScreenshotIndexWorker.schedulePeriodic(
                context = this@VaultShotApplication,
                enabled = settings.autoIndexEnabled,
                requiresCharging = settings.chargeOnlyIndexing
            )
            container.repository.applyExpiredHandlingPolicy()
            container.repository.restoreSavedModelIfPresent()
            container.repository.refreshDownloadedModels()
        }
    }
}
