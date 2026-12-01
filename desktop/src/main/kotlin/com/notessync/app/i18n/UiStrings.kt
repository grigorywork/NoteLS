package com.notessync.app.i18n

import java.util.Locale

// Desktop adapter for messages emitted by the shared transport.
@Suppress("UNUSED_PARAMETER")
internal fun uiText(key: String, vararg arguments: Any?, context: String? = null): String =
    if (arguments.isEmpty()) key else String.format(Locale.getDefault(), key, *arguments)
