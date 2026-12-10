package com.notessync.app.notes

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.BadParcelableException
import androidx.core.content.IntentCompat

internal data class SharedNoteDraft(val content: String, val title: String = "", val files: List<Uri> = emptyList()) {
    companion object {
        fun handles(intent: Intent): Boolean =
            intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE ||
                intent.action == Intent.ACTION_PROCESS_TEXT

        fun read(intent: Intent): SharedNoteDraft? = try {
            when (intent.action) {
                Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> readShare(intent)
                Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
                    ?.takeIf { intent.type == "text/plain" && it.isNotBlank() }
                    ?.let { SharedNoteDraft(it.toString()) }
                else -> null
            }
        } catch (_: BadParcelableException) {
            null
        } catch (_: ClassCastException) {
            null
        }

        private fun readShare(intent: Intent): SharedNoteDraft? {
            val files = linkedSetOf<Uri>()
            fun add(uri: Uri?) {
                if (uri != null && uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank()) files.add(uri)
            }
            if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?.forEach(::add)
            } else {
                add(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            }
            val clip = intent.clipData
            if (clip != null) for (index in 0 until clip.itemCount) add(clip.getItemAt(index).uri)
            val content = if (files.isNotEmpty() || intent.type == "text/plain" || intent.type == "text/html") {
                intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
                    ?: clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
            } else null
            if (files.isEmpty() && content.isNullOrBlank()) return null
            return SharedNoteDraft(content?.toString().orEmpty(),
                intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString().orEmpty(), files.toList())
        }
    }
}
