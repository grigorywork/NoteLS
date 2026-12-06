package com.notessync.app.ui.notes.photos

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.i18n.uiText
import com.notessync.app.notes.photos.PhotoDisplaySize

private const val SIZE_STEP = 10
private const val MIN_PERCENT = PhotoDisplaySize.MIN * 100 / PhotoDisplaySize.DEFAULT_WIDTH

@Composable
internal fun InlineNotePhoto(
    photo: AttachmentEntity,
    editable: Boolean,
    resizeEnabled: Boolean,
    onSave: (PhotoDisplaySize, (Boolean) -> Unit) -> Unit,
    onRemove: () -> Unit
) {
    val saved = PhotoDisplaySize(photo.displayWidthDp, photo.displayHeightDp).bounded()
    val originalPercent = minOf(
        100, saved.width * 100 / PhotoDisplaySize.DEFAULT_WIDTH,
        saved.height * 100 / PhotoDisplaySize.DEFAULT_HEIGHT
    )
    var editing by rememberSaveable(photo.syncId) { mutableStateOf(false) }
    var percent by rememberSaveable(photo.syncId, saved) { mutableIntStateOf(originalPercent) }
    var pendingPercent by remember(photo.syncId, saved) { mutableStateOf<Int?>(null) }
    var busy by remember(photo.syncId) { mutableStateOf(false) }
    val showControls = editing && editable
    val visiblePercent = if (showControls && resizeEnabled) percent else pendingPercent ?: originalPercent
    val state = rememberPhotoBitmap(photo, 1024)
    val bitmap = (state as? PhotoBitmapState.Ready)?.bitmap
    val aspect = bitmap?.let { it.width.toFloat() / it.height } ?: (4f / 3f)

    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        val width = minOf(maxWidth, 720.dp * aspect) * (visiblePercent / 100f)
        val height = (width / aspect).coerceAtLeast(44.dp)
        Column {
            Box {
                Surface(Modifier.width(width).height(height).testTag("inline-photo"),
                    shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Box(contentAlignment = Alignment.Center) {
                        if (bitmap != null) {
                            Image(remember(bitmap) { bitmap.asImageBitmap() }, uiText("Фото заметки"),
                                Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        } else {
                            val unavailable = state == PhotoBitmapState.Unavailable
                            Icon(if (unavailable) Icons.Default.BrokenImage else Icons.Default.Image,
                                uiText(if (unavailable) "Фото недоступно" else "Подготовка фото"))
                        }
                    }
                }
                if (editable) Surface(
                    Modifier.align(Alignment.TopEnd).padding(4.dp),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = .92f)
                ) {
                    IconButton(enabled = !busy, onClick = {
                        percent = pendingPercent ?: originalPercent
                        editing = !editing
                    }) {
                        Icon(if (resizeEnabled) Icons.Default.AspectRatio else Icons.Default.MoreVert,
                            uiText(if (resizeEnabled) "Размеры фото" else "Ещё"))
                    }
                }
            }
            if (showControls) {
                if (resizeEnabled) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(uiText("Ширина %1\$s%", percent))
                    IconButton(onClick = { percent = (percent - SIZE_STEP).coerceAtLeast(MIN_PERCENT) },
                        enabled = !busy && percent > MIN_PERCENT) {
                        Icon(Icons.Default.Remove, uiText("Уменьшить ширину"))
                    }
                    IconButton(onClick = { percent = (percent + SIZE_STEP).coerceAtMost(100) },
                        enabled = !busy && percent < 100) {
                        Icon(Icons.Default.Add, uiText("Увеличить ширину"))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onRemove, enabled = !busy) { Text(uiText("Удалить фото")) }
                    TextButton(enabled = !busy, onClick = {
                        if (!resizeEnabled || percent == (pendingPercent ?: originalPercent)) editing = false
                        else {
                            val committedPercent = percent
                            val size = PhotoDisplaySize(
                                PhotoDisplaySize.DEFAULT_WIDTH * committedPercent / 100,
                                PhotoDisplaySize.DEFAULT_HEIGHT * committedPercent / 100
                            ).bounded()
                            busy = true
                            onSave(size) { accepted ->
                                if (accepted) {
                                    pendingPercent = committedPercent
                                    editing = false
                                }
                                busy = false
                            }
                        }
                    }) { Text(uiText("Готово")) }
                }
            }
        }
    }
}
