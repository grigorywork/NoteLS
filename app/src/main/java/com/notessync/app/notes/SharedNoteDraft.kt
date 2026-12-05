package com.notessync.app.notes

import android.content.Intent
import android.os.BadParcelableException

internal data class SharedNoteDraft(val content: String, val title: String = "") {
    companion object {
        fun handles(intent: Intent): Boolean =
            intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_PROCESS_TEXT

        fun read(intent: Intent): SharedNoteDraft? = try {
            when (intent.action) {
                Intent.ACTION_SEND -> {
                    val content = when (intent.type) {
                        "text/plain", "text/html" -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
                            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
                        else -> null
                    }
                    content?.takeIf { it.isNotBlank() }?.let {
                        SharedNoteDraft(it.toString(), intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString().orEmpty())
                    }
                }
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
    }
}
