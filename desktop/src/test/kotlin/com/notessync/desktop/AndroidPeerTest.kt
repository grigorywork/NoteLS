package com.notessync.desktop

import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.documentBoardTemplate
import com.notessync.app.notes.board.documentStageNames
import com.notessync.app.notes.board.planTemplate
import com.notessync.app.sync.crypto.PairingSecret
import com.notessync.app.sync.qr.SyncQr
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AndroidPeerTest {
    @Test fun signedPhoneClientExchangesChangesInBothDirections() {
        val evidence = Path.of(requireNotNull(System.getenv("NOTELS_PEER_EVIDENCE")))
        val data = Files.createTempDirectory("notels-android-peer-")
        try {
            DesktopStore(data).use { desktop ->
                val commands = WorkspaceCommands(desktop)
                val book = commands.createNotebook("DesktopInteropWork")
                commands.setObjectMode(book, true)
                val item = commands.createObject(book, "DesktopInteropObject")
                val template = documentBoardTemplate("Документы", documentStageNames)
                val before = (desktop.current.decodedBoard(book, item) as BoardPayload.Editable).board
                commands.applyTemplate(book, item, template, before.planTemplate(template), emptyMap())
                val board = (desktop.current.decodedBoard(book, item) as BoardPayload.Editable).board
                commands.saveNote(null, book, item, true, "DesktopInteropSynthetic", "BothDirections", null,
                    board.visibleColumns().first().id)

                ServerSocket(SyncQr.PORT, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                    val secret = PairingSecret.generate()
                    Files.writeString(evidence.resolve("invite.txt"), secret)
                    server.soTimeout = 90_000
                    val result = server.accept().use { socket -> runBlocking { exchange(desktop, socket, secret, false) } }
                    assertEquals(1, result.sentNotes)
                    assertTrue(result.receivedNotes >= 1)
                    assertNotNull(desktop.current.notes.values.singleOrNull { it.title == "PhoneInteropSynthetic" })
                    Files.writeString(evidence.resolve("desktop-roundtrip.txt"), "PhoneInteropSynthetic received by desktop\n")
                }
            }
        } finally {
            Files.deleteIfExists(evidence.resolve("invite.txt"))
            data.toFile().deleteRecursively()
        }
    }
}
