package com.vaultshot.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vaultshot.app.data.preferences.AiProviderMode
import com.vaultshot.app.data.preferences.OtherAiProviderPreset
import com.vaultshot.app.data.preferences.VaultSettingsState
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.ai.CloudAiConfig
import com.vaultshot.app.domain.live.CompareEngine
import com.vaultshot.app.domain.live.ComparisonAnalysis
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CompareUiState(
    val isLoading: Boolean = true,
    val isGeneratingLlm: Boolean = false,
    val analysis: ComparisonAnalysis? = null,
    val settings: VaultSettingsState = VaultSettingsState(),
    val errorMessage: String? = null
) {
    val isCloudAiConfigured: Boolean get() = settings.isCloudAiConfigured
    val aiProviderLabel: String get() = settings.aiProviderDisplayLabel
}

class CompareViewModel(
    private val itemIds: List<Long>,
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(CompareUiState())
    val uiState: StateFlow<CompareUiState> = _uiState.asStateFlow()

    init {
        loadComparison()
    }

    fun regenerate() {
        loadComparison()
    }

    suspend fun testAndSaveCloudAi(config: CloudAiConfig): Result<String> {
        val result = repository.testCloudAiConnection(config)
        if (result.isSuccess) {
            repository.saveCloudAiConfiguration(
                mode = config.mode,
                otherPreset = config.otherPreset,
                apiKey = config.apiKey,
                verified = true,
                indexingModel = config.indexingModel,
                askModel = config.askModel,
                customBaseUrl = config.customBaseUrl,
                indexingBatchSize = config.indexingBatchSizeOverride
            )
            val refreshed = repository.settings.first()
            _uiState.update { it.copy(settings = refreshed) }
        }
        return result
    }

    suspend fun saveOfflineOnlyAi() {
        repository.saveCloudAiConfiguration(
            mode = AiProviderMode.OFFLINE_ONLY,
            otherPreset = OtherAiProviderPreset.OPENAI,
            apiKey = "",
            verified = false,
            indexingModel = "",
            askModel = "",
            customBaseUrl = ""
        )
        val refreshed = repository.settings.first()
        _uiState.update { it.copy(settings = refreshed) }
    }

    private fun loadComparison() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    isGeneratingLlm = false,
                    errorMessage = null
                )
            }

            val items = repository.getScreenshotsByIds(itemIds.take(3))
            if (items.size < 2) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = "Select at least 2 items to compare."
                    )
                }
                return@launch
            }

            val base = CompareEngine.buildTable(items)
            val settings = repository.settings.first()
            val cloudReady = settings.isCloudAiConfigured

            _uiState.update {
                it.copy(
                    isLoading = false,
                    analysis = base,
                    settings = settings,
                    isGeneratingLlm = cloudReady
                )
            }

            if (cloudReady) {
                val enhanced = CompareEngine.enhanceWithCloudAi(
                    base = base,
                    providerLabel = settings.aiProviderDisplayLabel
                ) { sys, prompt ->
                    repository.generateCloudText(sys, prompt)
                }
                _uiState.update {
                    it.copy(
                        analysis = enhanced,
                        isGeneratingLlm = false
                    )
                }
            }
        }
    }

    class Factory(
        private val itemIds: List<Long>,
        private val repository: ScreenshotRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return CompareViewModel(itemIds, repository) as T
        }
    }
}
