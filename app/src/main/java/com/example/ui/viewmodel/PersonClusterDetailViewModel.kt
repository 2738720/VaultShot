package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.PersonClusterWithCover
import com.example.data.local.ScreenshotEntity
import com.example.data.repository.ScreenshotRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PersonClusterDetailUiState(
    val cluster: PersonClusterWithCover? = null,
    val photos: List<ScreenshotEntity> = emptyList(),
    val mergeCandidates: List<PersonClusterWithCover> = emptyList(),
    val isLoading: Boolean = true,
    val isBusy: Boolean = false,
    val shouldNavigateBack: Boolean = false,
    val snackbarMessage: String? = null
)

class PersonClusterDetailViewModel(
    private val clusterId: Long,
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val isBusy = MutableStateFlow(false)
    private val shouldNavigateBack = MutableStateFlow(false)
    private val snackbarMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<PersonClusterDetailUiState> = combine(
        repository.observePersonClusterWithCover(clusterId),
        repository.observeMediaForCluster(clusterId),
        repository.allPersonClustersWithCover,
        isBusy,
        shouldNavigateBack,
        snackbarMessage
    ) { values ->
        val cluster = values[0] as PersonClusterWithCover?
        @Suppress("UNCHECKED_CAST")
        val photos = values[1] as List<ScreenshotEntity>
        @Suppress("UNCHECKED_CAST")
        val allClusters = values[2] as List<PersonClusterWithCover>
        val busy = values[3] as Boolean
        val navigateBack = values[4] as Boolean
        val message = values[5] as String?

        val targetType = cluster?.cluster?.type
        val candidates = allClusters
            .filter { it.cluster.id != clusterId && !it.cluster.isHidden }
            .sortedWith(
                compareByDescending<PersonClusterWithCover> { it.cluster.type == targetType }
                    .thenByDescending { it.hasAssignedName }
                    .thenByDescending { it.cluster.photoCount }
                    .thenBy { it.cluster.id }
            )

        PersonClusterDetailUiState(
            cluster = cluster,
            photos = photos,
            mergeCandidates = candidates,
            isLoading = false,
            isBusy = busy,
            shouldNavigateBack = navigateBack,
            snackbarMessage = message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = PersonClusterDetailUiState()
    )

    fun renameCluster(newName: String?) {
        if (isBusy.value) return
        viewModelScope.launch {
            isBusy.value = true
            try {
                val cleaned = newName?.trim()?.takeIf { it.isNotEmpty() }
                repository.renamePersonCluster(clusterId, cleaned)
                snackbarMessage.value = if (cleaned != null) {
                    "Named \"$cleaned\""
                } else {
                    "Name cleared"
                }
            } finally {
                isBusy.value = false
            }
        }
    }

    fun mergeWithCluster(sourceClusterId: Long, sourceDisplayLabel: String) {
        if (isBusy.value || sourceClusterId == clusterId) return
        viewModelScope.launch {
            isBusy.value = true
            try {
                val merged = repository.mergePersonClusters(
                    targetClusterId = clusterId,
                    sourceClusterId = sourceClusterId
                )
                snackbarMessage.value = if (merged) {
                    "Merged \"$sourceDisplayLabel\" into this group"
                } else {
                    "Could not merge groups"
                }
            } finally {
                isBusy.value = false
            }
        }
    }

    fun setHidden(hidden: Boolean) {
        if (isBusy.value) return
        viewModelScope.launch {
            isBusy.value = true
            try {
                repository.setPersonClusterHidden(clusterId, hidden)
                if (hidden) {
                    shouldNavigateBack.value = true
                } else {
                    snackbarMessage.value = "Group restored to People & Pets"
                }
            } finally {
                isBusy.value = false
            }
        }
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    class Factory(
        private val clusterId: Long,
        private val repository: ScreenshotRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return PersonClusterDetailViewModel(
                clusterId = clusterId,
                repository = repository
            ) as T
        }
    }
}
