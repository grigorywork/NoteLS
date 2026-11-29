package com.notessync.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.uiText
import com.notessync.app.ui.motion.LocalAppMotion

@Composable
internal fun MotionSettings(enabled: Boolean, onChange: (Boolean) -> Unit) {
    Column(Modifier.padding(bottom = 16.dp)) {
        SettingsToggle(uiText("Плавные переходы"), enabled, onChange,
            Modifier.testTag("settings-motion"), padded = false)
        Text(uiText("Переходы разделов и декоративные эффекты"), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (LocalAppMotion.current.systemDisabled) {
            Text(uiText("Системные анимации отключены"), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("system-motion-disabled"))
        }
    }
}
