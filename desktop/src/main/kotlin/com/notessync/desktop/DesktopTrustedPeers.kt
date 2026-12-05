package com.notessync.desktop

import com.notessync.app.data.json.JsonDepth
import com.notessync.app.sync.qr.SyncQr
import com.notessync.app.sync.trust.TrustState
import com.notessync.app.sync.trust.TrustedPeer
import com.notessync.app.sync.trust.TrustedPeers
import com.sun.jna.Platform
import com.sun.jna.platform.win32.Crypt32
import com.sun.jna.platform.win32.Crypt32Util
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE

internal interface PeerCipher {
    val available: Boolean
    fun encrypt(bytes: ByteArray): ByteArray
    fun decrypt(bytes: ByteArray): ByteArray
}

internal object WindowsDataProtection : PeerCipher {
    override val available get() = Platform.isWindows() && runCatching { Crypt32.INSTANCE }.isSuccess
    override fun encrypt(bytes: ByteArray): ByteArray = Crypt32Util.cryptProtectData(bytes)
    override fun decrypt(bytes: ByteArray): ByteArray = Crypt32Util.cryptUnprotectData(bytes)
}

internal class DesktopTrustedPeers(directory: Path,
    private val cipher: PeerCipher = desktopSecretCipher(directory, "trusted-peers")) : TrustedPeers {
    private val file = desktopSecretFile(directory, "trusted-peers")
    private val serializer = ListSerializer(TrustedPeer.serializer())
    private val mutex = Mutex()
    private val mutable = MutableStateFlow(TrustState())
    override val state = mutable.asStateFlow()
    private var current = emptyList<TrustedPeer>()

    override suspend fun load(): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                check(cipher.available)
                publish(read())
            } catch (_: Exception) {
                current = emptyList()
                mutable.value = TrustState(ready = true, available = false)
            } catch (_: LinkageError) {
                current = emptyList()
                mutable.value = TrustState(ready = true, available = false)
            }
        }
    }

    override suspend fun get(id: String): TrustedPeer? = mutex.withLock {
        check(mutable.value.available)
        current.firstOrNull { it.id == id }
    }

    override suspend fun pair(id: String, name: String, secret: String, host: String, watermark: Long) = edit { peers ->
        val peer = TrustedPeer(id, name.take(128), secret, watermark,
            host.takeIf(SyncQr::localAddress).orEmpty(), uuid())
        peers.filterNot { it.id == id } + peer
    }

    override suspend fun synced(id: String, revision: String, watermark: Long, host: String) = edit { peers ->
        peers.map { peer ->
            if (peer.id == id && peer.revision == revision) peer.copy(lastSyncAt = maxOf(peer.lastSyncAt, watermark),
                host = host.takeIf(SyncQr::localAddress) ?: peer.host) else peer
        }
    }

    override suspend fun forget(id: String) = edit { peers -> peers.filterNot { it.id == id } }

    override suspend fun reset(): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(cipher.available)
            Files.deleteIfExists(file)
            publish(emptyList())
        }
    }

    private suspend fun edit(change: (List<TrustedPeer>) -> List<TrustedPeer>): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(mutable.value.ready && mutable.value.available)
            val after = change(current)
            if (after != current) {
                validate(after)
                if (after.isEmpty()) Files.deleteIfExists(file) else write(after)
                publish(after)
            }
        }
    }

    private fun read(): List<TrustedPeer> {
        if (!Files.exists(file, NOFOLLOW_LINKS)) return emptyList()
        val packed = Files.newInputStream(file, NOFOLLOW_LINKS).use { it.readNBytes(MAX_CIPHER_BYTES + 1) }
        require(packed.size in 1..MAX_CIPHER_BYTES)
        val plain = cipher.decrypt(packed)
        try {
            require(plain.size in 1..MAX_PLAIN_BYTES)
            return Json.decodeFromString(serializer, JsonDepth.bounded(plain.toString(Charsets.UTF_8))).also(::validate)
        } finally {
            plain.fill(0)
        }
    }

    private fun write(peers: List<TrustedPeer>) {
        val plain = Json.encodeToString(serializer, peers).toByteArray(Charsets.UTF_8)
        val packed = try {
            require(plain.size in 1..MAX_PLAIN_BYTES)
            cipher.encrypt(plain)
        } finally {
            plain.fill(0)
        }
        require(packed.size in 1..MAX_CIPHER_BYTES)
        val temp = Files.createTempFile(file.parent, ".peers-", ".tmp")
        try {
            Files.write(temp, packed)
            FileChannel.open(temp, WRITE).use { it.force(true) }
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    private fun validate(peers: List<TrustedPeer>) {
        require(peers.size <= 32 && peers.all(TrustedPeer::valid) && peers.distinctBy { it.id }.size == peers.size)
    }

    private fun publish(peers: List<TrustedPeer>) {
        current = peers
        mutable.value = TrustState(true, true, peers.map { it.summary() }.sortedBy { it.name })
    }

    companion object {
        private const val MAX_PLAIN_BYTES = 64 * 1024
        private const val MAX_CIPHER_BYTES = MAX_PLAIN_BYTES + 16 * 1024
    }
}
