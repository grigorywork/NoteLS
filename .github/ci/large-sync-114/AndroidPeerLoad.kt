package com.notessync.desktop

import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.crypto.PairingSecret
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.qr.SyncQr
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AndroidPeerTest {
    private data class MediaGroup(val mime: String, val bytes: Long, val sha256: String)

    @Test fun exchangesLargeLibrariesInBothDirections() {
        val evidence = Path.of(requireNotNull(System.getenv("NOTELS_PEER_EVIDENCE")))
        val expectedMedia = Files.readAllLines(evidence.resolve("expected-media.tsv")).associate { line ->
            val (mime, bytes, sha256, count) = line.split('\t')
            MediaGroup(mime, bytes.toLong(), sha256) to count.toInt()
        }
        assertEquals(30, expectedMedia.size)
        assertEquals(32_100, expectedMedia.values.sum())
        val data = Files.createTempDirectory("notels-large-peer-")
        try {
            DesktopStore(data).use { desktop ->
                val body = "Д".repeat(512 * 1024)
                desktop.edit { library ->
                    val notes = (1..68).associate { index ->
                        val id = "desktop-load-$index"
                        id to NoteDto(id, "DesktopLoad$index", body, false, false, 1, index + 10L)
                    }
                    library.copy(notes = notes, dirtyNotes = notes.keys)
                }
                ServerSocket(SyncQr.PORT, 1, InetAddress.getByName("127.0.0.1")).use { listener ->
                    val secret = PairingSecret.generate()
                    Files.writeString(evidence.resolve("invite.txt"), secret)
                    listener.soTimeout = 120_000
                    val result = listener.accept().use { socket ->
                        runBlocking { exchange(desktop, socket, secret, false) }
                    }
                    val received = desktop.current.notes.values.filter { it.title.matches(Regex("StressNote[0-9]{5}")) }
                    assertEquals(10_700, received.size)
                    assertEquals(10_700, result.receivedNotes)
                    assertEquals(68, result.sentNotes)
                    assertEquals(0, result.conflicts)
                    assertEquals(10_768, desktop.current.notes.size)
                    assertTrue(received.all { !it.tablesData.isNullOrEmpty() && it.attachments.size == 3 })
                    val attachments = received.flatMap { it.attachments }
                    assertEquals(21_400, attachments.count { it.mimeType == "image/jpeg" })
                    assertEquals(10_700, attachments.count { it.mimeType == "audio/mp4" })
                    assertEquals(32_100, result.receivedAttachments)
                    assertEquals(expectedMedia, attachments.groupingBy {
                        MediaGroup(it.mimeType, it.sizeBytes, it.sha256)
                    }.eachCount())
                    val distinct = attachments.distinctBy { it.sha256 }
                    assertEquals(30, distinct.size)
                    for (attachment in distinct) {
                        val file = desktop.files.resolve(attachment.sha256)
                        assertEquals(attachment.sizeBytes, Files.size(file))
                        assertEquals(attachment.sha256, Files.newInputStream(file).use { Hashing.sha256Hex(it, attachment.sizeBytes) })
                    }
                    val text = received.sumOf { it.content.toByteArray(Charsets.UTF_8).size.toLong() }
                    assertEquals(556_077_870L, text)
                    assertTrue(result.bytesSent > 64L * 1024 * 1024)
                    assertTrue(result.bytesReceived > text + attachments.sumOf { it.sizeBytes })
                    Files.writeString(evidence.resolve("desktop-result.json"), """
                        {"notes":${received.size},"tables":${received.size},"photos":21400,"voice_notes":10700,
                         "verified_distinct_attachment_hashes":${distinct.size},"received_attachments":${result.receivedAttachments},
                         "text_bytes":$text,"outgoing_notes":${result.sentNotes},"conflicts":${result.conflicts},
                         "bytes_sent":${result.bytesSent},"bytes_received":${result.bytesReceived},
                         "desktop_scope":"common_linux_peer_jvm","database_bytes":${Files.size(data.resolve("library.sqlite3"))},
                         "unique_media_bytes":${distinct.sumOf { it.sizeBytes }}}
                    """.trimIndent())
                }
            }
        } finally {
            Files.deleteIfExists(evidence.resolve("invite.txt"))
            data.toFile().deleteRecursively()
        }
    }
}
