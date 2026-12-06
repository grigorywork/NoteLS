package com.notessync.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.notessync.app.sync.protocol.NoteDto
import com.sun.jna.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

internal class DesktopTray private constructor(private val tray: SystemTray, private val icon: TrayIcon) : AutoCloseable {
    fun notify(title: String, message: String) = icon.displayMessage(title, message, TrayIcon.MessageType.INFO)
    override fun close() = tray.remove(icon)

    companion object {
        fun open(show: () -> Unit, exit: () -> Unit): DesktopTray? {
            if (!SystemTray.isSupported()) return null
            return runCatching {
                val image = requireNotNull(DesktopTray::class.java.getResourceAsStream("/notels-tray.png")).use(ImageIO::read)
                val menu = PopupMenu().apply {
                    add(MenuItem(t("Открыть NoteLS", "Open NoteLS")).apply { addActionListener { show() } })
                    add(MenuItem(t("Выход", "Exit")).apply { addActionListener { exit() } })
                }
                val icon = TrayIcon(image, "NoteLS", menu).apply {
                    isImageAutoSize = true
                    addActionListener { show() }
                }
                val tray = SystemTray.getSystemTray()
                tray.add(icon)
                DesktopTray(tray, icon)
            }.getOrNull()
        }
    }
}

private data class DesktopAlert(val id: String, val at: Long, val countdown: Boolean)

private val notifySend = Path.of("/usr/bin/notify-send")

private fun notifyLinux(title: String, message: String) {
    runCatching {
        val process = ProcessBuilder(notifySend.toString(), "--app-name=NoteLS", "--icon=notels",
            "--", title, message)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        process.outputStream.close()
        process.onExit().orTimeout(10, TimeUnit.SECONDS).exceptionally {
            process.destroyForcibly()
        }
    }
}

@Composable
internal fun DesktopReminders(store: DesktopStore, library: Library, tray: DesktopTray?, active: Boolean) {
    val started = remember { System.currentTimeMillis() }
    val delivered = remember { mutableSetOf<DesktopAlert>() }
    val nativeLinux = remember { Platform.isLinux() && Files.isExecutable(notifySend) }
    LaunchedEffect(library.notes, tray, active, nativeLinux) {
        if (!active || tray == null && !nativeLinux) return@LaunchedEffect
        val due = library.notes.values.asSequence().flatMap { note -> note.reminders(started) }
            .filter { it !in delivered }.sortedBy(DesktopAlert::at).toList()
        for (alert in due) {
            while (true) {
                val remaining = alert.at - System.currentTimeMillis()
                if (remaining <= 0) break
                delay(minOf(remaining, 60_000L))
            }
            withContext(Dispatchers.IO) {
                synchronized(store) {
                    val fresh = store.current
                    val note = fresh.notes[alert.id] ?: return@synchronized
                    if (!fresh.settings.notifications || alert !in note.reminders(started) || !delivered.add(alert)) return@synchronized
                    val owner = fresh.notebooks[note.notebookSyncId]
                    val hidden = note.isProtected || note.diary == true || owner?.needsPassword() == true ||
                        (owner == null && note.notebookSyncId != null)
                    val text = if (hidden) t("Защищённая запись", "Protected item") else displayTitle(note).take(120)
                    val title = if (alert.countdown) t("Время вышло", "Time is up") else t("Напоминание", "Reminder")
                    if (nativeLinux) notifyLinux(title, text) else tray?.notify(title, text)
                }
            }
        }
    }
}

private fun NoteDto.reminders(after: Long): List<DesktopAlert> {
    if (deleted || purged == true || isTask && isCompleted) return emptyList()
    return listOfNotNull(
        reminderAt?.takeIf { it >= after }?.let { DesktopAlert(syncId, it, countdown = false) },
        taskCountdownEndAt?.takeIf { isTask && it >= after }?.let { DesktopAlert(syncId, it, countdown = true) }
    )
}
