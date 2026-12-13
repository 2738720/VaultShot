package com.vaultshot.app.domain.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size as AndroidSize
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.DecodeResult
import coil.decode.Decoder
import coil.decode.VideoFrameDecoder
import coil.disk.DiskCache
import coil.fetch.SourceResult
import coil.imageLoader
import coil.intercept.Interceptor
import coil.memory.MemoryCache
import coil.request.ImageRequest
import coil.request.ImageResult
import coil.request.Options
import coil.request.videoFrameMicros
import coil.request.videoFramePercent
import coil.size.Precision
import coil.size.Size
import coil.size.pxOrElse
import com.vaultshot.app.data.local.ScreenshotEntity
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext

/**
 * Singleton Coil ImageLoader configuration and thumbnail request helpers for VaultShot.
 *
 * Provides:
 * - Persistent 200 MB disk cache in `cacheDir/image_cache`
 * - Tuned memory cache at 25% of available app memory
 * - Reliable video frame decoding via `coil-video` (`VideoFrameDecoder`) at 15% of video duration
 *   (to skip black fade-ins), with automatic fallback to `ContentResolver.loadThumbnail` (API 29+)
 *   and `MediaMetadataRetriever` for both `content://` and Lockbox `file://` video URIs
 * - Exact-pixel constrained grid thumbnail requests and initial-load prefetching
 */
object VaultShotImagePipeline {

    private const val DISK_CACHE_DIR_NAME = "image_cache"
    private const val DISK_CACHE_MAX_BYTES = 200L * 1024L * 1024L // 200 MB
    private const val MEMORY_CACHE_PERCENT = 0.25
    const val DEFAULT_CROSSFADE_MS = 120
    const val DEFAULT_VIDEO_FRAME_PERCENT = 0.15
    private const val FALLBACK_VIDEO_FRAME_US = 1_000_000L // 1000ms fallback
    private const val FALLBACK_THUMBNAIL_PX = 512

    internal const val PARAM_SOURCE_URI = "vaultshot_source_uri"
    internal const val PARAM_IS_VIDEO = "vaultshot_is_video"

    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "mov", "3gp", "m4v", "avi", "ts", "mts", "m2ts", "flv", "wmv"
    )

    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif"
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    fun createImageLoader(context: Context): ImageLoader {
        val appContext = context.applicationContext
        val videoDecoderFactory = VideoFrameDecoder.Factory()
        return ImageLoader.Builder(appContext)
            .memoryCache {
                MemoryCache.Builder(appContext)
                    .maxSizePercent(MEMORY_CACHE_PERCENT)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(appContext.cacheDir.resolve(DISK_CACHE_DIR_NAME))
                    .maxSizeBytes(DISK_CACHE_MAX_BYTES)
                    .build()
            }
            .fetcherDispatcher(Dispatchers.IO.limitedParallelism(4))
            .decoderDispatcher(Dispatchers.IO.limitedParallelism(2))
            .allowHardware(true)
            .components {
                add(VideoUriMetadataInterceptor(appContext))
                add(ResilientVideoFrameDecoder.Factory(videoDecoderFactory))
                add(videoDecoderFactory)
            }
            .crossfade(DEFAULT_CROSSFADE_MS)
            .respectCacheHeaders(false)
            .build()
    }

    /**
     * Builds a constrained thumbnail [ImageRequest] sized to exact pixel dimensions with
     * [Precision.INEXACT] and 120ms crossfade so Compose never decodes full-res 12MP photos
     * for small grid cells.
     */
    fun buildThumbnailRequest(
        context: Context,
        uri: String,
        widthPx: Int,
        heightPx: Int = widthPx,
        isVideo: Boolean = false,
        crossfadeMs: Int = DEFAULT_CROSSFADE_MS
    ): ImageRequest {
        val safeW = widthPx.coerceAtLeast(64)
        val safeH = heightPx.coerceAtLeast(64)
        val decodeAsVideo = if (isVideo) {
            !hasImageExtension(uri)
        } else {
            hasVideoExtension(uri)
        }
        val builder = ImageRequest.Builder(context)
            .data(uri)
            .size(Size(safeW, safeH))
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .crossfade(crossfadeMs)
            .setParameter(PARAM_SOURCE_URI, uri, memoryCacheKey = null)
            .setParameter(PARAM_IS_VIDEO, decodeAsVideo, memoryCacheKey = null)

        if (decodeAsVideo) {
            builder.videoFramePercent(DEFAULT_VIDEO_FRAME_PERCENT)
        }
        return builder.build()
    }

    /**
     * Prefetches the first [maxCount] visible thumbnails into the singleton [ImageLoader]
     * memory + disk caches right after initial Room DB load.
     */
    fun prefetchThumbnails(
        context: Context,
        items: List<ScreenshotEntity>,
        cellWidthPx: Int,
        cellHeightPx: Int = cellWidthPx,
        maxCount: Int = 30
    ) {
        if (items.isEmpty()) return
        val appContext = context.applicationContext
        val loader = appContext.imageLoader
        val limit = items.size.coerceAtMost(maxCount)
        for (index in 0 until limit) {
            val item = items[index]
            val targetH = if (cellHeightPx > 0) {
                cellHeightPx
            } else {
                (cellWidthPx / item.aspectRatio).toInt().coerceIn(cellWidthPx / 2, cellWidthPx * 2)
            }
            val request = buildThumbnailRequest(
                context = appContext,
                uri = item.previewUri,
                widthPx = cellWidthPx,
                heightPx = targetH,
                isVideo = item.isVideo,
                crossfadeMs = 0
            )
            loader.enqueue(request)
        }
    }

    internal fun looksLikeVideoUri(context: Context, rawUri: String?): Boolean {
        if (rawUri.isNullOrBlank()) return false
        if (hasVideoExtension(rawUri)) return true
        val lower = rawUri.lowercase(Locale.US)
        if (lower.contains("/video/media") || lower.contains("video%2f")) return true
        if (lower.startsWith("content://")) {
            val mime = runCatching { context.contentResolver.getType(Uri.parse(rawUri)) }.getOrNull()
            if (mime != null && mime.startsWith("video/", ignoreCase = true)) return true
        }
        return false
    }

    internal fun hasVideoExtension(pathOrUri: String?): Boolean {
        if (pathOrUri.isNullOrBlank()) return false
        val clean = pathOrUri.substringBefore('?').substringBefore('#')
        val dotIndex = clean.lastIndexOf('.')
        if (dotIndex < 0 || dotIndex >= clean.lastIndex) return false
        val ext = clean.substring(dotIndex + 1).lowercase(Locale.US)
        return ext in VIDEO_EXTENSIONS
    }

    internal fun hasImageExtension(pathOrUri: String?): Boolean {
        if (pathOrUri.isNullOrBlank()) return false
        val clean = pathOrUri.substringBefore('?').substringBefore('#')
        val dotIndex = clean.lastIndexOf('.')
        if (dotIndex < 0 || dotIndex >= clean.lastIndex) return false
        val ext = clean.substring(dotIndex + 1).lowercase(Locale.US)
        return ext in IMAGE_EXTENSIONS
    }

    /**
     * Attaches the raw source URI to every Coil request so [ResilientVideoFrameDecoder] can
     * reliably fall back to [android.content.ContentResolver.loadThumbnail] or
     * [MediaMetadataRetriever], and ensures video requests default to a 15% frame offset.
     */
    private class VideoUriMetadataInterceptor(
        private val appContext: Context
    ) : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            val request = chain.request
            val explicitVideoParam = request.parameters.value<Boolean>(PARAM_IS_VIDEO)
            val existingUri = request.parameters.value<String>(PARAM_SOURCE_URI)
            if (explicitVideoParam == false && existingUri != null) {
                return chain.proceed(request)
            }
            val resolvedUri = existingUri ?: when (val data = request.data) {
                is String -> data
                is Uri -> data.toString()
                is File -> Uri.fromFile(data).toString()
                else -> null
            }

            if (resolvedUri.isNullOrBlank()) {
                return chain.proceed(request)
            }

            val isExplicitVideo = request.parameters.value<Boolean>(PARAM_IS_VIDEO) == true
            val isVideo = !hasImageExtension(resolvedUri) &&
                (isExplicitVideo || looksLikeVideoUri(appContext, resolvedUri))
            val needsUriParam = existingUri == null
            val needsVideoFramePercent = isVideo &&
                request.parameters.videoFrameMicros() == null &&
                request.parameters.videoFramePercent() == null

            if (!needsUriParam && !needsVideoFramePercent) {
                return chain.proceed(request)
            }

            val updated = request.newBuilder().apply {
                if (needsUriParam) {
                    setParameter(PARAM_SOURCE_URI, resolvedUri, memoryCacheKey = null)
                }
                if (isVideo && !isExplicitVideo) {
                    setParameter(PARAM_IS_VIDEO, true, memoryCacheKey = null)
                }
                if (needsVideoFramePercent) {
                    videoFramePercent(DEFAULT_VIDEO_FRAME_PERCENT)
                }
            }.build()

            return chain.proceed(updated)
        }
    }

    /**
     * Video frame decoder that first delegates to Coil's [VideoFrameDecoder] (configured at 15%
     * frame offset), and if decoding fails for any `content://` or Lockbox `file://` video URI,
     * falls back to [android.content.ContentResolver.loadThumbnail] (API 29+) and then
     * [MediaMetadataRetriever] (at 15% duration or 1000ms).
     */
    internal class ResilientVideoFrameDecoder(
        private val result: SourceResult,
        private val options: Options,
        private val imageLoader: ImageLoader,
        private val primaryFactory: VideoFrameDecoder.Factory
    ) : Decoder {

        override suspend fun decode(): DecodeResult {
            val sourceUriString = options.parameters.value<String>(PARAM_SOURCE_URI)
            val fallbackFilePath = runCatching { result.source.fileOrNull()?.toFile()?.absolutePath }.getOrNull()

            // 1. Primary path: Coil's VideoFrameDecoder (with videoFramePercent(0.15) already attached)
            val primaryResult = runCatching {
                val primaryDecoder = primaryFactory.create(result, options, imageLoader)
                primaryDecoder?.decode()
            }.getOrNull()

            if (primaryResult != null) {
                return primaryResult
            }

            // 2. Fallback path: ContentResolver.loadThumbnail (API 29+) or MediaMetadataRetriever
            val targetWidth = options.size.width.pxOrElse { FALLBACK_THUMBNAIL_PX }.coerceIn(128, 1024)
            val targetHeight = options.size.height.pxOrElse { FALLBACK_THUMBNAIL_PX }.coerceIn(128, 1024)

            val fallbackBitmap = withContext(Dispatchers.IO) {
                decodeFallbackVideoBitmap(
                    context = options.context,
                    sourceUriString = sourceUriString,
                    fallbackFilePath = fallbackFilePath,
                    targetWidth = targetWidth,
                    targetHeight = targetHeight
                )
            } ?: throw IllegalStateException(
                "Unable to decode video thumbnail for ${sourceUriString ?: fallbackFilePath}"
            )

            return DecodeResult(
                drawable = BitmapDrawable(options.context.resources, fallbackBitmap),
                isSampled = true
            )
        }

        private fun decodeFallbackVideoBitmap(
            context: Context,
            sourceUriString: String?,
            fallbackFilePath: String?,
            targetWidth: Int,
            targetHeight: Int
        ): Bitmap? {
            val uri = sourceUriString?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }

            // Fallback A: ContentResolver.loadThumbnail on API 29+ for content:// MediaStore URIs
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                uri != null &&
                uri.scheme.equals("content", ignoreCase = true)
            ) {
                val systemThumb = runCatching {
                    context.contentResolver.loadThumbnail(
                        uri,
                        AndroidSize(
                            targetWidth.coerceAtLeast(FALLBACK_THUMBNAIL_PX),
                            targetHeight.coerceAtLeast(FALLBACK_THUMBNAIL_PX)
                        ),
                        null
                    )
                }.getOrNull()
                if (systemThumb != null && systemThumb.width > 0 && systemThumb.height > 0) {
                    return systemThumb
                }
            }

            // Fallback B: MediaMetadataRetriever for both content:// and Lockbox file:// URIs
            val retriever = MediaMetadataRetriever()
            return try {
                val configured = when {
                    uri != null && uri.scheme.equals("file", ignoreCase = true) && !uri.path.isNullOrBlank() -> {
                        retriever.setDataSource(uri.path)
                        true
                    }
                    uri != null && uri.scheme.equals("content", ignoreCase = true) -> {
                        retriever.setDataSource(context, uri)
                        true
                    }
                    !fallbackFilePath.isNullOrBlank() -> {
                        retriever.setDataSource(fallbackFilePath)
                        true
                    }
                    else -> false
                }
                if (!configured) return null

                val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                    ?: 0L

                val targetFrameUs = when {
                    durationMs > 0L -> ((durationMs * DEFAULT_VIDEO_FRAME_PERCENT).toLong() * 1000L)
                        .coerceAtMost((durationMs - 100L).coerceAtLeast(0L) * 1000L)
                    else -> FALLBACK_VIDEO_FRAME_US
                }

                extractScaledFrame(retriever, targetFrameUs, targetWidth, targetHeight)
                    ?: extractScaledFrame(retriever, FALLBACK_VIDEO_FRAME_US, targetWidth, targetHeight)
                    ?: extractScaledFrame(retriever, 0L, targetWidth, targetHeight)
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }

        private fun extractScaledFrame(
            retriever: MediaMetadataRetriever,
            timeUs: Long,
            targetWidth: Int,
            targetHeight: Int
        ): Bitmap? {
            return runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        timeUs,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        targetWidth,
                        targetHeight
                    )
                } else {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
            }.getOrNull()
        }

        class Factory(
            private val primaryFactory: VideoFrameDecoder.Factory = VideoFrameDecoder.Factory()
        ) : Decoder.Factory {
            override fun create(
                result: SourceResult,
                options: Options,
                imageLoader: ImageLoader
            ): Decoder? {
                val mime = result.mimeType
                val uriParam = options.parameters.value<String>(PARAM_SOURCE_URI)
                val fileName = runCatching { result.source.fileOrNull()?.name }.getOrNull()

                val isImageMime = mime != null && mime.startsWith("image/", ignoreCase = true)
                if (isImageMime || hasImageExtension(fileName) || hasImageExtension(uriParam)) {
                    return null
                }

                val isVideoMime = mime != null && mime.startsWith("video/", ignoreCase = true)
                val isExplicitVideo = options.parameters.value<Boolean>(PARAM_IS_VIDEO) == true
                val isVideo = isVideoMime ||
                    isExplicitVideo ||
                    hasVideoExtension(fileName) ||
                    looksLikeVideoUri(options.context, uriParam)

                if (!isVideo) return null
                return ResilientVideoFrameDecoder(result, options, imageLoader, primaryFactory)
            }
        }
    }
}
