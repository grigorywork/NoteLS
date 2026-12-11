package com.notessync.app.audit

import android.app.Application
import android.content.ContextWrapper
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.sync.android.RoomSyncDataSource
import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.core.SyncResult
import com.notessync.app.sync.core.SyncSession
import com.notessync.app.sync.crypto.PairingHandshake
import com.notessync.app.sync.protocol.AttachmentDto
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.FrameTransport
import com.notessync.app.sync.protocol.NoteDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.Instant
import java.util.Random
import java.util.UUID

/** Disposable CI source. Fixtures are deterministic synthetic bytes in isolated Room stores. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CloudAttachmentRecoveryAudit {
    private enum class Family {
        SAME_LENGTH, REOPEN_AND_EDIT, LEGACY_HINT, LEGACY_PLACEHOLDER, RECONNECT_RECEIVER_SERVER, RECONNECT_RECEIVER_CLIENT;

        val reconnect get() = this == RECONNECT_RECEIVER_SERVER || this == RECONNECT_RECEIVER_CLIENT
    }

    private data class Scenario(val family: Family, val length: Int, val seed: Long)

    private class Device(app: Application, root: File) : Closeable {
        private val file = File(root, "fixture.db")
        val attachments = File(root, "attachments").apply { check(mkdirs()) }
        private val cache = File(root, "cache").apply { check(mkdirs()) }
        private val context = object : ContextWrapper(app) {
            override fun getFilesDir() = root
            override fun getCacheDir() = cache
            override fun getApplicationContext() = this
        }
        var db = AppDatabase.openForRestore(context, file.absolutePath)
            private set
        var source = RoomSyncDataSource(context, db)
            private set

        fun reopen() {
            db.close()
            db = AppDatabase.openForRestore(context, file.absolutePath)
            source = RoomSyncDataSource(context, db)
        }

        override fun close() = db.close()

        suspend fun seed(note: NoteEntity, meta: AttachmentDto, stored: File, length: Long = meta.sizeBytes,
            expected: String? = null) {
            val id = db.noteDao().upsert(note)
            db.attachmentDao().upsert(AttachmentEntity(syncId = meta.syncId, noteId = id, filePath = stored.absolutePath,
                mimeType = meta.mimeType, sizeBytes = length, displayName = meta.displayName, expectedSyncSha256 = expected))
        }
    }

    private data class Fixture(
        val noteSyncId: String,
        val oldDigest: String,
        val prior: File,
        val remote: NoteDto,
        val bytes: ByteArray,
        val prefix: Int
    )

    // Robolectric's calendar clock does not measure runtime on the CI host.
    private val runtime = Class.forName("java.lang.management.ManagementFactory").getMethod("getRuntimeMXBean").invoke(null)
    private val uptimeMethod = Class.forName("java.lang.management.RuntimeMXBean").getMethod("getUptime")
    private fun uptime(): Long = uptimeMethod.invoke(runtime) as Long

    @Test fun attachmentRecoverySegment() = runBlocking {
        val target = requireNotNull(System.getProperty("notels.audit.active.seconds")).toLong()
            .also { require(it in 1..3600) } * 1000
        val ledger = File(requireNotNull(System.getProperty("notels.audit.ledger")))
        ledger.parentFile?.mkdirs()
        check(ledger.createNewFile()) { "The audit requires a fresh ledger" }
        val seed = (System.getProperty("notels.audit.seed") ?: "2026121101").toLong()
        val random = Random(seed)
        val app: Application = RuntimeEnvironment.getApplication()
        val lengths = listOf(257, FrameTransport.CHUNK_BYTES + 1, FrameTransport.CHUNK_BYTES * 2 + 31)
        val required = Family.entries.flatMap { family -> lengths.map { family to it } }
        val visited = mutableSetOf<Pair<Family, Int>>()
        val stop = System.getProperty("notels.audit.stop.file")?.let(::File)
        ledger.bufferedWriter().use { log ->
            val root = File(app.cacheDir, "attachment-recovery-audit-${UUID.randomUUID()}").apply { check(mkdirs()) }
            val boot = uptime()
            var heartbeat = boot
            var completed = 0
            var active = 0L
            try {
                log.appendLine("# started utc=${Instant.now()} seed=$seed target_ms=$target")
                log.appendLine("outcome\tsequence\tfamily\tcase_seed\tfile_bytes\tstart_host_ms\tend_host_ms\tactive_ms")
                log.flush()
                while (active < target || visited.size < required.size) {
                    check(completed < MAX_SCENARIOS && uptime() - boot <= 3 * target + 60_000) { "Audit budget exhausted before completion" }
                    check(stop?.exists() != true) { "Attachment audit stopped" }
                    val (family, length) = required.getOrNull(completed)
                        ?: (Family.entries[completed % Family.entries.size] to lengths[random.nextInt(lengths.size)])
                    val scenario = Scenario(family, length, random.nextLong())
                    val caseDir = File(root, "case")
                    var started = 0L
                    var ended = 0L
                    val checked = runCatching {
                        try {
                            Device(app, File(caseDir, "receiver")).use { receiver ->
                                val sender = if (family.reconnect) Device(app, File(caseDir, "sender")) else null
                                sender.use {
                                    val fixture = prepare(scenario, receiver, sender)
                                    started = uptime()
                                    try {
                                        withTimeout(15_000) { verify(family, fixture, receiver, sender) }
                                    } finally {
                                        ended = uptime()
                                    }
                                }
                            }
                        } finally {
                            check(caseDir.deleteRecursively()) { "Cannot clear disposable case" }
                        }
                    }
                    val delta = ended - started
                    val credit = if (checked.isSuccess && delta in 1..MAX_WINDOW_MS) delta else 0L
                    val status = when {
                        checked.isFailure -> "failed"
                        credit == 0L -> "excluded"
                        else -> "passed"
                    }
                    log.appendLine("$status\t${completed + 1}\t$family\t${scenario.seed}\t$length\t$started\t$ended\t$credit")
                    if (checked.isFailure) log.flush()
                    checked.getOrThrow()
                    completed++
                    active += credit
                    visited.add(family to length)
                    val now = uptime()
                    if (now - heartbeat >= 60_000) {
                        log.flush()
                        println("CLOUD_ATTACHMENT_AUDIT status=running active_ms=$active cases=$completed coverage=${visited.size}/${required.size}")
                        heartbeat = now
                    }
                }
            } finally {
                check(root.deleteRecursively()) { "Cannot clear disposable audit directory" }
            }
            log.appendLine("# completed utc=${Instant.now()} active_ms=$active cases=$completed coverage=${visited.size}/${required.size}")
            log.flush()
            println("CLOUD_ATTACHMENT_AUDIT status=completed active_ms=$active cases=$completed coverage=${visited.size}/${required.size}")
        }
    }

    private suspend fun prepare(scenario: Scenario, receiver: Device, sender: Device?): Fixture {
        val random = Random(scenario.seed)
        val note = NoteEntity(syncId = UUID(random.nextLong(), random.nextLong()).toString(),
            title = "Before transfer", content = "Synthetic fixture", createdAt = 1L,
            updatedAt = 50L, dirty = false)
        val id = UUID(random.nextLong(), random.nextLong()).toString()
        val old = ByteArray(scenario.length).also(random::nextBytes)
        val bytes = old.copyOf()
        val changed = random.nextInt(bytes.size)
        bytes[changed] = (bytes[changed].toInt() xor 0x55).toByte()
        val oldDigest = Hashing.sha256Hex(old)
        val unnamed = scenario.family == Family.LEGACY_HINT || scenario.family == Family.LEGACY_PLACEHOLDER
        val replacement = AttachmentDto(id, note.syncId, if (unnamed) "image/jpeg" else "application/pdf",
            bytes.size.toLong(), Hashing.sha256Hex(bytes), displayName = if (unnamed) null else "Файл №1.pdf")
        val remote = NoteDto(note.syncId, "Peer title", note.content, false, false, 1, 100, attachments = listOf(replacement))
        val prior = if (scenario.family == Family.LEGACY_PLACEHOLDER) {
            val slot = File(receiver.attachments, "await-$id-${replacement.sha256}")
            receiver.seed(note.copy(title = "Local newer title", updatedAt = 200, dirty = true), replacement, slot)
            slot
        } else {
            val local = File(receiver.attachments, id).apply { writeBytes(old) }
            val storedLength = if (scenario.family == Family.LEGACY_HINT) replacement.sizeBytes - 1 else replacement.sizeBytes
            receiver.seed(note, replacement, local, storedLength, expected = if (unnamed) null else oldDigest)
            local
        }
        if (sender != null) {
            val file = File(sender.attachments, id).apply { writeBytes(bytes) }
            sender.seed(note.copy(title = remote.title, updatedAt = remote.updatedAt, dirty = true), replacement, file)
        }
        return Fixture(note.syncId, oldDigest, prior, remote, bytes, random.nextInt(bytes.size - 1) + 1)
    }

    private suspend fun verify(family: Family, fixture: Fixture, receiver: Device, sender: Device?) {
        val remote = fixture.remote
        val meta = remote.attachments.single()
        val snapshot = ChangeSet(notes = listOf(remote))
        val legacyPlaceholder = family == Family.LEGACY_PLACEHOLDER
        assertNotEquals(fixture.oldDigest, meta.sha256)
        if (!legacyPlaceholder) {
            val offered = receiver.source.getChangesSince(Long.MIN_VALUE).notes.single().attachments.single()
            assertEquals(meta.sizeBytes, offered.sizeBytes)
            assertEquals(fixture.oldDigest, offered.sha256)
            assertEquals(meta.displayName, offered.displayName)
        }

        val first = receiver.source.applyChanges(snapshot)
        assertEquals(if (legacyPlaceholder) 0 else 1, first.appliedNotes)
        receiver.source.receiveAttachment(first.missingAttachments.single()).use { sink ->
            sink.output.write(fixture.bytes, 0, fixture.prefix)
        }
        if (legacyPlaceholder) assertFalse(fixture.prior.exists()) else assertEquals(fixture.oldDigest, digest(fixture.prior))
        val pending = requireNotNull(receiver.db.attachmentDao().getBySyncId(meta.syncId))
        assertEquals(fixture.prior.absolutePath, pending.filePath)
        assertEquals(if (legacyPlaceholder) null else meta.sha256, pending.expectedSyncSha256)
        assertStagingEmpty(receiver)

        if (family == Family.REOPEN_AND_EDIT || family.reconnect || legacyPlaceholder) receiver.reopen()
        assertEquals(pending, receiver.db.attachmentDao().getBySyncId(meta.syncId))
        if (family == Family.REOPEN_AND_EDIT || family.reconnect) {
            val note = requireNotNull(receiver.db.noteDao().getBySyncId(fixture.noteSyncId))
            receiver.db.noteDao().update(note.copy(title = "Local newer title", updatedAt = 200, dirty = true))
        }
        val beforeRecovery = requireNotNull(receiver.db.noteDao().getBySyncId(fixture.noteSyncId))
        assertFalse(receiver.source.hasAttachmentBytes(meta.syncId))
        assertNull(receiver.source.readAttachmentBytes(meta.syncId))
        receiver.source.openAttachment(meta.syncId).use { assertNull(it) }
        assertTrue(receiver.source.getChangesSince(Long.MIN_VALUE).notes.isEmpty())
        receiver.source.visitChangesSince(Long.MIN_VALUE) { assertTrue(it.notes.isEmpty()) }

        val earlier = remote.copy(attachments = listOf(meta.copy(sha256 = fixture.oldDigest)))
        assertTrue(receiver.source.applyChanges(ChangeSet(notes = listOf(earlier))).missingAttachments.isEmpty())
        if (sender == null) {
            val retry = receiver.source.applyChanges(snapshot)
            assertEquals(0, retry.appliedNotes)
            assertEquals(listOf(meta), retry.missingAttachments)
            receiver.source.receiveAttachment(retry.missingAttachments.single()).use { sink ->
                sink.output.write(fixture.bytes)
                sink.commit()
            }
        } else {
            val receiverIsServer = family == Family.RECONNECT_RECEIVER_SERVER
            val (server, client) = if (receiverIsServer) exchange(receiver, sender) else exchange(sender, receiver)
            assertEquals(1, if (receiverIsServer) server.receivedAttachments else client.receivedAttachments)
            assertEquals(1, if (receiverIsServer) client.sentAttachments else server.sentAttachments)
            assertFalse(requireNotNull(sender.db.noteDao().getBySyncId(fixture.noteSyncId)).dirty)
        }

        val stored = requireNotNull(receiver.db.attachmentDao().getBySyncId(meta.syncId))
        assertEquals(pending.id, stored.id)
        assertEquals(beforeRecovery.id, stored.noteId)
        assertEquals(meta.sha256, stored.expectedSyncSha256)
        assertEquals(meta.displayName, stored.displayName)
        assertEquals(meta.sizeBytes, stored.sizeBytes)
        assertEquals(meta.sha256, digest(File(stored.filePath)))
        assertNotEquals(fixture.prior.absolutePath, stored.filePath)
        assertFalse(fixture.prior.exists())
        val after = requireNotNull(receiver.db.noteDao().getBySyncId(fixture.noteSyncId))
        assertEquals(beforeRecovery, after)
        assertTrue(receiver.source.hasAttachmentBytes(meta.syncId))
        assertEquals(meta.sha256, Hashing.sha256Hex(requireNotNull(receiver.source.readAttachmentBytes(meta.syncId))))
        requireNotNull(receiver.source.openAttachment(meta.syncId)).use {
            assertEquals(meta.sizeBytes, it.sizeBytes)
            assertEquals(meta.sha256, Hashing.sha256Hex(it.input, meta.sizeBytes))
        }
        val exported = receiver.source.getChangesSince(Long.MIN_VALUE).notes.single()
        assertEquals(after.title, exported.title)
        assertEquals(meta.sha256, exported.attachments.single().sha256)
        assertTrue(receiver.source.applyChanges(snapshot).missingAttachments.isEmpty())
        assertStagingEmpty(receiver)
    }

    private fun digest(file: File) = file.inputStream().use { Hashing.sha256Hex(it, FrameTransport.CHUNK_BYTES * 3L) }

    private fun assertStagingEmpty(device: Device) =
        assertTrue(File(device.attachments, ".sync-incoming").listFiles().orEmpty().isEmpty())

    private suspend fun exchange(server: Device, client: Device): Pair<SyncResult, SyncResult> = coroutineScope {
        val loopback = InetAddress.getLoopbackAddress()
        ServerSocket().use { listener ->
            listener.bind(InetSocketAddress(loopback, 0))
            listener.soTimeout = SOCKET_TIMEOUT_MS
            val serving = async(Dispatchers.IO) {
                listener.accept().use { socket -> session(socket, server, false).runAsServer() }
            }
            val received = withContext(Dispatchers.IO) {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(loopback, listener.localPort), SOCKET_TIMEOUT_MS)
                    session(socket, client, true).runAsClient()
                }
            }
            serving.await() to received
        }
    }

    private fun session(socket: Socket, device: Device, client: Boolean): SyncSession {
        socket.soTimeout = SOCKET_TIMEOUT_MS
        val input = socket.getInputStream()
        val output = socket.getOutputStream()
        val crypto = PairingHandshake.establish(input, output, "ce".repeat(32), client)
        return SyncSession(FrameTransport(input, output, crypto), device.source,
            if (client) "fixture-client" else "fixture-server", "Disposable fixture", { Long.MIN_VALUE })
    }

    private companion object {
        const val SOCKET_TIMEOUT_MS = 5_000
        const val MAX_WINDOW_MS = 3_000L
        const val MAX_SCENARIOS = 250_000
    }
}
