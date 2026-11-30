package com.example.domain.models

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.example.VaultShotApplication
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

data class ModelDownloadProgress(
    val modelId: String,
    val state: WorkInfo.State,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val percent: Int,
    val errorMessage: String? = null
) {
    val isActive: Boolean
        get() = state == WorkInfo.State.ENQUEUED || state == WorkInfo.State.RUNNING
}

object ModelDownloadManager {

    const val DOWNLOAD_CHANNEL_ID = "vaultshot_model_downloads"
    const val TAG_MODEL_DOWNLOAD = "vaultshot_model_download"
    const val KEY_MODEL_ID = "model_id"
    const val KEY_DOWNLOADED_BYTES = "downloaded_bytes"
    const val KEY_TOTAL_BYTES = "total_bytes"
    const val KEY_PERCENT = "percent"
    const val KEY_ERROR = "error"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                DOWNLOAD_CHANNEL_ID,
                context.getString(R.string.model_download_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.model_download_channel_desc)
                setShowBadge(false)
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    fun uniqueWorkName(modelId: String): String = "vaultshot_download_$modelId"

    fun enqueueDownload(context: Context, model: LocalModelSpec) {
        ensureChannel(context)
        val input = Data.Builder()
            .putString(KEY_MODEL_ID, model.id)
            .build()

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(input)
            .setConstraints(constraints)
            .addTag(TAG_MODEL_DOWNLOAD)
            .addTag(uniqueWorkName(model.id))
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            uniqueWorkName(model.id),
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun cancelDownload(context: Context, model: LocalModelSpec) {
        WorkManager.getInstance(context).cancelUniqueWork(uniqueWorkName(model.id))
        val partFile = File(File(context.filesDir, "models"), "${model.fileName}.part")
        if (partFile.exists()) {
            partFile.delete()
        }
    }

    fun observeDownloads(context: Context): Flow<Map<String, ModelDownloadProgress>> {
        return WorkManager.getInstance(context)
            .getWorkInfosByTagFlow(TAG_MODEL_DOWNLOAD)
            .map { infos ->
                val result = mutableMapOf<String, ModelDownloadProgress>()
                infos.forEach { info ->
                    val modelId = info.tags
                        .firstOrNull { it.startsWith("vaultshot_download_") }
                        ?.removePrefix("vaultshot_download_")
                        ?: info.progress.getString(KEY_MODEL_ID)
                        ?: info.outputData.getString(KEY_MODEL_ID)
                        ?: return@forEach

                    val downloaded = info.progress.getLong(KEY_DOWNLOADED_BYTES, 0L)
                    val total = info.progress.getLong(
                        KEY_TOTAL_BYTES,
                        ModelCatalog.findById(modelId)?.expectedBytes ?: 0L
                    )
                    val percent = info.progress.getInt(KEY_PERCENT, 0)
                    val error = info.outputData.getString(KEY_ERROR)

                    val existing = result[modelId]
                    val current = ModelDownloadProgress(
                        modelId = modelId,
                        state = info.state,
                        downloadedBytes = downloaded,
                        totalBytes = total,
                        percent = percent,
                        errorMessage = error
                    )
                    if (existing == null || current.isActive || !existing.isActive) {
                        result[modelId] = current
                    }
                }
                result
            }
    }
}

class ModelDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val modelId = inputData.getString(ModelDownloadManager.KEY_MODEL_ID)
            ?: return@withContext Result.failure()
        val model = ModelCatalog.findById(modelId)
            ?: return@withContext Result.failure()

        ModelDownloadManager.ensureChannel(applicationContext)
        val notificationId = NOTIFICATION_BASE_ID + (model.id.hashCode() and 0x0FFF)

        val modelsDir = File(applicationContext.filesDir, "models").apply { mkdirs() }
        val finalFile = File(modelsDir, model.fileName)
        val partFile = File(modelsDir, "${model.fileName}.part")

        if (partFile.exists()) {
            partFile.delete()
        }

        runCatching {
            setForeground(
                createForegroundInfo(
                    notificationId = notificationId,
                    model = model,
                    downloadedBytes = 0L,
                    totalBytes = model.expectedBytes,
                    percent = 0
                )
            )
        }

        try {
            val resolvedArtifact = HuggingFaceModelResolver.resolveDownload(httpClient, model)
            Log.i(TAG, "Downloading ${model.id} from ${resolvedArtifact.downloadUrl}")

            val request = Request.Builder()
                .url(resolvedArtifact.downloadUrl)
                .header("User-Agent", "VaultShot-Android/1.1")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val errMsg = "HTTP ${response.code} downloading ${model.shortName}"
                    partFile.delete()
                    return@withContext Result.failure(
                        Data.Builder()
                            .putString(ModelDownloadManager.KEY_MODEL_ID, model.id)
                            .putString(ModelDownloadManager.KEY_ERROR, errMsg)
                            .build()
                    )
                }

                val body = response.body ?: run {
                    partFile.delete()
                    return@withContext Result.failure(
                        Data.Builder()
                            .putString(ModelDownloadManager.KEY_MODEL_ID, model.id)
                            .putString(ModelDownloadManager.KEY_ERROR, "Empty response body")
                            .build()
                    )
                }

                val contentLength = body.contentLength().takeIf { it > 0L }
                    ?: resolvedArtifact.sizeBytes?.takeIf { it > 0L }
                    ?: model.expectedBytes
                var downloaded = 0L
                var lastUpdateMs = 0L

                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            if (isStopped) {
                                throw CancellationException("Download cancelled by user")
                            }
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (now - lastUpdateMs >= 400L) {
                                lastUpdateMs = now
                                val percent = if (contentLength > 0L) {
                                    ((downloaded * 100L) / contentLength).toInt().coerceIn(0, 99)
                                } else {
                                    0
                                }
                                publishProgress(notificationId, model, downloaded, contentLength, percent)
                            }
                        }
                        output.flush()
                    }
                }

                if (finalFile.exists()) {
                    finalFile.delete()
                }
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }

                publishProgress(notificationId, model, finalFile.length(), finalFile.length(), 100)

                val app = applicationContext as? VaultShotApplication
                app?.container?.repository?.onCatalogModelDownloaded(finalFile)

                postCompletionNotification(notificationId + 5000, model)

                Result.success(
                    Data.Builder()
                        .putString(ModelDownloadManager.KEY_MODEL_ID, model.id)
                        .putLong(ModelDownloadManager.KEY_DOWNLOADED_BYTES, finalFile.length())
                        .putLong(ModelDownloadManager.KEY_TOTAL_BYTES, finalFile.length())
                        .putInt(ModelDownloadManager.KEY_PERCENT, 100)
                        .build()
                )
            }
        } catch (ce: CancellationException) {
            partFile.delete()
            throw ce
        } catch (e: Exception) {
            Log.w(TAG, "Model download failed for ${model.id}: ${e.message}", e)
            partFile.delete()
            Result.failure(
                Data.Builder()
                    .putString(ModelDownloadManager.KEY_MODEL_ID, model.id)
                    .putString(ModelDownloadManager.KEY_ERROR, e.message ?: "Download interrupted")
                    .build()
            )
        }
    }

    private suspend fun publishProgress(
        notificationId: Int,
        model: LocalModelSpec,
        downloadedBytes: Long,
        totalBytes: Long,
        percent: Int
    ) {
        setProgress(
            Data.Builder()
                .putString(ModelDownloadManager.KEY_MODEL_ID, model.id)
                .putLong(ModelDownloadManager.KEY_DOWNLOADED_BYTES, downloadedBytes)
                .putLong(ModelDownloadManager.KEY_TOTAL_BYTES, totalBytes)
                .putInt(ModelDownloadManager.KEY_PERCENT, percent)
                .build()
        )
        runCatching {
            setForeground(
                createForegroundInfo(notificationId, model, downloadedBytes, totalBytes, percent)
            )
        }
    }

    private fun createForegroundInfo(
        notificationId: Int,
        model: LocalModelSpec,
        downloadedBytes: Long,
        totalBytes: Long,
        percent: Int
    ): ForegroundInfo {
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            notificationId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelPendingIntent = WorkManager.getInstance(applicationContext)
            .createCancelPendingIntent(id)

        val progressText = "${ModelCatalog.formatBytes(downloadedBytes)} / ${ModelCatalog.formatBytes(totalBytes)} • $percent%"
        val notification = NotificationCompat.Builder(
            applicationContext,
            ModelDownloadManager.DOWNLOAD_CHANNEL_ID
        )
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Downloading ${model.shortName}")
            .setContentText(progressText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent, totalBytes <= 0L)
            .setContentIntent(pendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPendingIntent)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    private fun postCompletionNotification(notificationId: Int, model: LocalModelSpec) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val readyCopy = if (model.kind == LocalModelKind.INPAINTING) {
            "Saved locally for 100% offline AI Retouch & Magic Eraser."
        } else {
            "Saved locally for 100% on-device screenshot analysis."
        }
        val notification = NotificationCompat.Builder(
            applicationContext,
            ModelDownloadManager.DOWNLOAD_CHANNEL_ID
        )
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("${model.shortName} Ready")
            .setContentText(readyCopy)
            .setAutoCancel(true)
            .build()

        runCatching {
            NotificationManagerCompat.from(applicationContext).notify(notificationId, notification)
        }
    }

    companion object {
        private const val TAG = "ModelDownloadWorker"
        private const val NOTIFICATION_BASE_ID = 4100
    }
}
