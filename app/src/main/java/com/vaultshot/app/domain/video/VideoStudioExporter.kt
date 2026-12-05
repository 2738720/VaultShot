package com.vaultshot.app.domain.video

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.FileInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Hardware-accelerated Media3 Transformer exporter.
 *
 * - Encodes MP4 (H.264 + AAC) cleanly into a temp cache file with live 0..100% progress callbacks.
 * - Supports instant cancellation (releases Transformer + deletes partial file).
 * - Copies finished MP4 into MediaStore `Movies/VaultShot` and cleans up cache immediately.
 */
@OptIn(UnstableApi::class)
class VideoStudioExporter(
    private val appContext: Context,
    private val scope: CoroutineScope
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeTransformer: Transformer? = null
    private var activeTempFile: File? = null
    private var progressRunnable: Runnable? = null
    private var isCancelled = false

    fun startExport(
        config: VideoEditConfig,
        resolution: VideoExportResolution,
        originalDisplayName: String,
        onProgress: (Int) -> Unit,
        onComplete: (Result<SavedStudioVideo>) -> Unit
    ) {
        cancel()
        isCancelled = false

        val exportDir = File(appContext.cacheDir, "video_studio_exports").apply { mkdirs() }
        val tempFile = File(exportDir, "vaultshot_export_${System.currentTimeMillis()}.mp4")
        activeTempFile = tempFile

        val composition: Composition = try {
            VideoStudioCompositionBuilder.buildExportComposition(config, resolution)
        } catch (e: Exception) {
            tempFile.delete()
            onComplete(Result.failure(e))
            return
        }

        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                stopProgressPolling()
                activeTransformer = null
                if (isCancelled) {
                    tempFile.delete()
                    return
                }
                onProgress(100)
                scope.launch {
                    val saved = saveMp4ToMoviesVaultShot(
                        tempFile = tempFile,
                        originalDisplayName = originalDisplayName,
                        durationMs = exportResult.durationMs.takeIf { it > 0L }
                            ?: config.totalEffectiveDurationMs
                    )
                    tempFile.delete()
                    activeTempFile = null
                    onComplete(saved)
                }
            }

            override fun onError(
                composition: Composition,
                exportResult: ExportResult,
                exportException: ExportException
            ) {
                stopProgressPolling()
                activeTransformer = null
                tempFile.delete()
                activeTempFile = null
                if (!isCancelled) {
                    onComplete(Result.failure(exportException))
                }
            }
        }

        val transformer = Transformer.Builder(appContext)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(listener)
            .build()

        activeTransformer = transformer

        mainHandler.post {
            try {
                transformer.start(composition, tempFile.absolutePath)
                startProgressPolling(transformer, onProgress)
            } catch (e: Exception) {
                stopProgressPolling()
                activeTransformer = null
                tempFile.delete()
                activeTempFile = null
                onComplete(Result.failure(e))
            }
        }
    }

    fun cancel() {
        isCancelled = true
        stopProgressPolling()
        val transformer = activeTransformer
        activeTransformer = null
        val temp = activeTempFile
        activeTempFile = null

        if (transformer != null) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                runCatching { transformer.cancel() }
            } else {
                mainHandler.post { runCatching { transformer.cancel() } }
            }
        }
        if (temp != null && temp.exists()) {
            runCatching { temp.delete() }
        }
    }

    private fun startProgressPolling(transformer: Transformer, onProgress: (Int) -> Unit) {
        val holder = ProgressHolder()
        val runnable = object : Runnable {
            override fun run() {
                if (activeTransformer !== transformer || isCancelled) return
                val state = runCatching { transformer.getProgress(holder) }
                    .getOrDefault(Transformer.PROGRESS_STATE_NOT_STARTED)
                if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress(holder.progress.coerceIn(0, 99))
                }
                mainHandler.postDelayed(this, 140L)
            }
        }
        progressRunnable = runnable
        mainHandler.postDelayed(runnable, 140L)
    }

    private fun stopProgressPolling() {
        progressRunnable?.let { mainHandler.removeCallbacks(it) }
        progressRunnable = null
    }

    private suspend fun saveMp4ToMoviesVaultShot(
        tempFile: File,
        originalDisplayName: String,
        durationMs: Long
    ): Result<SavedStudioVideo> = withContext(Dispatchers.IO) {
        runCatching {
            require(tempFile.exists() && tempFile.length() > 0L) {
                "Exported video file is empty."
            }
            val cleanBase = originalDisplayName
                .substringBeforeLast('.')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .take(40)
                .ifBlank { "VaultShot_Video" }
            val fileName = "${cleanBase}_studio_${System.currentTimeMillis()}.mp4"

            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/VaultShot")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }

            val insertedUri: Uri = appContext.contentResolver.insert(collection, values)
                ?: throw IllegalStateException("Could not create Movies/VaultShot entry")

            try {
                appContext.contentResolver.openOutputStream(insertedUri)?.use { output ->
                    FileInputStream(tempFile).use { input ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                } ?: throw IllegalStateException("Could not write exported video")

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val done = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    appContext.contentResolver.update(insertedUri, done, null, null)
                }

                SavedStudioVideo(
                    uri = insertedUri,
                    displayName = fileName,
                    durationMs = durationMs,
                    fileSizeBytes = tempFile.length()
                )
            } catch (e: Exception) {
                runCatching { appContext.contentResolver.delete(insertedUri, null, null) }
                throw e
            }
        }
    }
}
