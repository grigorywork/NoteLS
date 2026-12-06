package com.notessync.desktop

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.notessync.app.ai.AiProvider
import com.notessync.app.ai.FreeModelsTransport
import com.notessync.app.ai.GroqQwenTransport
import com.notessync.app.ai.OpenAiTransport
import com.notessync.app.ai.TransformConfig
import com.notessync.app.ai.TransformException
import com.notessync.app.ai.TransformLimits
import com.notessync.app.ai.TransformMode
import com.notessync.app.ai.TransformPhase
import com.notessync.app.ai.TransformProblem
import com.notessync.app.ai.TransformSecrets
import com.notessync.app.ai.TransformSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE

private class DesktopTransformSecrets(directory: Path, provider: AiProvider) : TransformSecrets {
    private val secretName = "text-transform-${provider.name.lowercase(java.util.Locale.ROOT)}"
    private val file = desktopSecretFile(directory, secretName)
    private val cipher = desktopSecretCipher(directory, secretName)

    override suspend fun read(): String? = withContext(Dispatchers.IO) {
        if (!Files.exists(file, NOFOLLOW_LINKS)) return@withContext null
        try {
            check(cipher.available)
            val packed = Files.newInputStream(file, NOFOLLOW_LINKS).use { it.readNBytes(16_385) }
            require(packed.size in 1..16_384)
            val clear = cipher.decrypt(packed)
            try {
                clear.toString(Charsets.UTF_8).also { require(TransformLimits.validKey(it)) }
            } finally {
                clear.fill(0)
            }
        } catch (_: Exception) {
            throw TransformException(TransformProblem.KEY_UNAVAILABLE)
        }
    }

    override suspend fun save(value: String): Unit = withContext(Dispatchers.IO) {
        require(TransformLimits.validKey(value) && cipher.available)
        val clear = value.toByteArray(Charsets.UTF_8)
        val packed = try { cipher.encrypt(clear) } finally { clear.fill(0) }
        val temp = Files.createTempFile(file.parent, ".transform-", ".tmp")
        try {
            Files.write(temp, packed)
            FileChannel.open(temp, WRITE).use { it.force(true) }
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    override suspend fun clear(): Unit = withContext(Dispatchers.IO) {
        Files.deleteIfExists(file)
    }
    override suspend fun present() = read() != null
}

internal data class TransformSelection(val body: String, val start: Int, val end: Int) {
    val text get() = body.substring(start, end)
}

@Composable
internal fun DesktopTransformDialog(source: TransformSelection, settings: DesktopSettings, location: Path, valid: () -> Boolean,
    accept: (String) -> Boolean, dismiss: () -> Unit) {
    val config = settings.transformConfig
    val currentConfig by rememberUpdatedState(config)
    val checkAccess by rememberUpdatedState(valid)
    val replace by rememberUpdatedState(accept)
    val session = remember(source, location) {
        val transport = when (config.provider) {
            AiProvider.LOCAL_RULES, AiProvider.OPENAI -> OpenAiTransport()
            AiProvider.GROQ_QWEN -> GroqQwenTransport()
            AiProvider.GEMINI_FREE, AiProvider.OPENROUTER_GEMMA, AiProvider.OPENROUTER_NEMOTRON -> FreeModelsTransport(config.provider)
        }
        TransformSession({ currentConfig }, DesktopTransformSecrets(location, config.provider), transport,
            current = { checkAccess() }, apply = { replace(it) })
    }
    val state by session.state.collectAsState()
    var mode by remember(source) { mutableStateOf(TransformMode.TEXT) }
    var input by remember(source) { mutableStateOf(source.text) }
    var output by remember(state.result) { mutableStateOf(state.result) }
    val result = state.phase == TransformPhase.RESULT || state.phase == TransformPhase.APPLYING
    val working = state.phase == TransformPhase.WORKING || state.phase == TransformPhase.APPLYING
    DisposableEffect(session) { onDispose { session.close() } }
    LaunchedEffect(state.phase) { if (state.phase == TransformPhase.CLOSED) dismiss() }
    Form(
        if (result) t("Результат преобразования", "Transformation result") else t("Преобразователь текста", "Text transformer"),
        dismiss, enabled = !working && (if (result) output.isNotBlank() else input.isNotBlank() && input.length <= TransformLimits.INPUT),
        confirm = { if (result) session.replace(output) else session.generate(input, mode) },
        confirmLabel = if (result) t("Заменить текст", "Replace text")
            else if (config.provider.isNetwork) t("Отправить", "Send") else t("Преобразовать", "Transform")
    ) {
        Text(config.provider.label + if (config.provider.isNetwork && config.model.isNotBlank()) " · ${config.model}" else "",
            style = MaterialTheme.typography.titleSmall)
        if (result) {
            OutlinedTextField(output, { if (it.length <= TransformLimits.OUTPUT) output = it }, Modifier.fillMaxWidth(),
                enabled = !working, minLines = 4, maxLines = 9, label = { Text(t("Предпросмотр", "Preview")) })
        } else {
            Choice(mode.label, TransformMode.entries.map { it to it.label }, enabled = !working) { mode = it }
            OutlinedTextField(input, { if (it.length <= TransformLimits.INPUT) input = it }, Modifier.fillMaxWidth(),
                enabled = !working, minLines = 4, maxLines = 9, label = { Text(t("Исходный текст", "Source text")) })
            if (config.provider.isNetwork) Text(
                t("При отправке этот текст получит ${config.provider.serviceName}.",
                    "${config.provider.serviceName} receives this text when you send it."),
                style = MaterialTheme.typography.bodySmall)
        }
        if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.problem?.let { Text(transformError(it), color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
internal fun TransformSettings(settings: DesktopSettings, location: Path, busy: Boolean,
    update: ((DesktopSettings) -> DesktopSettings) -> Unit) {
    val provider = settings.transformProvider
    val secrets = remember(location, provider) { DesktopTransformSecrets(location, provider) }
    val scope = rememberCoroutineScope()
    var key by remember(provider) { mutableStateOf("") }
    var available by remember(provider) { mutableStateOf(false) }
    var saving by remember(provider) { mutableStateOf(false) }
    var error by remember(provider) { mutableStateOf(false) }
    var model by remember(settings.transformModel) { mutableStateOf(settings.transformModel) }
    LaunchedEffect(secrets) {
        if (provider.isNetwork) {
            try { available = secrets.present() } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { error = true }
        }
    }
    val ready = !busy && !saving
    SettingsSwitch(t("Преобразователь текста", "Text transformer"), settings.transformEnabled, ready) { enabled ->
        update { it.copy(transformEnabled = enabled) }
    }
    SettingsChoice(t("Провайдер", "Provider"), provider, AiProvider.entries.map { it to it.label }, ready) { chosen ->
        update { it.copy(transformProvider = chosen) }
    }
    if (provider.isNetwork) {
        if (provider.fixedModel != null) Text(provider.fixedModel.orEmpty())
        else {
            OutlinedTextField(model, { if (it.length <= 160) model = it }, Modifier.fillMaxWidth(),
                singleLine = true, enabled = ready, label = { Text(t("Модель API", "API model")) })
            TextButton(onClick = { update { it.copy(transformModel = model.trim()) } },
                enabled = ready && model != settings.transformModel && TransformLimits.validModel(model.trim())) {
                Text(t("Сохранить модель", "Save model"))
            }
        }
        OutlinedTextField(key, { if (it.length <= 4096) key = it }, Modifier.fillMaxWidth(), singleLine = true,
            visualTransformation = PasswordVisualTransformation(), enabled = ready, label = { Text("API key · ${provider.serviceName}") })
        fun changeKey(remove: Boolean) {
            val value = key.trim()
            key = ""
            saving = true
            scope.launch {
                try {
                    if (remove) secrets.clear() else secrets.save(value)
                    available = !remove
                    error = false
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    error = true
                } finally {
                    saving = false
                }
            }
        }
        TextButton(onClick = { changeKey(false) }, enabled = ready && TransformLimits.validKey(key.trim())) {
            Text(t("Сохранить ключ", "Save key"))
        }
        if (available) TextButton(onClick = { changeKey(true) }, enabled = ready) { Text(t("Удалить сохранённый ключ", "Remove saved key")) }
        if (error) Text(transformError(TransformProblem.KEY_UNAVAILABLE), color = MaterialTheme.colorScheme.error)
    }
}

private fun transformError(problem: TransformProblem) = when (problem) {
    TransformProblem.KEY_MISSING, TransformProblem.KEY_UNAVAILABLE ->
        t("Добавьте действующий API-ключ в настройках.", "Set a valid API key in Settings.")
    TransformProblem.MODEL_MISSING -> t("Укажите модель в настройках.", "Select a model in Settings.")
    TransformProblem.EMPTY, TransformProblem.TOO_LARGE, TransformProblem.OUTPUT_LIMIT ->
        t("Проверьте длину выбранного текста.", "Check the selected text length.")
    TransformProblem.NETWORK, TransformProblem.TIMEOUT, TransformProblem.SERVICE_UNAVAILABLE ->
        t("Провайдер сейчас недоступен.", "The provider is currently unavailable.")
    TransformProblem.STALE, TransformProblem.ACCESS, TransformProblem.SAVE ->
        t("Запись изменилась. Откройте преобразователь заново.", "The note changed. Open the transformer again.")
    else -> t("Преобразование не завершилось.", "Transformation did not complete.")
}
