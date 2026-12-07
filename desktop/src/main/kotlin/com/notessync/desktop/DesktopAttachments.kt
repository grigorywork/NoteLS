package com.notessync.desktop

import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.core.SyncLimits
import com.notessync.app.sync.protocol.AttachmentDto
import com.notessync.app.notes.photos.PhotoDisplaySize
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.WRITE
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Locale

internal data class AttachmentEdits(
    val added: List<Path> = emptyList(),
    val removed: Set<String> = emptySet(),
    val photoSizes: Map<String, PhotoDisplaySize> = emptyMap(),
    val newPhotoSizes: Map<Path, PhotoDisplaySize> = emptyMap()
) {
    val hasChanges get() = added.isNotEmpty() || removed.isNotEmpty() || photoSizes.isNotEmpty()
}

internal fun AttachmentDto.withPhotoSize(size: PhotoDisplaySize): AttachmentDto {
    require(mimeType.startsWith("image/"))
    val bounded = size.bounded()
    return copy(displayWidthDp = bounded.width, displayHeightDp = bounded.height)
}

internal data class StagedAttachment(val file: Path, val meta: AttachmentDto)

internal const val MAX_PENDING_ATTACHMENTS = 12

private val mediaByExtension = mapOf(
    "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp",
    "bmp" to "image/bmp", "gif" to "image/gif", "heic" to "image/heic", "heif" to "image/heif",
    "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "ogg" to "audio/ogg",
    "opus" to "audio/ogg", "wav" to "audio/wav", "flac" to "audio/flac", "amr" to "audio/amr"
)

internal fun Path.mediaMime(): String? = mediaByExtension[fileName.toString().substringAfterLast('.', "")
    .lowercase(Locale.ROOT)]

internal fun stageAttachment(source: Path, directory: Path, noteId: String): StagedAttachment {
    val mime = requireNotNull(source.mediaMime()) { "Unsupported media file" }
    require(Files.isRegularFile(source, NOFOLLOW_LINKS) && Files.size(source) in 1..SyncLimits.ATTACHMENT_BYTES)
    val file = Files.createTempFile(directory, "incoming-", ".tmp")
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        val length = DigestInputStream(Files.newInputStream(source, NOFOLLOW_LINKS), digest).use { input ->
            Files.newOutputStream(file).use { output ->
                val count = input.copyBoundedTo(output, SyncLimits.ATTACHMENT_BYTES)
                require(count > 0) { "Empty media file" }
                count
            }
        }
        FileChannel.open(file, WRITE).use { it.force(true) }
        val meta = AttachmentDto(uuid(), noteId, mime, length, HexFormat.of().formatHex(digest.digest()))
        SyncLimits.attachment(meta)
        return StagedAttachment(file, meta)
    } catch (failure: Throwable) {
        runCatching { Files.deleteIfExists(file) }.exceptionOrNull()?.let(failure::addSuppressed)
        throw failure
    }
}

internal fun java.io.InputStream.copyBoundedTo(output: java.io.OutputStream, limit: Long): Long {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val count = read(buffer)
        if (count < 0) return total
        total += count
        require(total <= limit) { "Media file is too large" }
        output.write(buffer, 0, count)
    }
}

internal fun Path.containsAttachment(meta: AttachmentDto): Boolean =
    Files.isRegularFile(this, NOFOLLOW_LINKS) && Files.size(this) == meta.sizeBytes &&
        Files.newInputStream(this, NOFOLLOW_LINKS).use { Hashing.sha256Hex(it, meta.sizeBytes) == meta.sha256 }
