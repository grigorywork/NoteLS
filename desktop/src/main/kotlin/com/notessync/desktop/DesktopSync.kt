package com.notessync.desktop

import com.notessync.app.sync.core.ApplyStats
import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.core.StreamedChangesDataSource
import com.notessync.app.sync.core.StreamingSyncDataSource
import com.notessync.app.sync.core.SyncAcknowledgements
import com.notessync.app.sync.core.SyncAttachmentSink
import com.notessync.app.sync.core.SyncAttachmentSource
import com.notessync.app.sync.core.SyncLimits
import com.notessync.app.sync.core.SyncResources
import com.notessync.app.sync.core.SyncResult
import com.notessync.app.sync.core.SyncSession
import com.notessync.app.sync.core.SyncVersion
import com.notessync.app.sync.core.VerifiedAttachmentSink
import com.notessync.app.sync.crypto.PairingHandshake
import com.notessync.app.sync.crypto.PairingSecret
import com.notessync.app.sync.protocol.AttachmentDto
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.FrameTransport
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.qr.SyncQr
import com.notessync.app.sync.trust.TrustedPeers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.concurrent.TimeUnit

internal class DesktopSyncSource(private val store: DesktopStore) : StreamingSyncDataSource, StreamedChangesDataSource {
    private var offered: Map<String, AttachmentDto>? = null
    override val changeStagingDirectory = store.directory.resolve(".sync-changes").toFile()

    override suspend fun ensureSyncIds() = Unit

    override suspend fun requiresFileAttachmentSupport(): Boolean = store.current.notes.values.any { note ->
        note.purged != true && note.attachments.any(SyncLimits::requiresFileAttachmentSupport)
    }

    override suspend fun getChangesSince(since: Long): ChangeSet {
        val state = store.current
        val validated = mutableMapOf<Pair<String, Long>, Boolean>()
        val complete = state.notes.values.filter { note ->
            note.attachments.all { meta -> validated.getOrPut(meta.sha256 to meta.sizeBytes) { fileAvailable(meta) } }
        }
        offered = complete.flatMap { it.attachments }.associateBy { it.syncId }
        return ChangeSet(state.notebooks.values.toList(), complete, state.workspace)
    }

    override suspend fun visitChangesSince(since: Long, emit: suspend (ChangeSet) -> Unit) {
        val snapshot = getChangesSince(since)
        emit(snapshot.copy(notes = emptyList()))
        snapshot.notes.asSequence().chunked(32).forEach { emit(ChangeSet(notes = it)) }
    }

    override suspend fun applyChanges(changes: ChangeSet): ApplyStats = applyChangePage(changes, emptySet())

    override suspend fun applyChangePage(changes: ChangeSet, snapshotPurges: Set<String>): ApplyStats {
        currentCoroutineContext().ensureActive()
        var stats = ApplyStats()
        val state = store.edit {
            val result = mergeChanges(it, changes, snapshotPurges)
            stats = result.second
            result.first
        }
        val missing = changes.notes.flatMap { peer ->
            val sent = peer.attachments.associateBy { it.syncId }
            state.notes[peer.syncId]?.attachments.orEmpty().filter { current ->
                sent[current.syncId]?.let(current::sameFileAs) == true && !fileAvailable(current)
            }
        }
        return stats.copy(missingAttachments = missing)
    }

    override suspend fun markSynced(changeSet: ChangeSet) = markAcknowledged(SyncAcknowledgements(
        notes = changeSet.notes.map { SyncVersion(it.syncId, it.updatedAt) }
    ))

    override suspend fun markAcknowledged(versions: SyncAcknowledgements) {
        store.edit { state ->
            val acknowledged = versions.notes.filter { state.notes[it.syncId]?.updatedAt == it.updatedAt }
                .mapTo(hashSetOf()) { it.syncId }
            state.copy(dirtyNotes = state.dirtyNotes - acknowledged)
        }
    }

    override suspend fun hasAttachmentBytes(attachmentSyncId: String): Boolean =
        attachment(attachmentSyncId)?.let(::fileAvailable) == true

    override suspend fun readAttachmentBytes(attachmentSyncId: String): ByteArray? =
        openAttachment(attachmentSyncId)?.use { source ->
            require(source.sizeBytes <= SyncLimits.LEGACY_ATTACHMENT_BYTES) { "Legacy attachment is too large" }
            val data = source.input.readNBytes(source.sizeBytes.toInt())
            require(data.size.toLong() == source.sizeBytes && source.input.read() == -1) { "Attachment size changed" }
            data
        }

    override suspend fun openAttachment(attachmentSyncId: String): SyncAttachmentSource? {
        val sent = offered
        val meta = (if (sent == null) attachment(attachmentSyncId) else sent[attachmentSyncId]) ?: return null
        if (store.current.notes[meta.noteSyncId]?.attachments?.contains(meta) != true) return null
        val path = attachmentPath(meta)
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS) || Files.size(path) != meta.sizeBytes) return null
        if (sent == null && !fileAvailable(meta)) return null
        return SyncAttachmentSource(meta.sizeBytes, Files.newInputStream(path))
    }

    override suspend fun writeAttachmentBytes(meta: AttachmentDto, data: ByteArray) {
        require(meta.sizeBytes <= SyncLimits.LEGACY_ATTACHMENT_BYTES && data.size.toLong() <= SyncLimits.LEGACY_ATTACHMENT_BYTES) {
            "Legacy attachment is too large"
        }
        receiveAttachment(meta).use { it.output.write(data); it.commit() }
    }

    override suspend fun receiveAttachment(meta: AttachmentDto): SyncAttachmentSink {
        val destination = attachmentPath(meta)
        val temp = Files.createTempFile(store.files, "incoming-", ".tmp")
        val output = try { Files.newOutputStream(temp) } catch (failure: Throwable) {
            Files.deleteIfExists(temp)
            throw failure
        }
        try {
            return VerifiedAttachmentSink(meta, output, publish = {
                output.close()
                store.publishAttachment(meta, temp, destination)
            }, cleanup = { Files.deleteIfExists(temp) })
        } catch (failure: Throwable) {
            output.close()
            Files.deleteIfExists(temp)
            throw failure
        }
    }

    fun exportAttachment(note: NoteDto, meta: AttachmentDto, destination: Path) {
        val source = verifiedAttachment(note, meta)
        val dir = requireNotNull(destination.toAbsolutePath().parent)
        val temp = Files.createTempFile(dir, ".notels-export-", ".tmp")
        try {
            Files.copy(source, temp, REPLACE_EXISTING)
            require(Files.newInputStream(temp).use { Hashing.sha256Hex(it, meta.sizeBytes) } == meta.sha256)
            Files.move(temp, destination, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    fun verifiedAttachment(note: NoteDto, meta: AttachmentDto): Path {
        check(store.current.notes[note.syncId] == note && meta in note.attachments && fileAvailable(meta))
        return attachmentPath(meta)
    }

    private fun attachment(id: String) = store.current.notes.values.asSequence()
        .filter { it.purged != true }.flatMap { it.attachments.asSequence() }.firstOrNull { it.syncId == id }

    private fun fileAvailable(meta: AttachmentDto): Boolean = attachmentPath(meta).let { path ->
        Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.size(path) == meta.sizeBytes &&
            Files.newInputStream(path).use { Hashing.sha256Hex(it, meta.sizeBytes) } == meta.sha256
    }

    private fun attachmentPath(meta: AttachmentDto): Path {
        SyncLimits.attachment(meta)
        return store.files.resolve(meta.sha256)
    }
}

internal fun lanAddresses() = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
    .filter { it.isUp && !it.isLoopback }
    .flatMap { it.inetAddresses.toList() }
    .map { it.hostAddress }
    .filter(SyncQr::localAddress).distinct().sorted()

internal suspend fun connectToPhone(store: DesktopStore, payload: SyncQr.Payload, owned: SyncResources,
    known: TrustedPeers? = null): SyncResult =
    withContext(Dispatchers.IO) {
        require(SyncQr.localAddress(payload.ip) && PairingSecret.valid(payload.code) && payload.port == SyncQr.PORT)
        val socket = owned.own(Socket())
        socket.connect(InetSocketAddress(payload.ip, payload.port), 10_000)
        try {
            exchange(store, socket, payload.code, true, known = known)
        } finally {
            owned.release(socket)
        }
    }

internal suspend fun waitForPhone(store: DesktopStore, ip: String, code: String, owned: SyncResources,
    known: TrustedPeers? = null, connected: suspend () -> Unit = {}): SyncResult =
    withContext(Dispatchers.IO) {
        require(SyncQr.localAddress(ip) && PairingSecret.valid(code))
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(SyncQr.TTL_MS)
        val server = owned.own(ServerSocket())
        server.bind(InetSocketAddress(ip, SyncQr.PORT))
        try {
            repeat(16) {
                val remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
                check(remaining > 0)
                server.soTimeout = remaining.toInt()
                val socket = owned.own(server.accept())
                try {
                    socket.soTimeout = minOf(remaining, 5_000).toInt()
                    val crypto = try {
                        PairingHandshake.establish(socket.getInputStream(), socket.getOutputStream(), code, false)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        return@repeat
                    }
                    check(System.nanoTime() < deadline)
                    owned.release(server)
                    connected()
                    return@withContext exchange(store, socket, code, false, crypto, known)
                } finally {
                    owned.release(socket)
                }
            }
            error("Too many invalid connections")
        } finally {
            owned.release(server)
        }
    }

internal suspend fun exchange(
    store: DesktopStore,
    socket: Socket,
    secret: String,
    client: Boolean,
    established: com.notessync.app.sync.crypto.SessionCrypto? = null,
    known: TrustedPeers? = null
): SyncResult = store.syncGate.transfer(automatic = false) {
    val started = System.currentTimeMillis()
    socket.tcpNoDelay = true
    socket.soTimeout = 5_000
    val input = socket.getInputStream()
    val output = socket.getOutputStream()
    val crypto = established ?: PairingHandshake.establish(input, output, secret, client)
    socket.soTimeout = 120_000
    socket.tcpNoDelay = true
    val trusted = known?.takeIf { it.state.value.let { state -> state.ready && state.available } }
    val context = currentCoroutineContext()
    val session = SyncSession(FrameTransport(input, output, crypto), DesktopSyncSource(store),
        store.current.deviceId, desktopDeviceName(), { Long.MIN_VALUE },
        onProgress = { context.ensureActive() }, trustedPairing = trusted != null)
    val result = if (client) session.runAsClient() else session.runAsServer()
    if (trusted != null && session.peerSupportsTrust) {
        context.ensureActive()
        try {
            trusted.pair(session.peerId, session.peerName, crypto.resumptionSecret(),
                socket.inetAddress.hostAddress.orEmpty(), started)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // A completed data exchange is still usable if the platform credential store failed.
        }
    }
    result
}
