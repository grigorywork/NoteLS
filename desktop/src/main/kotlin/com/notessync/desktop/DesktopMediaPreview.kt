package com.notessync.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip

internal data class MediaPreviewRequest(val mime: String, val path: () -> Path) {
    val photo get() = mime.startsWith("image/")
}

private val supportedMediaPreview = setOf("image/jpeg", "image/png", "image/gif", "image/bmp", "audio/wav", "audio/x-wav", "audio/wave")

internal fun previewableMedia(mime: String): Boolean = mime in supportedMediaPreview

@Composable
internal fun DesktopMediaPreview(request: MediaPreviewRequest, dismiss: () -> Unit) {
    val player = remember(request) { WavPreview() }
    var bitmap by remember(request) { mutableStateOf<ImageBitmap?>(null) }
    var loading by remember(request) { mutableStateOf(true) }
    var error by remember(request) { mutableStateOf(false) }
    DisposableEffect(player) { onDispose { player.close() } }
    LaunchedEffect(request) {
        try {
            bitmap = withContext(Dispatchers.IO) {
                val file = request.path()
                if (request.photo) readPreview(file) else {
                    player.prepare(file)
                    null
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            error = true
        } finally {
            loading = false
        }
    }
    Form(if (request.photo) t("Фото", "Photo") else t("Аудиозапись", "Audio"), dismiss) {
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (error) Text(t("Не удалось открыть вложение.", "The attachment could not be opened."),
            color = MaterialTheme.colorScheme.error)
        else if (request.photo) bitmap?.let {
            Image(it, t("Вложенное фото", "Attached photo"), Modifier.fillMaxWidth().heightIn(max = 440.dp))
        } else {
            TextButton(onClick = player::play) { Text(t("Воспроизвести", "Play")) }
            TextButton(onClick = player::pause) { Text(t("Пауза", "Pause")) }
        }
    }
}

private fun readPreview(path: Path): ImageBitmap {
    return requireNotNull(ImageIO.createImageInputStream(path.toFile())).use { input ->
        val readers = ImageIO.getImageReaders(input)
        check(readers.hasNext())
        val reader = readers.next()
        try {
            reader.setInput(input, true, true)
            val width = reader.getWidth(0)
            val height = reader.getHeight(0)
            require(width > 0 && height > 0 && width.toLong() * height <= 128_000_000)
            val sample = ((maxOf(width, height) + 1_199) / 1_200).coerceAtLeast(1)
            val params = reader.defaultReadParam.apply { setSourceSubsampling(sample, sample, 0, 0) }
            reader.read(0, params).toComposeImageBitmap()
        } finally {
            reader.dispose()
        }
    }
}

private class WavPreview : AutoCloseable {
    private var clip: Clip? = null
    private var closed = false

    fun prepare(path: Path) {
        val opened = AudioSystem.getClip()
        try {
            AudioSystem.getAudioInputStream(path.toFile()).use(opened::open)
            synchronized(this) {
                check(!closed)
                clip = opened
            }
        } catch (failure: Exception) {
            opened.close()
            throw failure
        }
    }

    @Synchronized
    fun play() {
        clip?.let {
            if (it.framePosition >= it.frameLength) it.framePosition = 0
            it.start()
        }
    }

    @Synchronized
    fun pause() { clip?.stop() }

    @Synchronized
    override fun close() {
        closed = true
        clip?.close()
        clip = null
    }
}
