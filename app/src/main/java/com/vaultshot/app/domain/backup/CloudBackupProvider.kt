package com.vaultshot.app.domain.backup

import java.io.File

/**
 * Abstraction for lightweight Cloud Backup storage destinations.
 */
interface CloudBackupProvider {
    val providerName: String

    /**
     * Verifies credentials, connectivity, and destination accessibility.
     * Returns a short human-readable status message on success.
     */
    suspend fun testConnection(): Result<String>

    /**
     * Checks whether [remotePath] (e.g. "VaultShot/2026/12/IMG_001.jpg") already exists remotely.
     */
    suspend fun exists(remotePath: String): Result<Boolean>

    /**
     * Uploads [localFile] to [remotePath] with [mimeType], creating any required parent folders.
     */
    suspend fun uploadFile(localFile: File, remotePath: String, mimeType: String): Result<Unit>
}
