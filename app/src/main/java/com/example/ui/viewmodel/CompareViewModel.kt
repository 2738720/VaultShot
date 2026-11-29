package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.repository.ScreenshotRepository
import com.example.domain.ai.ModelStatus
import com.example.domain.live.CompareEngine
import com.example.domain.live.ComparisonAnalysis
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CompareUiState(
    val isLoading: Boolean = true,
    val isGeneratingLlm: Boolean = false,
    val analysis: ComparisonAnalysis? = null,
    val hasLocalLlmInstalled: Boolean = false,
    val errorMessage: String? = null
)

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
            val llmReady = repository.aiAnalyzer.modelStatus.value == ModelStatus.READY

            _uiState.update {
                it.copy(
                    isLoading = false,
                    analysis = base,
                    hasLocalLlmInstalled = llmReady,
                    isGeneratingLlm = llmReady
                )
            }

            if (llmReady) {
                val enhanced = CompareEngine.enhanceWithLocalLlm(base, repository.aiAnalyzer)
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
