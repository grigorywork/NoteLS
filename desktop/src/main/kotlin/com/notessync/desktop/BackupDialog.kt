package com.notessync.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.text.input.PasswordVisualTransformation
import java.nio.file.Path

@Composable
internal fun BackupDialog(file: Path, restore: Boolean, busy: Boolean, error: Boolean, dismiss: () -> Unit,
    submit: (String, Boolean) -> Unit) {
    var password by remember(file) { mutableStateOf("") }
    var repeated by remember(file) { mutableStateOf("") }
    var automatic by remember(file) { mutableStateOf(false) }
    val title = if (restore) t("Восстановить копию", "Restore backup") else t("Создать копию", "Create backup")
    val enabled = !busy && if (restore) password.isNotEmpty() else password.length >= 8 && password == repeated
    Form(title, { if (!busy) dismiss() }, confirm = { submit(password, automatic && !restore) }, enabled = enabled,
        confirmLabel = if (restore) t("Восстановить", "Restore") else t("Создать", "Create")) {
        Text(file.fileName.toString())
        if (restore) Text(t("Копия заменит текущую библиотеку Windows, включая настройки.",
            "The backup replaces the current Windows library and its settings."))
        else Text(t("Для восстановления этой копии понадобится пароль от восьми символов.",
            "Keep the backup password. It must have at least eight characters."))
        OutlinedTextField(password, { if (it.length <= 256) password = it }, Modifier.fillMaxWidth(),
            enabled = !busy, singleLine = true, visualTransformation = PasswordVisualTransformation(),
            label = { Text(t("Пароль копии", "Backup password")) })
        if (!restore) OutlinedTextField(repeated, { if (it.length <= 256) repeated = it }, Modifier.fillMaxWidth(),
            enabled = !busy, singleLine = true, visualTransformation = PasswordVisualTransformation(),
            label = { Text(t("Повторите пароль", "Confirm password")) })
        if (!restore) SettingsSwitch(t("Использовать этот пароль для автоматических копий",
            "Use this password for future automatic backups"), automatic, !busy) { automatic = it }
        if (error) Text(
            if (restore) t("Не удалось восстановить копию. Проверьте файл и пароль.",
                "Could not restore the backup. Check the file and password.")
            else t("Не удалось сохранить копию. Проверьте место сохранения и вложения.",
                "Could not save the backup. Check the destination and attachments."),
            color = MaterialTheme.colorScheme.error
        )
    }
}
