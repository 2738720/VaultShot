package com.vaultshot.app.domain.backup

import java.io.File

interface CloudBackupProvider {
    val providerName: String

    suspend fun testConnection(): Result<String>

    suspend fun exists(remotePath: String): Result<Boolean>

    suspend fun uploadFile(localFile: File, remotePath: String, mimeType: String): Result<Unit>
}
