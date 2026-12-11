package com.notessync.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.notessync.app.data.backup.BackupPolicy
import com.notessync.app.settings.BackupFrequency
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@OptIn(FlowPreview::class)
@Composable
internal fun DesktopAutoBackup(store: DesktopStore, settings: DesktopSettings, active: Boolean): Boolean {
    val frequency = settings.backupFrequency
    val stamp = settings.autoBackupConfiguredAt
    var failed by remember(store, stamp) { mutableStateOf(false) }
    LaunchedEffect(store, frequency, stamp, active) {
        if (!active || stamp <= 0 || frequency == BackupFrequency.MANUAL) return@LaunchedEffect
        suspend fun capture(noteChanged: Boolean): Boolean {
            val saved: Boolean? = withContext(Dispatchers.IO) {
                val sample = store.current.settings
                if (sample.autoBackupConfiguredAt != stamp || sample.backupFrequency != frequency ||
                    !BackupPolicy.isDue(frequency, noteChanged, sample.lastAutoBackupAt, System.currentTimeMillis())) {
                    return@withContext null
                }
                try {
                    store.syncGate.pauseAutomatic().use {
                        store.syncGate.transfer(automatic = false) {
                            val fresh = store.current.settings
                            if (fresh.autoBackupConfiguredAt == stamp && fresh.backupFrequency == frequency &&
                                BackupPolicy.isDue(frequency, noteChanged, fresh.lastAutoBackupAt, System.currentTimeMillis())) {
                                DesktopBackup(store).createAutomatic()
                                true
                            } else null
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    false
                }
            }
            if (saved != null) failed = !saved
            return saved != false
        }
        if (frequency == BackupFrequency.AFTER_NOTE) {
            store.library.map { Triple(it.notebooks, it.notes, it.workspace) }.distinctUntilChanged().drop(1)
                .debounce(1_500).collect { capture(true) }
        } else {
            while (true) {
                val saved = capture(false)
                val last = store.current.settings.lastAutoBackupAt
                val remaining = frequency.intervalMillis - (System.currentTimeMillis() - last).coerceAtLeast(0)
                delay(if (saved) remaining.coerceIn(1_000L, frequency.intervalMillis) else 60 * 60 * 1_000L)
            }
        }
    }
    return failed
}
