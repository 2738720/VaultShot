package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.models.DeviceCapabilityDetector
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.vaultDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "vaultshot_prefs"
)

enum class ExpiredHandlingMode(val label: String, val description: String) {
    KEEP("Keep in Vault", "Leave expired items visible in the Expiring tab"),
    AUTO_ARCHIVE("Auto-Archive", "Move expired screenshots out of the main grid"),
    AUTO_DELETE("Auto-Delete", "Remove expired screenshots from VaultShot index")
}

enum class VaultGridLayout(
    val label: String,
    val subtitle: String,
    val columns: Int
) {
    MASONRY_2("Masonry (2-column)", "Original aspect ratios", 2),
    COMFORTABLE_3("Comfortable (3-column)", "Uniform square thumbnails", 3),
    COMPACT_4("Compact (4-column)", "Dense Google Photos grid", 4)
}

enum class BackgroundIndexFrequency(val minutes: Long, val label: String) {
    EVERY_15_MIN(15L, "Every 15 minutes"),
    EVERY_1_HOUR(60L, "Every 1 hour"),
    EVERY_6_HOURS(360L, "Every 6 hours"),
    EVERY_12_HOURS(720L, "Every 12 hours"),
    DAILY(1440L, "Daily")
}

data class VaultSettingsState(
    val hasCompletedInitialSetup: Boolean = false,
    val indexScreenshots: Boolean = true,
    val indexAllPhotos: Boolean = false,
    val indexVideos: Boolean = false,
    val lockboxAutoPromptEnabled: Boolean = true,
    val gridLayout: VaultGridLayout = VaultGridLayout.MASONRY_2,
    val autoIndexEnabled: Boolean = true,
    val indexFrequency: BackgroundIndexFrequency = BackgroundIndexFrequency.EVERY_1_HOUR,
    val chargeOnlyIndexing: Boolean = false,
    val pauseOnLowBattery: Boolean = true,
    val expiredHandlingMode: ExpiredHandlingMode = ExpiredHandlingMode.KEEP,
    val defaultReminderLeadHours: Int = 24,
    val darkModeEnabled: Boolean = true,
    val dynamicColorEnabled: Boolean = false,
    val installedModelPath: String? = null,
    val installedModelName: String? = null,
    val lastScanMillis: Long = 0L,
    val translateWifiOnly: Boolean = false,
    val lowRamCoolCpuMode: Boolean = true,
    val useMonitoredFolders: Boolean = false,
    val monitoredBucketIds: Set<String> = emptySet(),
    val monitoredFolderNames: Set<String> = emptySet(),
    val autoCheckUpdates: Boolean = true,
    val skippedUpdateVersion: String = ""
)

class VaultPreferences(private val context: Context) {

    private val defaultLowRamCoolCpuMode: Boolean by lazy {
        DeviceCapabilityDetector(context).isLowRamDevice()
    }

    private object Keys {
        val HAS_COMPLETED_INITIAL_SETUP = booleanPreferencesKey("has_completed_initial_setup")
        val INDEX_SCREENSHOTS = booleanPreferencesKey("index_screenshots")
        val INDEX_ALL_PHOTOS = booleanPreferencesKey("index_all_photos")
        val INDEX_VIDEOS = booleanPreferencesKey("index_videos")
        val LOCKBOX_AUTO_PROMPT = booleanPreferencesKey("lockbox_auto_prompt_enabled")
        val VAULT_GRID_LAYOUT = stringPreferencesKey("vault_grid_layout")
        val AUTO_INDEX = booleanPreferencesKey("auto_index_enabled")
        val INDEX_FREQUENCY = stringPreferencesKey("background_index_frequency")
        val CHARGE_ONLY = booleanPreferencesKey("charge_only_indexing")
        val PAUSE_ON_LOW_BATTERY = booleanPreferencesKey("pause_on_low_battery")
        val EXPIRED_MODE = stringPreferencesKey("expired_handling_mode")
        val REMINDER_LEAD_HOURS = intPreferencesKey("default_reminder_lead_hours")
        val DARK_MODE = booleanPreferencesKey("dark_mode_enabled")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color_enabled")
        val MODEL_PATH = stringPreferencesKey("installed_model_path")
        val MODEL_NAME = stringPreferencesKey("installed_model_name")
        val LAST_SCAN_MILLIS = longPreferencesKey("last_scan_millis")
        val TRANSLATE_WIFI_ONLY = booleanPreferencesKey("translate_wifi_only")
        val LOW_RAM_COOL_CPU_MODE = booleanPreferencesKey("low_ram_cool_cpu_mode")
        val USE_MONITORED_FOLDERS = booleanPreferencesKey("use_monitored_folders")
        val MONITORED_BUCKET_IDS = stringSetPreferencesKey("monitored_bucket_ids")
        val MONITORED_FOLDER_NAMES = stringSetPreferencesKey("monitored_folder_names")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val SKIPPED_UPDATE_VERSION = stringPreferencesKey("skipped_update_version")
    }

    val settingsFlow: Flow<VaultSettingsState> = context.vaultDataStore.data.map { prefs ->
        val modeName = prefs[Keys.EXPIRED_MODE] ?: ExpiredHandlingMode.KEEP.name
        val mode = ExpiredHandlingMode.entries.firstOrNull { it.name == modeName }
            ?: ExpiredHandlingMode.KEEP
        val layoutName = prefs[Keys.VAULT_GRID_LAYOUT] ?: VaultGridLayout.MASONRY_2.name
        val layout = VaultGridLayout.entries.firstOrNull { it.name == layoutName }
            ?: VaultGridLayout.MASONRY_2
        val freqName = prefs[Keys.INDEX_FREQUENCY] ?: BackgroundIndexFrequency.EVERY_1_HOUR.name
        val freq = BackgroundIndexFrequency.entries.firstOrNull { it.name == freqName }
            ?: BackgroundIndexFrequency.EVERY_1_HOUR
        VaultSettingsState(
            hasCompletedInitialSetup = prefs[Keys.HAS_COMPLETED_INITIAL_SETUP] ?: false,
            indexScreenshots = prefs[Keys.INDEX_SCREENSHOTS] ?: true,
            indexAllPhotos = prefs[Keys.INDEX_ALL_PHOTOS] ?: false,
            indexVideos = prefs[Keys.INDEX_VIDEOS] ?: false,
            lockboxAutoPromptEnabled = prefs[Keys.LOCKBOX_AUTO_PROMPT] ?: true,
            gridLayout = layout,
            autoIndexEnabled = prefs[Keys.AUTO_INDEX] ?: true,
            indexFrequency = freq,
            chargeOnlyIndexing = prefs[Keys.CHARGE_ONLY] ?: false,
            pauseOnLowBattery = prefs[Keys.PAUSE_ON_LOW_BATTERY] ?: true,
            expiredHandlingMode = mode,
            defaultReminderLeadHours = prefs[Keys.REMINDER_LEAD_HOURS] ?: 24,
            darkModeEnabled = prefs[Keys.DARK_MODE] ?: true,
            dynamicColorEnabled = prefs[Keys.DYNAMIC_COLOR] ?: false,
            installedModelPath = prefs[Keys.MODEL_PATH],
            installedModelName = prefs[Keys.MODEL_NAME],
            lastScanMillis = prefs[Keys.LAST_SCAN_MILLIS] ?: 0L,
            translateWifiOnly = prefs[Keys.TRANSLATE_WIFI_ONLY] ?: false,
            lowRamCoolCpuMode = prefs[Keys.LOW_RAM_COOL_CPU_MODE] ?: defaultLowRamCoolCpuMode,
            useMonitoredFolders = prefs[Keys.USE_MONITORED_FOLDERS] ?: false,
            monitoredBucketIds = prefs[Keys.MONITORED_BUCKET_IDS] ?: emptySet(),
            monitoredFolderNames = prefs[Keys.MONITORED_FOLDER_NAMES] ?: emptySet(),
            autoCheckUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: true,
            skippedUpdateVersion = prefs[Keys.SKIPPED_UPDATE_VERSION] ?: ""
        )
    }

    suspend fun setHasCompletedInitialSetup(completed: Boolean) {
        context.vaultDataStore.edit { it[Keys.HAS_COMPLETED_INITIAL_SETUP] = completed }
    }

    suspend fun setIndexScreenshots(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.INDEX_SCREENSHOTS] = enabled }
    }

    suspend fun setIndexAllPhotos(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.INDEX_ALL_PHOTOS] = enabled }
    }

    suspend fun setIndexVideos(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.INDEX_VIDEOS] = enabled }
    }

    suspend fun setLockboxAutoPromptEnabled(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.LOCKBOX_AUTO_PROMPT] = enabled }
    }

    suspend fun setVaultGridLayout(layout: VaultGridLayout) {
        context.vaultDataStore.edit { it[Keys.VAULT_GRID_LAYOUT] = layout.name }
    }

    suspend fun setAutoIndexEnabled(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.AUTO_INDEX] = enabled }
    }

    suspend fun setBackgroundIndexFrequency(frequency: BackgroundIndexFrequency) {
        context.vaultDataStore.edit { it[Keys.INDEX_FREQUENCY] = frequency.name }
    }

    suspend fun setChargeOnlyIndexing(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.CHARGE_ONLY] = enabled }
    }

    suspend fun setPauseOnLowBattery(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.PAUSE_ON_LOW_BATTERY] = enabled }
    }

    suspend fun setExpiredHandlingMode(mode: ExpiredHandlingMode) {
        context.vaultDataStore.edit { it[Keys.EXPIRED_MODE] = mode.name }
    }

    suspend fun setDefaultReminderLeadHours(hours: Int) {
        context.vaultDataStore.edit { it[Keys.REMINDER_LEAD_HOURS] = hours }
    }

    suspend fun setDarkModeEnabled(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.DARK_MODE] = enabled }
    }

    suspend fun setDynamicColorEnabled(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun setInstalledModel(path: String?, name: String?) {
        context.vaultDataStore.edit { prefs ->
            if (path == null || name == null) {
                prefs.remove(Keys.MODEL_PATH)
                prefs.remove(Keys.MODEL_NAME)
            } else {
                prefs[Keys.MODEL_PATH] = path
                prefs[Keys.MODEL_NAME] = name
            }
        }
    }

    suspend fun setLastScanMillis(millis: Long) {
        context.vaultDataStore.edit { it[Keys.LAST_SCAN_MILLIS] = millis }
    }

    suspend fun setTranslateWifiOnly(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.TRANSLATE_WIFI_ONLY] = enabled }
    }

    suspend fun setLowRamCoolCpuMode(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.LOW_RAM_COOL_CPU_MODE] = enabled }
    }

    suspend fun setMonitoredFolders(
        useCustomFilter: Boolean,
        bucketIds: Set<String>,
        folderNames: Set<String>
    ) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.USE_MONITORED_FOLDERS] = useCustomFilter
            prefs[Keys.MONITORED_BUCKET_IDS] = bucketIds
            prefs[Keys.MONITORED_FOLDER_NAMES] = folderNames
        }
    }

    suspend fun setAutoCheckUpdates(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.AUTO_CHECK_UPDATES] = enabled }
    }

    suspend fun setSkippedUpdateVersion(version: String) {
        context.vaultDataStore.edit { it[Keys.SKIPPED_UPDATE_VERSION] = version }
    }
}
