package com.vaultshot.app.domain.backup

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Local / External Folder backup provider backed by Android Storage Access Framework (OpenDocumentTree).
 */
class LocalFolderBackupProvider(
    private val context: Context,
    private val config: LocalFolderConfig
) : CloudBackupProvider {

    override val providerName: String = "Local / External Folder"
    private val dirMutex = Mutex()

    override suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val root = resolveRootDocument()
            val name = root.name?.takeIf { it.isNotBlank() }
                ?: config.folderName.takeIf { it.isNotBlank() }
                ?: "Selected Folder"
            "Connected to $name"
        }
    }

    override suspend fun exists(remotePath: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val root = resolveRootDocument()
            val segments = BackupPathSanitizer.splitSegments(remotePath)
            if (segments.isEmpty()) return@runCatching false

            var current: DocumentFile = root
            for (i in 0 until segments.lastIndex) {
                val child = current.findFile(segments[i]) ?: return@runCatching false
                if (!child.isDirectory) return@runCatching false
                current = child
            }
            val target = current.findFile(segments.last()) ?: return@runCatching false
            target.isFile && target.length() > 0L
        }
    }

    override suspend fun uploadFile(
        localFile: File,
        remotePath: String,
        mimeType: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!localFile.exists() || !localFile.isFile) {
                throw IOException("Source file does not exist: ${localFile.name}")
            }
            val root = resolveRootDocument()
            val segments = BackupPathSanitizer.splitSegments(remotePath)
            if (segments.isEmpty()) throw IllegalArgumentException("Invalid remote path")

            val parentDoc = dirMutex.withLock {
                var current = root
                for (i in 0 until segments.lastIndex) {
                    val folderName = segments[i]
                    val existing = current.findFile(folderName)
                    current = when {
                        existing != null && existing.isDirectory -> existing
                        existing == null -> current.createDirectory(folderName)
                            ?: throw IOException("Failed creating folder '$folderName'")
                        else -> throw IOException("Path conflict at '$folderName'")
                    }
                }
                current
            }

            val targetName = segments.last()
            parentDoc.findFile(targetName)?.let { existing ->
                if (existing.isFile) {
                    existing.delete()
                }
            }

            val safeMime = mimeType.ifBlank { "application/octet-stream" }
            val created = parentDoc.createFile(safeMime, targetName)
                ?: parentDoc.createFile("application/octet-stream", targetName)
                ?: throw IOException("Unable to create destination file '$targetName'")

            context.contentResolver.openOutputStream(created.uri, "w")?.use { output ->
                FileInputStream(localFile).use { input ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: throw IOException("Unable to open destination stream for '$targetName'")
            Unit
        }
    }

    private fun resolveRootDocument(): DocumentFile {
        val rawUri = config.treeUri.trim()
        require(rawUri.isNotBlank()) { "Choose a local or external folder first" }
        val uri = Uri.parse(rawUri)
        val root = DocumentFile.fromTreeUri(context, uri)
            ?: throw IOException("Selected folder is no longer accessible")
        if (!root.exists() || !root.isDirectory) {
            throw IOException("Selected folder does not exist or is unavailable")
        }
        if (!root.canWrite()) {
            throw IOException("Write permission missing for selected folder")
        }
        return root
    }
}
