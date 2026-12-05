package com.vaultshot.app.data.preferences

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
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.domain.media.DeviceMediaFolder
import java.security.SecureRandom
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.vaultDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "vaultshot_prefs"
)

enum class ExpiredHandlingMode(val label: String, val description: String) {
    KEEP("Keep in Vault", "Leave expired items visible in the Expiring tab"),
    AUTO_ARCHIVE("Auto-Archive", "Move expired screenshots out of the main grid"),
    AUTO_DELETE("Auto-Delete", "Automatically delete expired screenshots")
}

enum class VaultGridLayout(
    val label: String,
    val subtitle: String,
    val columns: Int
) {
    MASONRY_2("Masonry (2-column)", "Original aspect ratios", 2),
    COMFORTABLE_3("Comfortable (3-column)", "Uniform square thumbnails", 3),
    COMPACT_4("Compact (4-column)", "Compact square grid", 4),
    LIST_DETAILS("List (Details)", "Thumbnails with summary and date", 1)
}

enum class BackgroundIndexFrequency(val minutes: Long, val label: String) {
    EVERY_15_MIN(15L, "Every 15 minutes"),
    EVERY_1_HOUR(60L, "Every 1 hour"),
    EVERY_6_HOURS(360L, "Every 6 hours"),
    EVERY_12_HOURS(720L, "Every 12 hours"),
    DAILY(1440L, "Daily")
}

enum class TranslationEngineMode(val label: String, val subtitle: String) {
    AUTO(
        label = "Auto (AI when online, offline fallback)",
        subtitle = "Uses your connected AI provider when online and falls back to offline translation"
    ),
    ON_DEVICE_ONLY(
        label = "On-Device Only",
        subtitle = "Always translate offline using downloaded language packs"
    )
}

enum class AiProviderMode(val title: String, val subtitle: String) {
    GEMINI(
        title = "Free Google Gemini (Recommended)",
        subtitle = "Fast free tier with smart summaries and Ask AI"
    ),
    OTHER_PROVIDER(
        title = "Other Provider (OpenAI / Claude / OpenRouter)",
        subtitle = "Use your own API key for OpenAI, Anthropic, or OpenRouter"
    ),
    OFFLINE_ONLY(
        title = "Offline Only",
        subtitle = "No cloud calls — basic on-device search only"
    )
}

enum class OtherAiProviderPreset(
    val label: String,
    val defaultBaseUrl: String,
    val defaultIndexingModel: String,
    val defaultAskModel: String,
    val keyHint: String
) {
    OPENAI(
        label = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultIndexingModel = "gpt-4.1-mini",
        defaultAskModel = "gpt-4.1",
        keyHint = "sk-..."
    ),
    CLAUDE(
        label = "Claude",
        defaultBaseUrl = "https://api.anthropic.com/v1/messages",
        defaultIndexingModel = "claude-haiku-4-5",
        defaultAskModel = "claude-sonnet-4-5",
        keyHint = "sk-ant-..."
    ),
    OPENROUTER(
        label = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultIndexingModel = "google/gemini-2.5-flash-lite",
        defaultAskModel = "google/gemini-2.5-flash",
        keyHint = "sk-or-..."
    ),
    CUSTOM(
        label = "Custom",
        defaultBaseUrl = "",
        defaultIndexingModel = "gpt-4.1-mini",
        defaultAskModel = "gpt-4.1",
        keyHint = "API key"
    )
}

enum class AiIndexingBatchSizeOption(val value: Int, val label: String) {
    AUTO(0, "Auto (Recommended)"),
    ONE(1, "1"),
    TWO(2, "2"),
    THREE(3, "3"),
    FIVE(5, "5");

    companion object {
        val MANUAL_VALUES = setOf(1, 2, 3, 5)

        fun fromStoredValue(raw: Int?): AiIndexingBatchSizeOption =
            entries.firstOrNull { it.value == raw } ?: AUTO
    }
}

object AiDefaults {
    const val GEMINI_INDEXING_MODEL = "gemini-3.5-flash-lite"
    const val GEMINI_ASK_MODEL = "gemini-3.8-flash"
    const val GEMINI_KEYS_URL = "https://ai.google.dev/gemini-api/docs/api-key"
    const val DEFAULT_INDEXING_BATCH_SIZE = 5
    const val RESTRICTED_INDEXING_BATCH_SIZE = 2

    private val API_KEY_STRIP_REGEX = Regex("[\\s\\r\\n\\t\\u200B\\uFEFF\"'`“”‘’]+")

    fun sanitizeApiKey(raw: String): String {
        return raw.trim().replace(API_KEY_STRIP_REGEX, "")
    }

    fun resolveAutoIndexingBatchSize(baseUrl: String, indexingModel: String): Int {
        val normalizedUrl = baseUrl.trim().lowercase()
        val normalizedModel = indexingModel.trim().lowercase()
        return if (normalizedUrl.contains("groq.com") || normalizedModel.contains("qwen")) {
            RESTRICTED_INDEXING_BATCH_SIZE
        } else {
            DEFAULT_INDEXING_BATCH_SIZE
        }
    }
}

enum class CloudBackupBackendKind {
    GOOGLE_DRIVE,
    S3,
    WEBDAV,
    LOCAL_FOLDER
}

enum class CloudBackupProviderType(
    val label: String,
    val backendKind: CloudBackupBackendKind,
    val defaultEndpointOrUrl: String = "",
    val endpointHint: String = "",
    val defaultRegion: String = "",
    val defaultUsePathStyle: Boolean = true
) {
    GOOGLE_DRIVE(
        label = "Google Drive",
        backendKind = CloudBackupBackendKind.GOOGLE_DRIVE
    ),
    CLOUDFLARE_R2(
        label = "Cloudflare R2",
        backendKind = CloudBackupBackendKind.S3,
        endpointHint = "https://<account_id>.r2.cloudflarestorage.com",
        defaultRegion = "auto",
        defaultUsePathStyle = true
    ),
    BACKBLAZE_B2(
        label = "Backblaze B2",
        backendKind = CloudBackupBackendKind.S3,
        endpointHint = "https://s3.us-west-004.backblazeb2.com",
        defaultRegion = "us-west-004",
        defaultUsePathStyle = true
    ),
    AWS_S3(
        label = "AWS S3",
        backendKind = CloudBackupBackendKind.S3,
        defaultEndpointOrUrl = "https://s3.us-east-1.amazonaws.com",
        endpointHint = "https://s3.<region>.amazonaws.com",
        defaultRegion = "us-east-1",
        defaultUsePathStyle = false
    ),
    WASABI(
        label = "Wasabi",
        backendKind = CloudBackupBackendKind.S3,
        defaultEndpointOrUrl = "https://s3.us-east-1.wasabisys.com",
        endpointHint = "https://s3.<region>.wasabisys.com",
        defaultRegion = "us-east-1",
        defaultUsePathStyle = true
    ),
    DIGITALOCEAN_SPACES(
        label = "DigitalOcean Spaces",
        backendKind = CloudBackupBackendKind.S3,
        endpointHint = "https://<region>.digitaloceanspaces.com",
        defaultRegion = "nyc3",
        defaultUsePathStyle = true
    ),
    HETZNER(
        label = "Hetzner",
        backendKind = CloudBackupBackendKind.S3,
        endpointHint = "https://<region>.your-objectstorage.com",
        defaultRegion = "fsn1",
        defaultUsePathStyle = true
    ),
    STORJ(
        label = "Storj",
        backendKind = CloudBackupBackendKind.S3,
        defaultEndpointOrUrl = "https://gateway.storjshare.io",
        endpointHint = "https://gateway.storjshare.io",
        defaultRegion = "us1",
        defaultUsePathStyle = true
    ),
    MINIO(
        label = "MinIO",
        backendKind = CloudBackupBackendKind.S3,
        endpointHint = "https://minio.example.com:9000",
        defaultRegion = "us-east-1",
        defaultUsePathStyle = true
    ),
    CUSTOM_S3(
        label = "Custom S3",
        backendKind = CloudBackupBackendKind.S3,
        endpointHint = "https://s3.example.com",
        defaultRegion = "us-east-1",
        defaultUsePathStyle = true
    ),
    NEXTCLOUD(
        label = "Nextcloud",
        backendKind = CloudBackupBackendKind.WEBDAV,
        endpointHint = "https://cloud.example.com/remote.php/dav/files/username/"
    ),
    OWNCLOUD(
        label = "ownCloud",
        backendKind = CloudBackupBackendKind.WEBDAV,
        endpointHint = "https://owncloud.example.com/remote.php/dav/files/username/"
    ),
    KOOFR(
        label = "Koofr",
        backendKind = CloudBackupBackendKind.WEBDAV,
        defaultEndpointOrUrl = "https://app.koofr.net/dav/Koofr",
        endpointHint = "https://app.koofr.net/dav/Koofr"
    ),
    PCLOUD(
        label = "pCloud",
        backendKind = CloudBackupBackendKind.WEBDAV,
        defaultEndpointOrUrl = "https://webdav.pcloud.com",
        endpointHint = "https://webdav.pcloud.com (or https://ewebdav.pcloud.com)"
    ),
    SYNOLOGY_NAS(
        label = "Synology NAS",
        backendKind = CloudBackupBackendKind.WEBDAV,
        endpointHint = "https://nas.example.com:5006"
    ),
    CUSTOM_WEBDAV(
        label = "Custom WebDAV",
        backendKind = CloudBackupBackendKind.WEBDAV,
        endpointHint = "https://dav.example.com/webdav"
    ),
    LOCAL_FOLDER(
        label = "Local / External Folder",
        backendKind = CloudBackupBackendKind.LOCAL_FOLDER
    )
}

enum class CloudBackupQuality(val label: String, val description: String) {
    ORIGINAL(
        label = "Original Quality",
        description = "Full resolution, untouched files."
    ),
    STORAGE_SAVER(
        label = "Storage Saver",
        description = "Smartly compresses photos & videos to save 50–70% cloud space with virtually no visible quality loss."
    )
}

enum class CloudBackupFrequency(val minutes: Long, val label: String) {
    OFF(0L, "Off (Manual only)"),
    EVERY_6_HOURS(360L, "Every 6 hours"),
    DAILY(1440L, "Daily"),
    WEEKLY(10080L, "Weekly")
}

data class FolderSelectionUpdate(
    val galleryBucketIds: Set<String>,
    val galleryFolderNames: Set<String>,
    val aiAnalyzedBucketIds: Set<String>
)

data class VaultSettingsState(
    val hasCompletedInitialSetup: Boolean = false,
    val indexScreenshots: Boolean = true,
    val indexAllPhotos: Boolean = false,
    val indexVideos: Boolean = false,
    val peopleGroupingEnabled: Boolean = true,
    val lockboxAutoPromptEnabled: Boolean = true,
    val gridLayout: VaultGridLayout = VaultGridLayout.MASONRY_2,
    val groupByDate: Boolean = false,
    val autoIndexEnabled: Boolean = true,
    val indexFrequency: BackgroundIndexFrequency = BackgroundIndexFrequency.EVERY_1_HOUR,
    val chargeOnlyIndexing: Boolean = false,
    val pauseOnLowBattery: Boolean = true,
    val expiredHandlingMode: ExpiredHandlingMode = ExpiredHandlingMode.KEEP,
    val defaultReminderLeadHours: Int = 24,
    val darkModeEnabled: Boolean = true,
    val dynamicColorEnabled: Boolean = false,
    val floatingBottomBarEnabled: Boolean = true,
    val lastScanMillis: Long = 0L,
    val translateWifiOnly: Boolean = false,
    val translationEngineMode: TranslationEngineMode = TranslationEngineMode.AUTO,
    val useMonitoredFolders: Boolean = false,
    val monitoredBucketIds: Set<String> = emptySet(),
    val monitoredFolderNames: Set<String> = emptySet(),
    val useAiAnalyzedFolders: Boolean = false,
    val aiAnalyzedBucketIds: Set<String> = emptySet(),
    val autoCheckUpdates: Boolean = true,
    val skippedUpdateVersion: String = "",
    val aiProviderMode: AiProviderMode = AiProviderMode.OFFLINE_ONLY,
    val otherAiProviderPreset: OtherAiProviderPreset = OtherAiProviderPreset.OPENAI,
    val aiApiKey: String = "",
    val aiConnectionVerified: Boolean = false,
    val aiIndexingModel: String = AiDefaults.GEMINI_INDEXING_MODEL,
    val aiAskModel: String = AiDefaults.GEMINI_ASK_MODEL,
    val aiCustomBaseUrl: String = "",
    val aiIndexingBatchSize: Int = AiIndexingBatchSizeOption.AUTO.value,
    val smartAiIndexingEnabled: Boolean = false,
    val dismissedVaultAiBanner: Boolean = false,
    val purgedLegacyHeuristicDeadlines: Boolean = false,
    val hasSeenSwipeLockTip: Boolean = false,
    val spaceSaverOptimizedSignatures: Set<String> = emptySet(),
    val cloudBackupProvider: CloudBackupProviderType = CloudBackupProviderType.GOOGLE_DRIVE,
    val cloudBackupConnected: Boolean = false,
    val cloudBackupConnectedLabel: String = "",
    val cloudBackupQuality: CloudBackupQuality = CloudBackupQuality.ORIGINAL,
    val cloudBackupFrequency: CloudBackupFrequency = CloudBackupFrequency.OFF,
    val cloudBackupWifiOnly: Boolean = true,
    val cloudBackupChargingOnly: Boolean = false,
    val cloudBackupIncludeVideos: Boolean = true,
    val cloudBackupExcludeLockbox: Boolean = true,
    val lastCloudBackupMillis: Long = 0L,
    val cloudBackupAccountEmail: String = "",
    val stripExifOnShare: Boolean = true
) {
    val cloudBackupSettingsStatus: String
        get() = if (cloudBackupConnected && cloudBackupConnectedLabel.isNotBlank()) {
            "Connected to $cloudBackupConnectedLabel"
        } else {
            "Not configured"
        }

    val isCloudAiConfigured: Boolean
        get() = aiProviderMode != AiProviderMode.OFFLINE_ONLY && aiApiKey.isNotBlank()

    val aiProviderDisplayLabel: String
        get() = when (aiProviderMode) {
            AiProviderMode.GEMINI -> "Google Gemini"
            AiProviderMode.OTHER_PROVIDER -> otherAiProviderPreset.label
            AiProviderMode.OFFLINE_ONLY -> "Offline Only"
        }

    val effectiveIndexingModel: String
        get() = aiIndexingModel.trim().ifBlank {
            when (aiProviderMode) {
                AiProviderMode.GEMINI -> AiDefaults.GEMINI_INDEXING_MODEL
                AiProviderMode.OTHER_PROVIDER -> otherAiProviderPreset.defaultIndexingModel
                AiProviderMode.OFFLINE_ONLY -> ""
            }
        }

    val effectiveAskModel: String
        get() = aiAskModel.trim().ifBlank {
            when (aiProviderMode) {
                AiProviderMode.GEMINI -> AiDefaults.GEMINI_ASK_MODEL
                AiProviderMode.OTHER_PROVIDER -> otherAiProviderPreset.defaultAskModel
                AiProviderMode.OFFLINE_ONLY -> ""
            }
        }

    fun isShownInGallery(item: ScreenshotEntity): Boolean {
        if (item.isLocked) return false
        if (!useMonitoredFolders) return true
        if (monitoredBucketIds.isEmpty()) return false
        return item.bucketId == null || item.bucketId in monitoredBucketIds
    }

    fun isEligibleForAiIndexing(item: ScreenshotEntity): Boolean {
        if (item.isLocked || item.isArchived || item.isTrashed) return false
        if (!isShownInGallery(item)) return false
        if (item.isVideo && !indexVideos) return false
        if (!useAiAnalyzedFolders) return true
        if (aiAnalyzedBucketIds.isEmpty()) return false
        return item.bucketId == null || item.bucketId in aiAnalyzedBucketIds
    }

    fun resolveGalleryBucketIds(folders: List<DeviceMediaFolder>): Set<String> {
        return when {
            useMonitoredFolders -> monitoredBucketIds
            indexAllPhotos -> folders.map { it.bucketId }.toSet()
            indexScreenshots -> folders.filter { it.isScreenshotsFolder }.map { it.bucketId }.toSet()
            else -> emptySet()
        }
    }

    fun resolveAiAnalyzedBucketIds(folders: List<DeviceMediaFolder>): Set<String> {
        val galleryIds = resolveGalleryBucketIds(folders)
        return if (useAiAnalyzedFolders) {
            aiAnalyzedBucketIds.intersect(galleryIds)
        } else {
            galleryIds
        }
    }

    fun computeUpdatedFolderSelection(
        folders: List<DeviceMediaFolder>,
        targetBucketId: String,
        showInGallery: Boolean? = null,
        aiAnalyze: Boolean? = null
    ): FolderSelectionUpdate {
        val currentGalleryIds = resolveGalleryBucketIds(folders)
        val currentAiIds = resolveAiAnalyzedBucketIds(folders)
        var nextGalleryIds = currentGalleryIds
        var nextAiIds = currentAiIds

        if (showInGallery != null) {
            if (showInGallery) {
                nextGalleryIds = nextGalleryIds + targetBucketId
            } else {
                nextGalleryIds = nextGalleryIds - targetBucketId
                // Enforce dependency: turning Show in Gallery OFF automatically turns AI Analyze OFF
                nextAiIds = nextAiIds - targetBucketId
            }
        }
        if (aiAnalyze != null) {
            if (aiAnalyze) {
                // Enforce dependency: turning AI Analyze ON automatically turns Show in Gallery ON
                nextGalleryIds = nextGalleryIds + targetBucketId
                nextAiIds = nextAiIds + targetBucketId
            } else {
                nextAiIds = nextAiIds - targetBucketId
            }
        }
        nextAiIds = nextAiIds.intersect(nextGalleryIds)
        val nextFolderNames = folders
            .filter { it.bucketId in nextGalleryIds }
            .map { it.displayName }
            .toSet()
        return FolderSelectionUpdate(
            galleryBucketIds = nextGalleryIds,
            galleryFolderNames = nextFolderNames,
            aiAnalyzedBucketIds = nextAiIds
        )
    }
}

class VaultPreferences(private val context: Context) {

    private object Keys {
        val HAS_COMPLETED_INITIAL_SETUP = booleanPreferencesKey("has_completed_initial_setup")
        val INDEX_SCREENSHOTS = booleanPreferencesKey("index_screenshots")
        val INDEX_ALL_PHOTOS = booleanPreferencesKey("index_all_photos")
        val INDEX_VIDEOS = booleanPreferencesKey("index_videos")
        val PEOPLE_GROUPING_ENABLED = booleanPreferencesKey("people_grouping_enabled")
        val LOCKBOX_AUTO_PROMPT = booleanPreferencesKey("lockbox_auto_prompt_enabled")
        val VAULT_GRID_LAYOUT = stringPreferencesKey("vault_grid_layout")
        val GROUP_BY_DATE = booleanPreferencesKey("vault_group_by_date")
        val AUTO_INDEX = booleanPreferencesKey("auto_index_enabled")
        val INDEX_FREQUENCY = stringPreferencesKey("background_index_frequency")
        val CHARGE_ONLY = booleanPreferencesKey("charge_only_indexing")
        val PAUSE_ON_LOW_BATTERY = booleanPreferencesKey("pause_on_low_battery")
        val EXPIRED_MODE = stringPreferencesKey("expired_handling_mode")
        val REMINDER_LEAD_HOURS = intPreferencesKey("default_reminder_lead_hours")
        val DARK_MODE = booleanPreferencesKey("dark_mode_enabled")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color_enabled")
        val FLOATING_BOTTOM_BAR = booleanPreferencesKey("floating_bottom_bar_enabled")
        val LAST_SCAN_MILLIS = longPreferencesKey("last_scan_millis")
        val TRANSLATE_WIFI_ONLY = booleanPreferencesKey("translate_wifi_only")
        val TRANSLATION_ENGINE_MODE = stringPreferencesKey("translation_engine_mode")
        val USE_MONITORED_FOLDERS = booleanPreferencesKey("use_monitored_folders")
        val MONITORED_BUCKET_IDS = stringSetPreferencesKey("monitored_bucket_ids")
        val MONITORED_FOLDER_NAMES = stringSetPreferencesKey("monitored_folder_names")
        val USE_AI_ANALYZED_FOLDERS = booleanPreferencesKey("use_ai_analyzed_folders")
        val AI_ANALYZED_BUCKET_IDS = stringSetPreferencesKey("ai_analyzed_bucket_ids")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val SKIPPED_UPDATE_VERSION = stringPreferencesKey("skipped_update_version")

        val AI_PROVIDER_MODE = stringPreferencesKey("ai_provider_mode")
        val OTHER_AI_PROVIDER_PRESET = stringPreferencesKey("other_ai_provider_preset")
        val AI_API_KEY = stringPreferencesKey("ai_api_key")
        val AI_CONNECTION_VERIFIED = booleanPreferencesKey("ai_connection_verified")
        val AI_INDEXING_MODEL = stringPreferencesKey("ai_indexing_model")
        val AI_ASK_MODEL = stringPreferencesKey("ai_ask_model")
        val AI_CUSTOM_BASE_URL = stringPreferencesKey("ai_custom_base_url")
        val AI_INDEXING_BATCH_SIZE = intPreferencesKey("ai_indexing_batch_size")
        val SMART_AI_INDEXING_ENABLED = booleanPreferencesKey("smart_ai_indexing_enabled")
        val DISMISSED_VAULT_AI_BANNER = booleanPreferencesKey("dismissed_vault_ai_banner")
        val PURGED_LEGACY_HEURISTIC_DEADLINES = booleanPreferencesKey("purged_legacy_heuristic_deadlines")
        val HAS_SEEN_SWIPE_LOCK_TIP = booleanPreferencesKey("has_seen_swipe_lock_tip")
        val STORAGE_TO_VISITOR_TOKEN = stringPreferencesKey("storage_to_visitor_token")
        val SPACE_SAVER_OPTIMIZED_SIGNATURES = stringSetPreferencesKey("space_saver_optimized_signatures")

        val CLOUD_BACKUP_PROVIDER = stringPreferencesKey("cloud_backup_provider")
        val CLOUD_BACKUP_CONNECTED = booleanPreferencesKey("cloud_backup_connected")
        val CLOUD_BACKUP_CONNECTED_LABEL = stringPreferencesKey("cloud_backup_connected_label")
        val CLOUD_BACKUP_QUALITY = stringPreferencesKey("cloud_backup_quality")
        val CLOUD_BACKUP_FREQUENCY = stringPreferencesKey("cloud_backup_frequency")
        val CLOUD_BACKUP_WIFI_ONLY = booleanPreferencesKey("cloud_backup_wifi_only")
        val CLOUD_BACKUP_CHARGING_ONLY = booleanPreferencesKey("cloud_backup_charging_only")
        val CLOUD_BACKUP_INCLUDE_VIDEOS = booleanPreferencesKey("cloud_backup_include_videos")
        val CLOUD_BACKUP_EXCLUDE_LOCKBOX = booleanPreferencesKey("cloud_backup_exclude_lockbox")
        val LAST_CLOUD_BACKUP_MILLIS = longPreferencesKey("last_cloud_backup_millis")
        val CLOUD_BACKUP_ACCOUNT_EMAIL = stringPreferencesKey("cloud_backup_account_email")
        val STRIP_EXIF_ON_SHARE = booleanPreferencesKey("strip_exif_on_share")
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
        val aiModeName = prefs[Keys.AI_PROVIDER_MODE] ?: AiProviderMode.OFFLINE_ONLY.name
        val aiMode = AiProviderMode.entries.firstOrNull { it.name == aiModeName }
            ?: AiProviderMode.OFFLINE_ONLY
        val otherPresetName = prefs[Keys.OTHER_AI_PROVIDER_PRESET] ?: OtherAiProviderPreset.OPENAI.name
        val otherPreset = OtherAiProviderPreset.entries.firstOrNull { it.name == otherPresetName }
            ?: OtherAiProviderPreset.OPENAI
        val translationEngineName = prefs[Keys.TRANSLATION_ENGINE_MODE] ?: TranslationEngineMode.AUTO.name
        val translationEngineMode = TranslationEngineMode.entries.firstOrNull { it.name == translationEngineName }
            ?: TranslationEngineMode.AUTO
        val backupProviderName = prefs[Keys.CLOUD_BACKUP_PROVIDER] ?: CloudBackupProviderType.GOOGLE_DRIVE.name
        val backupProvider = CloudBackupProviderType.entries.firstOrNull { it.name == backupProviderName }
            ?: CloudBackupProviderType.GOOGLE_DRIVE
        val backupQualityName = prefs[Keys.CLOUD_BACKUP_QUALITY] ?: CloudBackupQuality.ORIGINAL.name
        val backupQuality = CloudBackupQuality.entries.firstOrNull { it.name == backupQualityName }
            ?: CloudBackupQuality.ORIGINAL
        val backupFreqName = prefs[Keys.CLOUD_BACKUP_FREQUENCY] ?: CloudBackupFrequency.OFF.name
        val backupFreq = CloudBackupFrequency.entries.firstOrNull { it.name == backupFreqName }
            ?: CloudBackupFrequency.OFF

        VaultSettingsState(
            hasCompletedInitialSetup = prefs[Keys.HAS_COMPLETED_INITIAL_SETUP] ?: false,
            indexScreenshots = prefs[Keys.INDEX_SCREENSHOTS] ?: true,
            indexAllPhotos = prefs[Keys.INDEX_ALL_PHOTOS] ?: false,
            indexVideos = prefs[Keys.INDEX_VIDEOS] ?: false,
            peopleGroupingEnabled = prefs[Keys.PEOPLE_GROUPING_ENABLED] ?: true,
            lockboxAutoPromptEnabled = prefs[Keys.LOCKBOX_AUTO_PROMPT] ?: true,
            gridLayout = layout,
            groupByDate = prefs[Keys.GROUP_BY_DATE] ?: false,
            autoIndexEnabled = prefs[Keys.AUTO_INDEX] ?: true,
            indexFrequency = freq,
            chargeOnlyIndexing = prefs[Keys.CHARGE_ONLY] ?: false,
            pauseOnLowBattery = prefs[Keys.PAUSE_ON_LOW_BATTERY] ?: true,
            expiredHandlingMode = mode,
            defaultReminderLeadHours = prefs[Keys.REMINDER_LEAD_HOURS] ?: 24,
            darkModeEnabled = prefs[Keys.DARK_MODE] ?: true,
            dynamicColorEnabled = prefs[Keys.DYNAMIC_COLOR] ?: false,
            floatingBottomBarEnabled = prefs[Keys.FLOATING_BOTTOM_BAR] ?: true,
            lastScanMillis = prefs[Keys.LAST_SCAN_MILLIS] ?: 0L,
            translateWifiOnly = prefs[Keys.TRANSLATE_WIFI_ONLY] ?: false,
            translationEngineMode = translationEngineMode,
            useMonitoredFolders = prefs[Keys.USE_MONITORED_FOLDERS] ?: false,
            monitoredBucketIds = prefs[Keys.MONITORED_BUCKET_IDS] ?: emptySet(),
            monitoredFolderNames = prefs[Keys.MONITORED_FOLDER_NAMES] ?: emptySet(),
            useAiAnalyzedFolders = prefs[Keys.USE_AI_ANALYZED_FOLDERS] ?: false,
            aiAnalyzedBucketIds = prefs[Keys.AI_ANALYZED_BUCKET_IDS] ?: emptySet(),
            autoCheckUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: true,
            skippedUpdateVersion = prefs[Keys.SKIPPED_UPDATE_VERSION] ?: "",
            aiProviderMode = aiMode,
            otherAiProviderPreset = otherPreset,
            aiApiKey = AiDefaults.sanitizeApiKey(prefs[Keys.AI_API_KEY] ?: ""),
            aiConnectionVerified = prefs[Keys.AI_CONNECTION_VERIFIED] ?: false,
            aiIndexingModel = prefs[Keys.AI_INDEXING_MODEL] ?: AiDefaults.GEMINI_INDEXING_MODEL,
            aiAskModel = prefs[Keys.AI_ASK_MODEL] ?: AiDefaults.GEMINI_ASK_MODEL,
            aiCustomBaseUrl = prefs[Keys.AI_CUSTOM_BASE_URL] ?: "",
            aiIndexingBatchSize = AiIndexingBatchSizeOption.fromStoredValue(
                prefs[Keys.AI_INDEXING_BATCH_SIZE]
            ).value,
            smartAiIndexingEnabled = prefs[Keys.SMART_AI_INDEXING_ENABLED] ?: false,
            dismissedVaultAiBanner = prefs[Keys.DISMISSED_VAULT_AI_BANNER] ?: false,
            purgedLegacyHeuristicDeadlines = prefs[Keys.PURGED_LEGACY_HEURISTIC_DEADLINES] ?: false,
            hasSeenSwipeLockTip = prefs[Keys.HAS_SEEN_SWIPE_LOCK_TIP] ?: false,
            spaceSaverOptimizedSignatures = prefs[Keys.SPACE_SAVER_OPTIMIZED_SIGNATURES] ?: emptySet(),
            cloudBackupProvider = backupProvider,
            cloudBackupConnected = prefs[Keys.CLOUD_BACKUP_CONNECTED] ?: false,
            cloudBackupConnectedLabel = prefs[Keys.CLOUD_BACKUP_CONNECTED_LABEL] ?: "",
            cloudBackupQuality = backupQuality,
            cloudBackupFrequency = backupFreq,
            cloudBackupWifiOnly = prefs[Keys.CLOUD_BACKUP_WIFI_ONLY] ?: true,
            cloudBackupChargingOnly = prefs[Keys.CLOUD_BACKUP_CHARGING_ONLY] ?: false,
            cloudBackupIncludeVideos = prefs[Keys.CLOUD_BACKUP_INCLUDE_VIDEOS] ?: true,
            cloudBackupExcludeLockbox = prefs[Keys.CLOUD_BACKUP_EXCLUDE_LOCKBOX] ?: true,
            lastCloudBackupMillis = prefs[Keys.LAST_CLOUD_BACKUP_MILLIS] ?: 0L,
            cloudBackupAccountEmail = prefs[Keys.CLOUD_BACKUP_ACCOUNT_EMAIL] ?: "",
            stripExifOnShare = prefs[Keys.STRIP_EXIF_ON_SHARE] ?: true
        )
    }

    suspend fun setHasCompletedInitialSetup(completed: Boolean) {
        context.vaultDataStore.edit { it[Keys.HAS_COMPLETED_INITIAL_SETUP] = completed }
    }

    suspend fun setIndexScreenshots(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.INDEX_SCREENSHOTS] = enabled }
    }

    suspend fun setIndexAllPhotos(enabled: Boolean) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.INDEX_ALL_PHOTOS] = enabled
            if (enabled) {
                prefs[Keys.USE_MONITORED_FOLDERS] = false
                prefs[Keys.MONITORED_BUCKET_IDS] = emptySet()
                prefs[Keys.MONITORED_FOLDER_NAMES] = emptySet()
            }
        }
    }

    suspend fun setIndexVideos(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.INDEX_VIDEOS] = enabled }
    }

    suspend fun setPeopleGroupingEnabled(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.PEOPLE_GROUPING_ENABLED] = enabled }
    }

    suspend fun setLockboxAutoPromptEnabled(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.LOCKBOX_AUTO_PROMPT] = enabled }
    }

    suspend fun setVaultGridLayout(layout: VaultGridLayout) {
        context.vaultDataStore.edit { it[Keys.VAULT_GRID_LAYOUT] = layout.name }
    }

    suspend fun setGroupByDate(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.GROUP_BY_DATE] = enabled }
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

    suspend fun setFloatingBottomBarEnabled(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.FLOATING_BOTTOM_BAR] = enabled }
    }

    suspend fun setLastScanMillis(millis: Long) {
        context.vaultDataStore.edit { it[Keys.LAST_SCAN_MILLIS] = millis }
    }

    suspend fun setTranslateWifiOnly(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.TRANSLATE_WIFI_ONLY] = enabled }
    }

    suspend fun setTranslationEngineMode(mode: TranslationEngineMode) {
        context.vaultDataStore.edit { it[Keys.TRANSLATION_ENGINE_MODE] = mode.name }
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
            if (!useCustomFilter) {
                prefs[Keys.USE_AI_ANALYZED_FOLDERS] = false
                prefs[Keys.AI_ANALYZED_BUCKET_IDS] = emptySet()
            } else if (prefs[Keys.USE_AI_ANALYZED_FOLDERS] == true) {
                val existingAiIds = prefs[Keys.AI_ANALYZED_BUCKET_IDS] ?: emptySet()
                prefs[Keys.AI_ANALYZED_BUCKET_IDS] = existingAiIds.intersect(bucketIds)
            }
        }
    }

    suspend fun setFoldersAndAiAnalysis(
        useCustomGalleryFilter: Boolean,
        galleryBucketIds: Set<String>,
        galleryFolderNames: Set<String>,
        useCustomAiFilter: Boolean,
        aiAnalyzedBucketIds: Set<String>
    ) {
        val enforcedAiBucketIds = if (useCustomGalleryFilter) {
            aiAnalyzedBucketIds.intersect(galleryBucketIds)
        } else {
            aiAnalyzedBucketIds
        }
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.USE_MONITORED_FOLDERS] = useCustomGalleryFilter
            prefs[Keys.MONITORED_BUCKET_IDS] = galleryBucketIds
            prefs[Keys.MONITORED_FOLDER_NAMES] = galleryFolderNames
            prefs[Keys.USE_AI_ANALYZED_FOLDERS] = useCustomAiFilter
            prefs[Keys.AI_ANALYZED_BUCKET_IDS] = enforcedAiBucketIds
        }
    }

    suspend fun setAutoCheckUpdates(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.AUTO_CHECK_UPDATES] = enabled }
    }

    suspend fun setSkippedUpdateVersion(version: String) {
        context.vaultDataStore.edit { it[Keys.SKIPPED_UPDATE_VERSION] = version }
    }

    suspend fun saveAiConfiguration(
        mode: AiProviderMode,
        otherPreset: OtherAiProviderPreset,
        apiKey: String,
        verified: Boolean,
        indexingModel: String,
        askModel: String,
        customBaseUrl: String,
        indexingBatchSize: Int = AiIndexingBatchSizeOption.AUTO.value
    ) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.AI_PROVIDER_MODE] = mode.name
            prefs[Keys.OTHER_AI_PROVIDER_PRESET] = otherPreset.name
            prefs[Keys.AI_API_KEY] = AiDefaults.sanitizeApiKey(apiKey)
            prefs[Keys.AI_CONNECTION_VERIFIED] = verified
            prefs[Keys.AI_INDEXING_MODEL] = indexingModel.trim()
            prefs[Keys.AI_ASK_MODEL] = askModel.trim()
            prefs[Keys.AI_CUSTOM_BASE_URL] = customBaseUrl.trim()
            prefs[Keys.AI_INDEXING_BATCH_SIZE] = AiIndexingBatchSizeOption.fromStoredValue(indexingBatchSize).value
            if (mode == AiProviderMode.OFFLINE_ONLY) {
                prefs[Keys.SMART_AI_INDEXING_ENABLED] = false
            }
            if (verified && mode != AiProviderMode.OFFLINE_ONLY) {
                prefs[Keys.DISMISSED_VAULT_AI_BANNER] = false
            }
        }
    }

    suspend fun setAiIndexingBatchSize(batchSize: Int) {
        context.vaultDataStore.edit {
            it[Keys.AI_INDEXING_BATCH_SIZE] = AiIndexingBatchSizeOption.fromStoredValue(batchSize).value
        }
    }

    suspend fun setSmartAiIndexingEnabled(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.SMART_AI_INDEXING_ENABLED] = enabled }
    }

    suspend fun setDismissedVaultAiBanner(dismissed: Boolean) {
        context.vaultDataStore.edit { it[Keys.DISMISSED_VAULT_AI_BANNER] = dismissed }
    }

    suspend fun setPurgedLegacyHeuristicDeadlines(purged: Boolean) {
        context.vaultDataStore.edit { it[Keys.PURGED_LEGACY_HEURISTIC_DEADLINES] = purged }
    }

    suspend fun setHasSeenSwipeLockTip(seen: Boolean) {
        context.vaultDataStore.edit { it[Keys.HAS_SEEN_SWIPE_LOCK_TIP] = seen }
    }

    suspend fun addSpaceSaverOptimizedSignature(signature: String) {
        if (signature.isBlank()) return
        context.vaultDataStore.edit { prefs ->
            val current = prefs[Keys.SPACE_SAVER_OPTIMIZED_SIGNATURES] ?: emptySet()
            prefs[Keys.SPACE_SAVER_OPTIMIZED_SIGNATURES] = (current + signature).toList().takeLast(1500).toSet()
        }
    }

    suspend fun getOrCreateStorageToVisitorToken(): String {
        val current = context.vaultDataStore.data.first()[Keys.STORAGE_TO_VISITOR_TOKEN]
        if (!current.isNullOrBlank()) return current

        var generated = ""
        context.vaultDataStore.edit { prefs ->
            val existing = prefs[Keys.STORAGE_TO_VISITOR_TOKEN]
            if (!existing.isNullOrBlank()) {
                generated = existing
            } else {
                generated = generateVisitorToken()
                prefs[Keys.STORAGE_TO_VISITOR_TOKEN] = generated
            }
        }
        return generated
    }

    private fun generateVisitorToken(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString(separator = "") { b -> "%02x".format(b) }
    }

    suspend fun setCloudBackupProvider(provider: CloudBackupProviderType) {
        context.vaultDataStore.edit { it[Keys.CLOUD_BACKUP_PROVIDER] = provider.name }
    }

    suspend fun setCloudBackupConnection(
        provider: CloudBackupProviderType,
        connected: Boolean,
        connectedLabel: String,
        accountEmail: String = ""
    ) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.CLOUD_BACKUP_PROVIDER] = provider.name
            prefs[Keys.CLOUD_BACKUP_CONNECTED] = connected
            prefs[Keys.CLOUD_BACKUP_CONNECTED_LABEL] = connectedLabel
            prefs[Keys.CLOUD_BACKUP_ACCOUNT_EMAIL] = accountEmail
        }
    }

    suspend fun setCloudBackupQuality(quality: CloudBackupQuality) {
        context.vaultDataStore.edit { it[Keys.CLOUD_BACKUP_QUALITY] = quality.name }
    }

    suspend fun setCloudBackupFrequency(frequency: CloudBackupFrequency) {
        context.vaultDataStore.edit { it[Keys.CLOUD_BACKUP_FREQUENCY] = frequency.name }
    }

    suspend fun setCloudBackupWifiOnly(wifiOnly: Boolean) {
        context.vaultDataStore.edit { it[Keys.CLOUD_BACKUP_WIFI_ONLY] = wifiOnly }
    }

    suspend fun setCloudBackupChargingOnly(chargingOnly: Boolean) {
        context.vaultDataStore.edit { it[Keys.CLOUD_BACKUP_CHARGING_ONLY] = chargingOnly }
    }

    suspend fun setCloudBackupIncludeVideos(includeVideos: Boolean) {
        context.vaultDataStore.edit { it[Keys.CLOUD_BACKUP_INCLUDE_VIDEOS] = includeVideos }
    }

    suspend fun setCloudBackupExcludeLockbox(excludeLockbox: Boolean) {
        context.vaultDataStore.edit { it[Keys.CLOUD_BACKUP_EXCLUDE_LOCKBOX] = excludeLockbox }
    }

    suspend fun setLastCloudBackupMillis(millis: Long) {
        context.vaultDataStore.edit { it[Keys.LAST_CLOUD_BACKUP_MILLIS] = millis }
    }

    suspend fun setStripExifOnShare(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.STRIP_EXIF_ON_SHARE] = enabled }
    }
}
