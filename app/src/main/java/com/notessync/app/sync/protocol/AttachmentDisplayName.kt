package com.notessync.app.sync.protocol

internal const val MAX_ATTACHMENT_NAME_LENGTH = 255

/** Preserve a display label without letting a provider name supply a path or override its text direction. */
internal fun attachmentDisplayName(raw: String?): String? {
    val basename = raw?.substringAfterLast('/')?.substringAfterLast('\\') ?: return null
    val bounded = basename.filterNot {
        it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069'
    }.trim().take(MAX_ATTACHMENT_NAME_LENGTH)
    val name = if (bounded.lastOrNull()?.isHighSurrogate() == true) bounded.dropLast(1).trimEnd() else bounded.trimEnd()
    return name.takeUnless { it.isEmpty() || it == "." || it == ".." }
}
