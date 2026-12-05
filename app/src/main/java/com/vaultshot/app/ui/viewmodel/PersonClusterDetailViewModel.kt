package com.vaultshot.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vaultshot.app.data.local.PersonClusterWithCover
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.repository.ScreenshotRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PersonClusterDetailUiState(
    val cluster: PersonClusterWithCover? = null,
    val photos: List<ScreenshotEntity> = emptyList(),
    val availablePhotosToAdd: List<ScreenshotEntity> = emptyList(),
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

    private val statusFlow = combine(
        isBusy,
        shouldNavigateBack,
        snackbarMessage
    ) { busy, navBack, message ->
        Triple(busy, navBack, message)
    }

    val uiState: StateFlow<PersonClusterDetailUiState> = combine(
        repository.observePersonClusterWithCover(clusterId),
        repository.observeMediaForCluster(clusterId),
        repository.activeScreenshots,
        repository.allPersonClustersWithCover,
        statusFlow
    ) { cluster, photos, allActiveMedia, allClusters, status ->
        val (busy, navigateBack, message) = status
        val existingPhotoIds = photos.mapTo(HashSet(photos.size)) { it.id }
        val availableToAdd = allActiveMedia.filter { item ->
            !item.isLocked && !item.isVideo && item.id !in existingPhotoIds
        }

        val targetType = cluster?.cluster?.type
        val candidates = allClusters
            .filter { it.cluster.id != clusterId && !it.cluster.isHidden && it.isSubstantialGroup }
            .sortedWith(
                compareByDescending<PersonClusterWithCover> { it.cluster.type == targetType }
                    .thenByDescending { it.hasAssignedName }
                    .thenByDescending { it.cluster.photoCount }
                    .thenBy { it.cluster.id }
            )

        PersonClusterDetailUiState(
            cluster = cluster,
            photos = photos,
            availablePhotosToAdd = availableToAdd,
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

    fun removePhotos(mediaIds: List<Long>) {
        if (isBusy.value || mediaIds.isEmpty()) return
        viewModelScope.launch {
            isBusy.value = true
            try {
                val removed = repository.removePhotosFromCluster(clusterId, mediaIds)
                if (removed > 0) {
                    snackbarMessage.value = if (removed == 1) {
                        "Removed 1 photo from group (photo kept in Vault)"
                    } else {
                        "Removed $removed photos from group (photos kept in Vault)"
                    }
                }
            } finally {
                isBusy.value = false
            }
        }
    }

    fun addPhotos(mediaIds: List<Long>) {
        if (isBusy.value || mediaIds.isEmpty()) return
        viewModelScope.launch {
            isBusy.value = true
            try {
                val added = repository.addPhotosToCluster(clusterId, mediaIds)
                if (added > 0) {
                    snackbarMessage.value = if (added == 1) {
                        "Added 1 photo to group"
                    } else {
                        "Added $added photos to group"
                    }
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

    fun deleteCluster() {
        if (isBusy.value) return
        viewModelScope.launch {
            isBusy.value = true
            try {
                val deleted = repository.deletePersonCluster(clusterId)
                if (deleted) {
                    shouldNavigateBack.value = true
                } else {
                    snackbarMessage.value = "Could not delete group"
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
