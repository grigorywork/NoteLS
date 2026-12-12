package com.notessync.app.ui.tasks

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.notessync.app.i18n.uiText

// The previous two independent two-digit fields allowed 99 hours plus 99 minutes.
internal const val MAX_TASK_CUSTOM_COUNTDOWN_MINUTES = 99L * 60L + 99L

@Composable
internal fun CountdownDurationDialog(
    initialMinutes: Long,
    maxMinutes: Long,
    onDismiss: () -> Unit,
    onStart: (Long) -> Boolean,
    onStartUntil: (Long) -> Boolean,
    showDays: Boolean = false,
    enabled: Boolean = true,
    title: String = uiText("Своё время"),
    maxEndAt: Long? = null
) {
    val duration = rememberScrollDurationPickerState(initialMinutes, maxMinutes, showDays)
    var choosingEnd by rememberSaveable { mutableStateOf(false) }
    if (choosingEnd) {
        CountdownDeadlineDialog(value = null, onDismiss = { choosingEnd = false }, enabled = enabled,
            timeTitle = "Время окончания", maxEndAt = maxEndAt, onStart = { target ->
                val started = onStartUntil(target)
                if (started) onDismiss()
                started
            })
    } else {
        AlertDialog(
            title = { Text(title) },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    ScrollDurationPicker(duration)
                    TextButton(onClick = { choosingEnd = true }, enabled = enabled) {
                        Text(uiText("Дата и время окончания…"))
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = enabled && duration.totalMinutes > 0L, onClick = {
                    if (onStart(duration.totalMinutes * 60_000L)) onDismiss()
                }) { Text(uiText("Запустить")) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(uiText("Отмена")) } },
            onDismissRequest = onDismiss
        )
    }
}
