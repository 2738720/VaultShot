package com.vaultshot.app

import android.app.Application
import com.vaultshot.app.data.local.VaultShotDatabase
import com.vaultshot.app.data.preferences.VaultPreferences
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.ai.CloudAiClient
import com.vaultshot.app.domain.ai.HeuristicScreenshotAnalyzer
import com.vaultshot.app.domain.media.MediaStoreScreenshotScanner
import com.vaultshot.app.domain.ocr.MlKitImageLabeler
import com.vaultshot.app.domain.ocr.MlKitOcrEngine
import com.vaultshot.app.domain.share.ExifStripper
import com.vaultshot.app.domain.share.ShareLinkManager
import com.vaultshot.app.domain.backup.BackupMediaCompressor
import com.vaultshot.app.domain.backup.CloudBackupCredentialStore
import com.vaultshot.app.domain.backup.GoogleDriveOAuthManager
import com.vaultshot.app.domain.update.GitHubUpdateManager
import com.vaultshot.app.domain.worker.CloudAiIndexManager
import com.vaultshot.app.domain.worker.CloudBackupManager
import com.vaultshot.app.domain.worker.MediaIndexWorker
import com.vaultshot.app.domain.worker.PeopleClusterWorker
import com.vaultshot.app.domain.worker.ReminderScheduler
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
        videoMomentDao = database.videoMomentDao(),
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

    val shareLinkManager: ShareLinkManager = ShareLinkManager(
        context = application,
        preferences = preferences
    )

    val cloudBackupCredentialStore: CloudBackupCredentialStore = CloudBackupCredentialStore(application)

    val googleDriveOAuthManager: GoogleDriveOAuthManager = GoogleDriveOAuthManager(
        context = application,
        credentialStore = cloudBackupCredentialStore,
        preferences = preferences
    )

    val backupMediaCompressor: BackupMediaCompressor = BackupMediaCompressor(application)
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
        CloudBackupManager.ensureChannel(this)
        container.repository.startMediaStoreObserver()

        appScope.launch {
            ExifStripper.cleanupOldFiles(this@VaultShotApplication)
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
            CloudBackupManager.schedulePeriodic(
                context = this@VaultShotApplication,
                enabled = settings.cloudBackupConnected,
                provider = settings.cloudBackupProvider,
                frequency = settings.cloudBackupFrequency,
                wifiOnly = settings.cloudBackupWifiOnly,
                chargingOnly = settings.cloudBackupChargingOnly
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
