package com.vaultshot.app.domain.update

import java.io.File

data class GitHubReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long
)

data class AppUpdateInfo(
    val versionName: String,
    val tagName: String,
    val releaseTitle: String,
    val releaseNotes: String,
    val asset: GitHubReleaseAsset,
    val htmlUrl: String
)

sealed interface AppUpdateUiState {
    data object Idle : AppUpdateUiState

    data class UpdateAvailableDialog(
        val info: AppUpdateInfo
    ) : AppUpdateUiState

    data class Downloading(
        val info: AppUpdateInfo,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val progressPercent: Int
    ) : AppUpdateUiState

    data class NeedsInstallPermission(
        val info: AppUpdateInfo,
        val apkFile: File
    ) : AppUpdateUiState
}
