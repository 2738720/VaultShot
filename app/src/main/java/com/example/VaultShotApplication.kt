package com.example

import android.app.Application
import com.example.data.local.VaultShotDatabase
import com.example.data.preferences.VaultPreferences
import com.example.data.repository.ScreenshotRepository
import com.example.domain.ai.CloudAiClient
import com.example.domain.ai.HeuristicScreenshotAnalyzer
import com.example.domain.media.MediaStoreScreenshotScanner
import com.example.domain.ocr.MlKitImageLabeler
import com.example.domain.ocr.MlKitOcrEngine
import com.example.domain.update.GitHubUpdateManager
import com.example.domain.worker.CloudAiIndexManager
import com.example.domain.worker.MediaIndexWorker
import com.example.domain.worker.PeopleClusterWorker
import com.example.domain.worker.ReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class AppContainer(
    application: Application,
    val appScope: CoroutineScope
) {
    val database: VaultShotDatabase = VaultShotDatabase.getInstance(application)
    val preferences: VaultPreferences = VaultPreferences(application)
    val ocrEngine: MlKitOcrEngine = MlKitOcrEngine(application)
    val imageLabeler: MlKitImageLabeler = MlKitImageLabeler(application)
    val heuristicAnalyzer: HeuristicScreenshotAnalyzer = HeuristicScreenshotAnalyzer()
    val cloudAiClient: CloudAiClient = CloudAiClient()
    val mediaScanner: MediaStoreScreenshotScanner = MediaStoreScreenshotScanner(application)

    val repository: ScreenshotRepository = ScreenshotRepository(
        context = application,
        dao = database.screenshotDao(),
        collectionDao = database.customCollectionDao(),
        personClusterDao = database.personClusterDao(),
        preferences = preferences,
        ocrEngine = ocrEngine,
        imageLabeler = imageLabeler,
        heuristicAnalyzer = heuristicAnalyzer,
        cloudAiClient = cloudAiClient,
        mediaScanner = mediaScanner,
        appScope = appScope
    )

    val updateManager: GitHubUpdateManager = GitHubUpdateManager(
        context = application,
        preferences = preferences,
        appScope = appScope
    )
}

class VaultShotApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this, appScope)
        ReminderScheduler.ensureChannel(this)
        MediaIndexWorker.ensureChannel(this)
        CloudAiIndexManager.ensureChannel(this)
        container.repository.startMediaStoreObserver()

        appScope.launch {
            val settings = container.preferences.settingsFlow.first()
            val hasExistingItems = container.database.screenshotDao().getAllContentUris().isNotEmpty()
            val setupCompleted = if (!settings.hasCompletedInitialSetup && hasExistingItems) {
                container.preferences.setHasCompletedInitialSetup(true)
                true
            } else {
                settings.hasCompletedInitialSetup
            }
            MediaIndexWorker.schedulePeriodic(
                context = this@VaultShotApplication,
                enabled = setupCompleted && settings.autoIndexEnabled,
                repeatIntervalMinutes = settings.indexFrequency.minutes,
                requiresCharging = settings.chargeOnlyIndexing,
                requiresBatteryNotLow = settings.pauseOnLowBattery
            )
            PeopleClusterWorker.schedulePeriodic(
                context = this@VaultShotApplication,
                enabled = setupCompleted && settings.autoIndexEnabled && settings.peopleGroupingEnabled,
                repeatIntervalMinutes = settings.indexFrequency.minutes,
                requiresCharging = settings.chargeOnlyIndexing,
                requiresBatteryNotLow = settings.pauseOnLowBattery
            )
            container.repository.purgeLegacyOnDeviceExpiringItemsIfNeeded()
            container.repository.applyExpiredHandlingPolicy()
            container.repository.pruneFalseHeuristicDeadlines()
            if (setupCompleted) {
                container.repository.syncNewMediaInstant()
                if (settings.peopleGroupingEnabled &&
                    container.database.screenshotDao().getUnscannedPeopleCountOnce() > 0
                ) {
                    PeopleClusterWorker.enqueueImmediate(this@VaultShotApplication)
                }
            }
        }
    }
}
