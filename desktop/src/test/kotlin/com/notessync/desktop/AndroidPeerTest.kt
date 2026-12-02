package com.notessync.desktop

import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.documentBoardTemplate
import com.notessync.app.notes.board.documentStageNames
import com.notessync.app.notes.board.planTemplate
import com.notessync.app.sync.auto.AUTO_PORT
import com.notessync.app.sync.auto.AutoNetwork
import com.notessync.app.sync.auto.AutoPhase
import com.notessync.app.sync.auto.AutomaticEngine
import com.notessync.app.sync.auto.PeerEndpoint
import com.notessync.app.sync.crypto.PairingSecret
import com.notessync.app.sync.qr.SyncQr
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withTimeout
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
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
                    val ephemeral = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
                    val known = DesktopTrustedPeers(data, object : PeerCipher {
                        override val available = true
                        override fun encrypt(bytes: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
                            init(Cipher.ENCRYPT_MODE, ephemeral)
                            iv + doFinal(bytes)
                        }
                        override fun decrypt(bytes: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
                            init(Cipher.DECRYPT_MODE, ephemeral, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
                            doFinal(bytes, 12, bytes.size - 12)
                        }
                    })
                    val result = server.accept().use { socket ->
                        runBlocking {
                            known.load()
                            exchange(desktop, socket, secret, false, known = known)
                        }
                    }
                    assertEquals(1, result.sentNotes)
                    assertTrue(result.receivedNotes >= 1)
                    assertNotNull(desktop.current.notes.values.singleOrNull { it.title == "PhoneInteropSynthetic" })
                    assertEquals(1, known.state.value.peers.size)
                    Files.writeString(evidence.resolve("desktop-roundtrip.txt"), "PhoneInteropSynthetic received by desktop\n")
                    Files.writeString(evidence.resolve("trusted-pairing.txt"), "The signed Android peer negotiated trusted pairing\n")

                    commands.saveNote(null, book, item, true, "DesktopAutoSynthetic", "Automatic exchange", null,
                        board.visibleColumns().first().id)
                    runBlocking {
                        // The Android emulator reaches the runner loopback through its standard 10.0.2.2 gateway.
                        val loopback = InetAddress.getByName("127.0.0.1")
                        val network = object : AutoNetwork {
                            override val address = "10.0.2.2"
                            override fun listen() = ServerSocket(AUTO_PORT, 1, loopback)
                            override fun socket() = Socket()
                            override fun discover(ownId: String, allowed: Set<String>, found: (PeerEndpoint) -> Unit,
                                lost: (String) -> Unit) = Closeable {}
                        }
                        val phases = MutableStateFlow(AutoPhase.PAIR_FIRST)
                        val engine = AutomaticEngine(this, network, known, DesktopSyncSource(desktop), desktop.current.deviceId,
                            "NoteLS Windows", flowOf(Unit), { phases.value = it.phase }, workGate = desktop.syncGate)
                        try {
                            engine.start()
                            withTimeout(45_000) { phases.first { it == AutoPhase.SUCCESS } }
                            Files.writeString(evidence.resolve("automatic-roundtrip.txt"), "Signed Android and Windows resumed the paired session\n")
                        } finally {
                            engine.close()
                            engine.awaitStopped()
                        }
                    }
                }
            }
        } finally {
            Files.deleteIfExists(evidence.resolve("invite.txt"))
            data.toFile().deleteRecursively()
        }
    }
}
