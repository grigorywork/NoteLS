package com.notessync.desktop

import com.notessync.app.sync.auto.AUTO_PORT
import com.notessync.app.sync.auto.AutoNetwork
import com.notessync.app.sync.auto.PeerEndpoint
import com.notessync.app.sync.qr.SyncQr
import java.io.Closeable
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceInfo
import javax.jmdns.ServiceListener

internal class DesktopAutoNetwork(private val local: Inet4Address) : AutoNetwork {
    override val address: String = local.hostAddress

    override fun listen(): ServerSocket {
        val server = ServerSocket()
        try {
            server.bind(InetSocketAddress(local, AUTO_PORT))
            return server
        } catch (failure: Exception) {
            server.close()
            throw failure
        }
    }

    override fun socket(): Socket {
        val socket = Socket()
        try {
            socket.bind(InetSocketAddress(local, 0))
            return socket
        } catch (failure: Exception) {
            socket.close()
            throw failure
        }
    }

    override fun discover(ownId: String, allowed: Set<String>, found: (PeerEndpoint) -> Unit, lost: (String) -> Unit): Closeable {
        val publisher = JmDNS.create(local, "NoteLS-$ownId")
        val registered = ServiceInfo.create(TYPE, "NoteLS-$ownId", AUTO_PORT, 0, 0, mapOf("id" to ownId, "v" to "1"))
        val alive = AtomicBoolean(true)
        val endpoints = ConcurrentHashMap<String, PeerEndpoint>()
        fun allowedName(name: String) = name.length <= 63 &&
            allowed.any { id -> name == "NoteLS-$id" || name.startsWith("NoteLS-$id (") }
        val listener = object : ServiceListener {
            override fun serviceAdded(event: ServiceEvent) {
                if (alive.get() && allowedName(event.name)) publisher.requestServiceInfo(TYPE, event.name, true, 3_000)
            }

            override fun serviceResolved(event: ServiceEvent) {
                val info = event.info
                val id = info.getPropertyString("id") ?: return
                if (!alive.get() || !allowedName(event.name) || id !in allowed ||
                    info.getPropertyString("v") != "1" || info.port != AUTO_PORT) return
                if (event.name != "NoteLS-$id" && !event.name.startsWith("NoteLS-$id (")) return
                val host = info.inet4Addresses.firstOrNull { it != local && SyncQr.localAddress(it.hostAddress) }
                    ?.hostAddress ?: return
                val endpoint = PeerEndpoint(id, host)
                if (endpoints.size < 64 || event.name in endpoints.keys) {
                    if (endpoints.put(event.name, endpoint) != endpoint) found(endpoint)
                }
            }

            override fun serviceRemoved(event: ServiceEvent) {
                val old = endpoints.remove(event.name) ?: return
                if (!alive.get()) return
                val replacement = endpoints.values.firstOrNull { it.id == old.id }
                if (replacement == null) lost(old.id) else found(replacement)
            }
        }
        val close = Closeable {
            if (alive.compareAndSet(true, false)) {
                runCatching { publisher.removeServiceListener(TYPE, listener) }
                runCatching { publisher.unregisterService(registered) }
                publisher.close()
                endpoints.clear()
            }
        }
        try {
            publisher.registerService(registered)
            publisher.addServiceListener(TYPE, listener)
        } catch (failure: Exception) {
            runCatching { close.close() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
        return close
    }

    companion object {
        private const val TYPE = "_notels._tcp.local."
    }
}

internal fun automaticAddress(recentHosts: List<String>): Inet4Address? {
    val peers = recentHosts.filter(SyncQr::localAddress).map { InetAddress.getByName(it) }
    val addresses = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().filter {
        it.isUp && !it.isLoopback
    }.flatMap { it.interfaceAddresses }.mapNotNull { entry ->
        val address = entry.address as? Inet4Address ?: return@mapNotNull null
        if (!SyncQr.localAddress(address.hostAddress)) return@mapNotNull null
        val prefix = entry.networkPrefixLength.toInt()
        val compatible = prefix in 1..32 && peers.any { other ->
            val matched = address.address.zip(other.address).foldIndexed(true) { index, match, (a, b) ->
                val bits = (prefix - index * 8).coerceIn(0, 8)
                match && ((a.toInt() xor b.toInt()) and (0xff shl (8 - bits)) and 0xff) == 0
            }
            matched && other != address
        }
        address to compatible
    }
    return addresses.firstOrNull { it.second }?.first ?: addresses.firstOrNull()?.first
}
