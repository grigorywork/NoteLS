package com.notessync.app.ui.tasks

import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.notessync.app.i18n.uiText

enum class TaskPriority(val value: Int, private val labelRu: String, val light: Long, val dark: Long) {
    NONE(0, "Без приоритета", 0xFF616161, 0xFFBDBDBD),
    LOW(1, "Низкий", 0xFF806000, 0xFFFFD54F),
    MEDIUM(2, "Средний", 0xFFA84300, 0xFFFFB74D),
    HIGH(3, "Высокий", 0xFFB71C1C, 0xFFEF9A9A);
    val label: String get() = uiText(labelRu)
    companion object { fun from(value: Int) = entries.firstOrNull { it.value == value } ?: NONE }
}

@Composable
fun priorityColor(value: Int): Color = TaskPriority.from(value).let {
    Color(if (LocalContentColor.current.luminance() > 0.5f) it.dark else it.light)
}
