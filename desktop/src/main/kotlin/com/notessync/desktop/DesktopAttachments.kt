package com.notessync.desktop

import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.core.SyncLimits
import com.notessync.app.sync.protocol.AttachmentDto
import com.notessync.app.sync.protocol.attachmentDisplayName
import com.notessync.app.notes.photos.PhotoDisplaySize
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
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

internal fun AttachmentDto.sameFileAs(other: AttachmentDto): Boolean = syncId == other.syncId &&
    noteSyncId == other.noteSyncId && mimeType == other.mimeType && sizeBytes == other.sizeBytes && sha256 == other.sha256

internal const val MAX_PENDING_ATTACHMENTS = 12

private val mimeByExtension = mapOf(
    "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp",
    "bmp" to "image/bmp", "gif" to "image/gif", "heic" to "image/heic", "heif" to "image/heif",
    "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "ogg" to "audio/ogg",
    "opus" to "audio/ogg", "wav" to "audio/wav", "flac" to "audio/flac", "amr" to "audio/amr",
    "pdf" to "application/pdf", "txt" to "text/plain", "csv" to "text/csv", "zip" to "application/zip",
    "doc" to "application/msword", "xls" to "application/vnd.ms-excel",
    "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
)

internal fun Path.attachmentMime(): String = mimeByExtension[fileName.toString().substringAfterLast('.', "")
    .lowercase(Locale.ROOT)] ?: "application/octet-stream"

internal fun documentAttachment(mime: String): Boolean = !mime.startsWith("image/", ignoreCase = true) &&
    !mime.startsWith("audio/", ignoreCase = true)

private val windowsUnsafeFilename = Regex("[\\\\/:*?\"<>|]")
private val windowsDeviceName = Regex("(?:CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|(?:COM|LPT)[1-9¹²³])")

internal fun safeDesktopAttachmentName(raw: String?): String? {
    val name = attachmentDisplayName(raw)?.replace(windowsUnsafeFilename, "_")?.trimEnd(' ', '.')
        ?.takeIf(String::isNotEmpty) ?: return null
    val stem = name.substringBefore('.').trimEnd().uppercase(Locale.ROOT)
    return if (windowsDeviceName.matches(stem)) attachmentDisplayName("_$name") else name
}

internal class AttachmentTooLargeException : IOException("Attachment is too large")

internal fun Path.checkAttachmentSource() {
    val attributes = Files.readAttributes(this, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    require(attributes.isRegularFile) { "Expected a regular attachment file" }
    if (attributes.size() > SyncLimits.ATTACHMENT_BYTES) throw AttachmentTooLargeException()
}

internal fun stageAttachment(source: Path, directory: Path, noteId: String): StagedAttachment {
    source.checkAttachmentSource()
    val file = Files.createTempFile(directory, "incoming-", ".tmp")
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        val length = DigestInputStream(Files.newInputStream(source, NOFOLLOW_LINKS), digest).use { input ->
            Files.newOutputStream(file).use { output ->
                input.copyBoundedTo(output, SyncLimits.ATTACHMENT_BYTES)
            }
        }
        FileChannel.open(file, WRITE).use { it.force(true) }
        val mime = source.attachmentMime()
        val name = attachmentDisplayName(source.fileName.toString()) ?: "file".takeIf { documentAttachment(mime) }
        val meta = AttachmentDto(uuid(), noteId, mime, length, HexFormat.of().formatHex(digest.digest()), displayName = name)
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
        if (count.toLong() > limit - total) throw AttachmentTooLargeException()
        total += count
        output.write(buffer, 0, count)
    }
}

internal fun Path.containsAttachment(meta: AttachmentDto): Boolean =
    Files.isRegularFile(this, NOFOLLOW_LINKS) && Files.size(this) == meta.sizeBytes &&
        Files.newInputStream(this, NOFOLLOW_LINKS).use { Hashing.sha256Hex(it, meta.sizeBytes) == meta.sha256 }
