package com.vaultshot.app.domain.share

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.MediaType
import okhttp3.RequestBody
import okio.Buffer
import okio.BufferedSink
import okio.ForwardingSink
import okio.buffer

/**
 * Wraps a standard OkHttp [RequestBody] (e.g. `file.asRequestBody(...)`) using a simple
 * [ForwardingSink] to report exact bytes written without manually slicing or altering bytes.
 */
internal class ProgressRequestBody(
    private val delegate: RequestBody,
    private val coroutineContext: CoroutineContext? = null,
    private val onProgress: (bytesWritten: Long, totalBytes: Long) -> Unit
) : RequestBody() {

    override fun contentType(): MediaType? = delegate.contentType()

    override fun contentLength(): Long = delegate.contentLength()

    override fun writeTo(sink: BufferedSink) {
        val total = contentLength()
        var written = 0L
        val forwardingSink = object : ForwardingSink(sink) {
            override fun write(source: Buffer, byteCount: Long) {
                coroutineContext?.ensureActive()
                super.write(source, byteCount)
                written += byteCount
                onProgress(written, total)
            }
        }
        val bufferedSink = forwardingSink.buffer()
        delegate.writeTo(bufferedSink)
        bufferedSink.flush()
    }
}

/**
 * Resolves [payload] to an existing, flushed, non-empty [File] on disk (spooling to a temp file
 * and flushing/closing before read if [ResolvedUploadFile.file] is null) so callers can use
 * OkHttp's standard `file.asRequestBody(...)` with guaranteed exact `contentLength()`.
 */
internal inline fun <T> withResolvedUploadFile(
    context: Context,
    payload: ResolvedUploadFile,
    fileName: String,
    block: (File) -> T
): T {
    val existing = payload.file
    if (existing != null) {
        if (!existing.exists() || !existing.isFile || existing.length() <= 0L) {
            throw IOException("Prepared upload file is missing or empty: ${existing.name}")
        }
        return block(existing)
    }

    val ext = fileName.substringAfterLast('.', "").takeIf { it.isNotBlank() }?.let { ".$it" } ?: ".bin"
    val tempFile = MediaUploadSource.createTempFile(context, "req_", ext)
    try {
        payload.openInputStream().use { input ->
            FileOutputStream(tempFile).use { output ->
                input.copyTo(output, 32 * 1024)
                output.flush()
                runCatching { output.fd.sync() }
            }
        }
        if (!tempFile.exists() || tempFile.length() <= 0L) {
            throw IOException("Prepared upload file is empty: $fileName")
        }
        return block(tempFile)
    } finally {
        runCatching { tempFile.delete() }
    }
}
