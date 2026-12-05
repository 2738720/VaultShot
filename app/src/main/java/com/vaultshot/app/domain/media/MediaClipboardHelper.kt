package com.vaultshot.app.domain.media

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.vaultshot.app.data.local.ScreenshotEntity
import java.io.File

object MediaClipboardHelper {

    private const val CLIP_LABEL = "VaultShot Media"

    fun resolveClipboardUri(context: Context, entity: ScreenshotEntity): Uri? {
        if (entity.isLocked && !entity.lockboxPath.isNullOrBlank()) {
            val file = File(entity.lockboxPath)
            if (file.exists()) {
                return runCatching {
                    FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file
                    )
                }.getOrNull()
            }
        }

        val parsed = Uri.parse(entity.effectiveMediaUri)
        return when (parsed.scheme) {
            "content" -> parsed
            "file" -> parsed.path?.let { path ->
                val file = File(path)
                if (file.exists()) {
                    runCatching {
                        FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            file
                        )
                    }.getOrNull()
                } else {
                    null
                }
            }
            else -> null
        }
    }

    fun copyMediaToClipboard(context: Context, items: List<ScreenshotEntity>): Int {
        val uris = items.mapNotNull { resolveClipboardUri(context, it) }
        if (uris.isEmpty()) return 0

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clipData = ClipData.newUri(context.contentResolver, CLIP_LABEL, uris.first())
        uris.drop(1).forEach { uri ->
            clipData.addItem(ClipData.Item(uri))
        }
        clipboard.setPrimaryClip(clipData)
        return uris.size
    }
}
