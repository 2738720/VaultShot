package com.vaultshot.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.translate.OnDeviceTranslateEngine
import com.vaultshot.app.domain.translate.SupportedLanguage
import com.vaultshot.app.domain.translate.TranslateLanguageCatalog
import com.vaultshot.app.domain.translate.TranslationDownloadTimeoutException
import com.google.mlkit.nl.translate.TranslateLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TranslationLanguagesUiState(
    val allLanguages: List<SupportedLanguage> = TranslateLanguageCatalog.allLanguages,
    val downloadedCodes: Set<String> = emptySet(),
    val downloadingCodes: Set<String> = emptySet(),
    val deletingCodes: Set<String> = emptySet(),
    val searchQuery: String = "",
    val wifiOnly: Boolean = false,
    val isLoadingInstalled: Boolean = true,
    val timeoutDialogMessage: String? = null,
    val snackbarMessage: String? = null
) {
    val installedCount: Int
        get() = downloadedCodes.size

    val estimatedStorageMb: Int
        get() = downloadedCodes.size * ESTIMATED_PACK_MB

    val hasNonEnglishPacks: Boolean
        get() = downloadedCodes.any { it != TranslateLanguage.ENGLISH }

    fun isEnglishPivotProtected(code: String): Boolean {
        return code == TranslateLanguage.ENGLISH && hasNonEnglishPacks
    }

    val downloadedLanguages: List<SupportedLanguage>
        get() = filteredLanguages.filter { it.mlKitCode in downloadedCodes }

    val availableLanguages: List<SupportedLanguage>
        get() = filteredLanguages.filter { it.mlKitCode !in downloadedCodes }

    private val filteredLanguages: List<SupportedLanguage>
        get() {
            val q = searchQuery.trim()
            if (q.isEmpty()) return allLanguages
            return allLanguages.filter {
                it.displayName.contains(q, ignoreCase = true) ||
                    it.nativeName.contains(q, ignoreCase = true) ||
                    it.mlKitCode.equals(q, ignoreCase = true)
            }
        }

    companion object {
        const val ESTIMATED_PACK_MB = 30
    }
}

class TranslationLanguagesViewModel(
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val downloadedCodes = MutableStateFlow<Set<String>>(emptySet())
    private val downloadingCodes = MutableStateFlow<Set<String>>(emptySet())
    private val deletingCodes = MutableStateFlow<Set<String>>(emptySet())
    private val searchQuery = MutableStateFlow("")
    private val isLoadingInstalled = MutableStateFlow(true)
    private val timeoutDialogMessage = MutableStateFlow<String?>(null)
    private val snackbarMessage = MutableStateFlow<String?>(null)

    init {
        refreshInstalledLanguages()
    }

    val uiState: StateFlow<TranslationLanguagesUiState> = combine(
        repository.settings,
        downloadedCodes,
        downloadingCodes,
        deletingCodes,
        searchQuery,
        isLoadingInstalled,
        timeoutDialogMessage,
        snackbarMessage
    ) { values ->
        val settings = values[0] as com.vaultshot.app.data.preferences.VaultSettingsState
        @Suppress("UNCHECKED_CAST")
        val downloaded = values[1] as Set<String>
        @Suppress("UNCHECKED_CAST")
        val downloading = values[2] as Set<String>
        @Suppress("UNCHECKED_CAST")
        val deleting = values[3] as Set<String>
        val query = values[4] as String
        val loading = values[5] as Boolean
        val timeoutMsg = values[6] as String?
        val message = values[7] as String?

        TranslationLanguagesUiState(
            allLanguages = TranslateLanguageCatalog.allLanguages,
            downloadedCodes = downloaded,
            downloadingCodes = downloading,
            deletingCodes = deleting,
            searchQuery = query,
            wifiOnly = settings.translateWifiOnly,
            isLoadingInstalled = loading,
            timeoutDialogMessage = timeoutMsg,
            snackbarMessage = message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = TranslationLanguagesUiState()
    )

    fun refreshInstalledLanguages() {
        viewModelScope.launch {
            isLoadingInstalled.value = true
            try {
                downloadedCodes.value = OnDeviceTranslateEngine.getDownloadedLanguageCodes()
            } finally {
                isLoadingInstalled.value = false
            }
        }
    }

    fun updateSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun setWifiOnly(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateTranslateWifiOnly(enabled)
        }
    }

    fun downloadLanguage(language: SupportedLanguage) {
        val code = language.mlKitCode
        if (code in downloadingCodes.value || code in downloadedCodes.value) return

        viewModelScope.launch {
            downloadingCodes.update { it + code }
            try {
                val requireWifi = repository.settings.first().translateWifiOnly
                val result = OnDeviceTranslateEngine.downloadLanguageModel(
                    languageCode = code,
                    requireWifi = requireWifi
                )
                val refreshed = OnDeviceTranslateEngine.getDownloadedLanguageCodes()
                result.fold(
                    onSuccess = {
                        downloadedCodes.value = if (code in refreshed) refreshed else refreshed + code
                        snackbarMessage.value =
                            "Downloaded ${language.displayName} (~${TranslationLanguagesUiState.ESTIMATED_PACK_MB} MB)"
                    },
                    onFailure = { error ->
                        downloadedCodes.value = refreshed
                        val exactError = error.localizedMessage?.takeIf { it.isNotBlank() }
                            ?: error.message?.takeIf { it.isNotBlank() }
                            ?: error::class.java.simpleName
                        val wifiSuffix = if (requireWifi) " (Wi-Fi only is ON)" else ""
                        snackbarMessage.value = "Download failed: $exactError$wifiSuffix"
                    }
                )
            } catch (e: Exception) {
                downloadedCodes.value = OnDeviceTranslateEngine.getDownloadedLanguageCodes()
                val msg = e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: e.message?.takeIf { it.isNotBlank() }
                    ?: e::class.java.simpleName
                snackbarMessage.value = "Download failed: $msg"
            } finally {
                downloadingCodes.update { it - code }
            }
        }
    }

    fun deleteLanguage(language: SupportedLanguage) {
        val code = language.mlKitCode
        if (code in deletingCodes.value) return

        if (uiState.value.isEnglishPivotProtected(code)) {
            snackbarMessage.value =
                "English is required as ML Kit's pivot language while other language packs are installed."
            return
        }

        viewModelScope.launch {
            deletingCodes.update { it + code }
            try {
                val result = OnDeviceTranslateEngine.deleteLanguageModel(code)
                downloadedCodes.value = OnDeviceTranslateEngine.getDownloadedLanguageCodes()
                result.fold(
                    onSuccess = {
                        snackbarMessage.value =
                            "Deleted ${language.displayName} • Freed ~${TranslationLanguagesUiState.ESTIMATED_PACK_MB} MB"
                    },
                    onFailure = { error ->
                        snackbarMessage.value =
                            "Could not delete ${language.displayName}: ${error.message ?: "error"}"
                    }
                )
            } finally {
                deletingCodes.update { it - code }
            }
        }
    }

    fun showEnglishPivotInfo() {
        snackbarMessage.value =
            "English is required as ML Kit's pivot language while other offline packs are installed."
    }

    fun dismissTimeoutDialog() {
        timeoutDialogMessage.value = null
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    class Factory(private val repository: ScreenshotRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return TranslationLanguagesViewModel(repository) as T
        }
    }
}
