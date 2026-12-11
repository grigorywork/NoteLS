package com.notessync.app.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.i18n.uiText
import com.notessync.app.settings.SettingsState
import com.notessync.app.settings.ThemeMode
import com.notessync.app.ui.theme.rememberBaseColorScheme
import com.notessync.appearance.AppColorPreset

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppThemeSettings(state: SettingsState, onSelect: (AppColorPreset) -> Unit) {
    val defaultColors = rememberBaseColorScheme(state.themeMode.isDark(isSystemInDarkTheme()), state.accentColor)
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    Text(uiText("Цветовая тема"), style = MaterialTheme.typography.titleSmall)
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).selectableGroup(),
        maxItemsInEachRow = 2,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AppColorPreset.entries.forEach { preset ->
            val selected = state.appColorPreset == preset
            val dark = preset.dark
            val label = when {
                dark == null -> uiText("По умолчанию", context = "appearance-preset")
                state.uiLanguage == UiLanguage.ENGLISH -> preset.labelEn
                else -> preset.labelRu
            }
            Column(
                Modifier.weight(1f).clip(shape)
                    .border(if (selected) 2.dp else 1.dp, if (selected) colors.primary else colors.outline, shape)
                    .selectable(selected, role = Role.RadioButton, onClick = { onSelect(preset) })
                    .semantics { contentDescription = label }
                    .testTag("settings-app-color-${preset.name}"),
            ) {
                Box(Modifier.fillMaxWidth().height(76.dp)) {
                    if (dark == null) {
                        AppThemePreview(defaultColors.background, defaultColors.surfaceContainer,
                            defaultColors.surfaceVariant, defaultColors.onSurface, defaultColors.primary, defaultColors.onPrimary)
                    } else {
                        AppThemePreview(Color(preset.background), Color(preset.surface), Color(preset.surfaceVariant),
                            Color(preset.foreground), Color(preset.primary), Color(preset.onPrimary))
                    }
                    if (selected) {
                        Icon(Icons.Default.Check, contentDescription = null, tint = colors.onPrimary,
                            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp)
                                .background(colors.primary, CircleShape).padding(4.dp))
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Text(label, modifier = Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelLarge)
                    Text(when (dark) {
                        true -> uiText("Тёмная")
                        false -> uiText("Светлая")
                        null -> themeModeLabel(state.themeMode)
                    }, modifier = Modifier.clearAndSetSemantics {},
                        style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
            }
        }
    }
    if (state.appColorPreset != AppColorPreset.DEFAULT) {
        Text(uiText("Выбери «По умолчанию», чтобы настроить режим и акцент."),
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
internal fun themeModeLabel(mode: ThemeMode): String = when (mode) {
    ThemeMode.SYSTEM -> uiText("Системная")
    ThemeMode.LIGHT -> uiText("Светлая")
    ThemeMode.DARK -> uiText("Тёмная")
}

/** Decorative miniature of the toolbar, search, notes and create button. */
@Composable
private fun AppThemePreview(background: Color, panel: Color, note: Color, ink: Color, action: Color, actionInk: Color) {
    Canvas(Modifier.fillMaxSize().background(background)) {
        val w = size.width
        val corner = CornerRadius(4.dp.toPx())
        fun tile(color: Color, x: Float, y: Int, width: Float, height: Int) {
            drawRoundRect(color, Offset(x * w, y.dp.toPx()), Size(width * w, height.dp.toPx()), corner)
        }
        tile(panel, 0f, 0, 1f, 21)
        tile(ink, .09f, 9, .21f, 3)
        tile(panel, .08f, 27, .84f, 10)
        tile(ink.copy(alpha = .55f), .14f, 31, .32f, 2)
        for (x in listOf(.08f, .52f)) {
            tile(note, x, 42, .4f, 27)
            tile(ink.copy(alpha = .72f), x + .055f, 49, .2f, 3)
            tile(ink.copy(alpha = .38f), x + .055f, 56, .28f, 2)
        }
        val center = Offset(w * .83f, 61.dp.toPx())
        drawCircle(action, 9.dp.toPx(), center)
        val arm = 3.dp.toPx()
        val stroke = 1.5.dp.toPx()
        drawLine(actionInk, center - Offset(arm, 0f), center + Offset(arm, 0f), stroke)
        drawLine(actionInk, center - Offset(0f, arm), center + Offset(0f, arm), stroke)
    }
}
