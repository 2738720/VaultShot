package com.vaultshot.app.domain.intents

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

import com.vaultshot.app.domain.backup.GoogleDriveOAuthManager

sealed interface IncomingSystemIntent {
    val nonce: Long

    data class OAuthRedirect(
        val uri: Uri,
        override val nonce: Long = System.nanoTime()
    ) : IncomingSystemIntent

    data class ViewMedia(
        val uri: Uri,
        val mimeType: String?,
        override val nonce: Long = System.nanoTime()
    ) : IncomingSystemIntent

    data class PickMedia(
        val allowMultiple: Boolean,
        val mimeType: String?,
        override val nonce: Long = System.nanoTime()
    ) : IncomingSystemIntent

    data class ShareToVault(
        val uris: List<Uri>,
        val mimeType: String?,
        val sharedText: String?,
        override val nonce: Long = System.nanoTime()
    ) : IncomingSystemIntent
}

object IncomingIntentParser {

    fun parse(intent: Intent?): IncomingSystemIntent? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                when {
                    uri != null && GoogleDriveOAuthManager.isOAuthRedirectUri(uri) -> {
                        IncomingSystemIntent.OAuthRedirect(uri = uri)
                    }
                    uri != null -> {
                        IncomingSystemIntent.ViewMedia(
                            uri = uri,
                            mimeType = intent.type
                        )
                    }
                    else -> null
                }
            }

            Intent.ACTION_PICK,
            Intent.ACTION_GET_CONTENT -> {
                val allowMultiple = intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
                val resolvedMime = intent.type ?: intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)
                    ?.firstOrNull()
                IncomingSystemIntent.PickMedia(
                    allowMultiple = allowMultiple,
                    mimeType = resolvedMime
                )
            }

            Intent.ACTION_SEND -> {
                val streamUri = IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_STREAM,
                    Uri::class.java
                ) ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                if (streamUri != null) {
                    IncomingSystemIntent.ShareToVault(
                        uris = listOf(streamUri),
                        mimeType = intent.type,
                        sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                    )
                } else {
                    null
                }
            }

            Intent.ACTION_SEND_MULTIPLE -> {
                val streamUris = IntentCompat.getParcelableArrayListExtra(
                    intent,
                    Intent.EXTRA_STREAM,
                    Uri::class.java
                ).orEmpty().ifEmpty {
                    buildList {
                        val clip = intent.clipData
                        if (clip != null) {
                            for (i in 0 until clip.itemCount) {
                                clip.getItemAt(i)?.uri?.let(::add)
                            }
                        }
                    }
                }.distinct()

                if (streamUris.isNotEmpty()) {
                    IncomingSystemIntent.ShareToVault(
                        uris = streamUris,
                        mimeType = intent.type,
                        sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                    )
                } else {
                    null
                }
            }

            else -> null
        }
    }
}
