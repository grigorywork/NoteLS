package com.notessync.app.data.attachments

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.sync.core.SyncLimits
import com.notessync.app.sync.protocol.attachmentDisplayName
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID

internal data class StoredAttachment(
    val file: File,
    val mimeType: String,
    val sizeBytes: Long,
    val displayName: String
)

/** Local document imports use the same bounded disk writer as photo imports. */
internal class FileAttachmentStore(context: Context) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val directory = File(app.filesDir, "attachments")
    private val authority = "${app.packageName}.fileprovider"
    private val writer = PhotoFileWriter(SyncLimits.ATTACHMENT_BYTES)

    fun import(uri: Uri, syncId: String): StoredAttachment {
        requireExternalContent(uri)
        val rawName = try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameColumn >= 0 && cursor.moveToFirst()) cursor.getString(nameColumn) else null
            }
        } catch (_: Exception) { null }
        val name = attachmentDisplayName(rawName ?: uri.lastPathSegment) ?: "file"
        val declared = try { resolver.getType(uri)?.lowercase(Locale.ROOT)?.takeIf(mimeType::matches) }
        catch (_: Exception) { null }
        val mime = declared?.takeUnless { it == OCTET_STREAM }
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase(Locale.ROOT))
            ?: OCTET_STREAM
        val target = destination(syncId)
        val size = resolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
            if (descriptor.length > SyncLimits.ATTACHMENT_BYTES) throw PhotoTooLargeException()
            descriptor.createInputStream().use { writer.write(it, target) }
        } ?: throw IOException("Cannot open the selected file")
        return StoredAttachment(target, mime, size, name)
    }

    fun deleteUncommitted(syncId: String) { destination(syncId).delete() }

    fun viewIntent(attachment: AttachmentEntity): Intent? {
        val file = fileFor(attachment) ?: return null
        val name = attachmentDisplayName(attachment.displayName) ?: "file"
        val uri = FileProvider.getUriForFile(app, authority, file, name)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, attachment.mimeType.takeIf(mimeType::matches) ?: OCTET_STREAM)
            .apply {
                clipData = ClipData.newRawUri(name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
    }

    fun saveCopy(attachment: AttachmentEntity, destination: Uri, canRead: () -> Boolean): Boolean {
        requireExternalContent(destination)
        val file = fileFor(attachment) ?: return false
        if (!canRead()) return false
        return file.inputStream().use { input ->
            resolver.openOutputStream(destination, "wt")?.use { output ->
                val buffer = ByteArray(32 * 1024)
                var copied = 0L
                while (true) {
                    check(canRead() && !Thread.currentThread().isInterrupted) { "Attachment access changed" }
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(count <= attachment.sizeBytes - copied) { "Attachment size changed" }
                    output.write(buffer, 0, count)
                    copied += count
                }
                copied == attachment.sizeBytes
            } ?: false
        }
    }

    private fun fileFor(attachment: AttachmentEntity): File? {
        val root = directory.canonicalFile
        val file = File(attachment.filePath).canonicalFile
        return file.takeIf { it != root && it.toPath().startsWith(root.toPath()) && it.isFile &&
            attachment.sizeBytes in 0..SyncLimits.ATTACHMENT_BYTES && it.length() == attachment.sizeBytes }
    }

    private fun requireExternalContent(uri: Uri) {
        val source = uri.authority?.substringAfterLast('@')
        require(uri.scheme == ContentResolver.SCHEME_CONTENT && !source.isNullOrBlank() &&
            !source.equals(authority, ignoreCase = true)) { "Invalid file provider" }
    }

    private fun destination(syncId: String): File {
        require(UUID.fromString(syncId).toString() == syncId)
        return File(directory, syncId)
    }

    private companion object {
        const val OCTET_STREAM = "application/octet-stream"
        val mimeType = Regex("[a-zA-Z0-9][a-zA-Z0-9.+_-]{0,126}/[a-zA-Z0-9][a-zA-Z0-9.+_-]{0,126}")
    }
}
