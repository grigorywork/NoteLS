package com.notessync.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import com.notessync.app.notes.photos.PhotoDisplaySize
import com.notessync.app.notes.photos.photoSampleSize
import com.notessync.app.sync.core.SyncLimits
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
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

internal fun previewableMedia(mime: String, sizeBytes: Long? = null): Boolean = mime in supportedMediaPreview &&
    (sizeBytes == null || !mime.startsWith("audio/") || sizeBytes in 1..SyncLimits.LEGACY_ATTACHMENT_BYTES)

internal fun inlinePhoto(mime: String): Boolean = mime.startsWith("image/") && previewableMedia(mime)

@Composable
internal fun DesktopInlinePhoto(
    size: PhotoDisplaySize,
    load: () -> Path,
    onResize: ((PhotoDisplaySize) -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    onExport: (() -> Unit)? = null,
    previewHeight: Int = 480
) {
    val minPercent = PhotoDisplaySize.MIN * 100 / PhotoDisplaySize.DEFAULT_WIDTH
    val wanted = minOf(100, size.width * 100 / PhotoDisplaySize.DEFAULT_WIDTH,
        size.height * 100 / PhotoDisplaySize.DEFAULT_HEIGHT).coerceAtLeast(minPercent)
    var controls by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    var bitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var unavailable by remember { mutableStateOf(false) }
    val latestLoad by rememberUpdatedState(load)
    LaunchedEffect(visible, previewHeight) {
        if (!visible) {
            bitmap = null
            unavailable = false
            return@LaunchedEffect
        }
        try {
            bitmap = withContext(Dispatchers.IO) {
                readPreview(latestLoad(), if (previewHeight >= 480) 1024 else 320)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            unavailable = true
        }
    }
    val image = bitmap
    val aspect = image?.let { it.width.toFloat() / it.height } ?: (4f / 3f)
    Column(Modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = minOf(maxWidth, previewHeight.dp * aspect) * (wanted / 100f)
            Surface(
                Modifier.width(width).height((width / aspect).coerceAtLeast(44.dp))
                    .onGloballyPositioned { visible = !it.boundsInWindow().isEmpty },
                shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (image != null) {
                        Image(image, t("Фото заметки", "Note photo"), Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit)
                    } else if (unavailable) {
                        Text(t("Фото недоступно", "Photo unavailable"), Modifier.padding(8.dp))
                    }
                    if (onResize != null || onExport != null) {
                        Surface(
                            Modifier.align(Alignment.TopEnd).padding(4.dp), shape = MaterialTheme.shapes.small,
                            color = desktopOverlayColor(MaterialTheme.colorScheme.surfaceContainerHigh)
                        ) {
                            IconButton(onClick = { controls = !controls }) {
                                Icon(Icons.Default.Settings, t("Размеры фото", "Photo options"))
                            }
                        }
                    }
                }
            }
        }
        if (controls && (onResize != null || onExport != null)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onResize != null) {
                    Text(t("Ширина $wanted%", "Width $wanted%"))
                    TextButton(onClick = { onResize(photoSizeForPercent((wanted - 10).coerceAtLeast(minPercent))) },
                        enabled = wanted > minPercent, modifier = Modifier.menuDescription(t("Уменьшить ширину", "Narrower photo"))) {
                        Text("−")
                    }
                    TextButton(onClick = { onResize(photoSizeForPercent((wanted + 10).coerceAtMost(100))) },
                        enabled = wanted < 100, modifier = Modifier.menuDescription(t("Увеличить ширину", "Wider photo"))) {
                        Text("+")
                    }
                }
                if (onExport != null) TextButton(onClick = onExport) { Text(t("Сохранить фото", "Export photo")) }
                if (onRemove != null) TextButton(onClick = onRemove) { Text(t("Удалить фото", "Remove photo")) }
                TextButton(onClick = { controls = false }) { Text(t("Готово", "Done")) }
            }
        }
    }
}

private fun photoSizeForPercent(percent: Int) = PhotoDisplaySize(
    PhotoDisplaySize.DEFAULT_WIDTH * percent / 100,
    PhotoDisplaySize.DEFAULT_HEIGHT * percent / 100
).bounded()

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

private fun readPreview(path: Path, limit: Int = 1_200): ImageBitmap {
    require(Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.size(path) in 1..SyncLimits.ATTACHMENT_BYTES)
    return requireNotNull(ImageIO.createImageInputStream(path.toFile())).use { input ->
        val readers = ImageIO.getImageReaders(input)
        check(readers.hasNext())
        val reader = readers.next()
        try {
            reader.setInput(input, true, true)
            val width = reader.getWidth(0)
            val height = reader.getHeight(0)
            require(width > 0 && height > 0 && width.toLong() * height <= 128_000_000)
            val sample = photoSampleSize(width, height, limit)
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
        // Clip buffers the entire recording. Keep its old size bound as file attachments get larger.
        require(Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.size(path) in 1..SyncLimits.LEGACY_ATTACHMENT_BYTES)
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
