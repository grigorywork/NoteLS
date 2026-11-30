package com.notessync.app.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.notessync.app.MainActivity

internal object CalendarOpenLinks {
    // The existing calendar intent is also understood by older home-screen entries.
    private const val ACTION = "com.notessync.app.OPEN_PLANNER"
    private val uri = Uri.parse("notels://planner")
    fun intent(context: Context): Intent = Intent(context, MainActivity::class.java)
        .setAction(ACTION).setData(uri)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
    fun matches(intent: Intent): Boolean = intent.action == ACTION && intent.data == uri
}
