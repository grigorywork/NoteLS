package com.notessync.app.reminders

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.room.withTransaction
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.i18n.uiText
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Uses the existing event-driven alert privacy binding; no new observer, ticker or service. */
internal object ReminderAlerts {
    const val OWNER = "notels_reminder_owner"
    private val tag = Regex("^notels:(reminder|timer):([0-9]+)$")
    private val lock = Mutex()
    private fun parent(value: String?) = value?.let { tag.matchEntire(it)?.groupValues?.get(2)?.toLongOrNull() }?.takeIf { it > 0 }
    fun parentIds(context: Context): List<Long> = context.getSystemService(NotificationManager::class.java)
        .activeNotifications.mapNotNull { parent(it.tag) }.distinct().sorted()

    suspend fun cleanup(context: Context, db: AppDatabase = AppDatabase.get(context)) = lock.withLock {
        val manager = context.getSystemService(NotificationManager::class.java)
        val posted = manager.activeNotifications.filter { parent(it.tag) != null }
        if (posted.isEmpty()) return@withLock
        db.withTransaction {
            for (batch in posted.chunked(200)) {
                currentCoroutineContext().ensureActive()
                val rows = db.noteDao().getAlarmSnapshots(batch.mapNotNull { parent(it.tag) }.distinct()).associateBy { it.id }
                for (alert in batch) {
                    val row = rows[parent(alert.tag)]
                    val owner = alert.notification.extras.getString(OWNER)
                    val text = alert.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                    if (row == null || row.isDeleted || row.isPurged || (row.isTask && row.isCompleted) || row.syncId != owner ||
                        (row.hidden && text != uiText("Защищённая запись"))) manager.cancel(alert.tag, alert.id)
                }
            }
        }
    }
}
