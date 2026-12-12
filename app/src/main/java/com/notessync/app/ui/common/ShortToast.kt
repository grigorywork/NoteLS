package com.notessync.app.ui.common

import android.content.Context
import android.os.Build
import android.view.ContextThemeWrapper
import android.widget.Toast

internal fun Context.shortToast(message: CharSequence): Toast {
    // Older Android inflates the toast in the app process and needs platform text attributes.
    val toastContext = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
        val platformTheme = resources.newTheme().apply {
            applyStyle(android.R.style.Theme_Material_Light_NoActionBar, true)
        }
        ContextThemeWrapper(this, platformTheme)
    } else {
        this
    }
    return Toast.makeText(toastContext, message, Toast.LENGTH_SHORT)
}
