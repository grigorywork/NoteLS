package com.notessync.desktop

import com.notessync.app.sync.auto.AutoPhase
import com.notessync.app.sync.auto.AutoStatus
import com.notessync.app.sync.auto.AutomaticEngine
import com.sun.jna.Platform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.Closeable
import java.util.concurrent.atomic.AtomicReference

internal class DesktopAutomaticSync(private val store: DesktopStore, parent: CoroutineScope) : Closeable {
    val peers = DesktopTrustedPeers(store.directory)
    private val job = SupervisorJob(parent.coroutineContext[kotlinx.coroutines.Job])
    private val scope = CoroutineScope(parent.coroutineContext + job + Dispatchers.IO)
    private val visible = MutableStateFlow(false)
    private val retry = MutableStateFlow(0)
    private val running = AtomicReference<AutomaticEngine?>()
    private val status = MutableStateFlow(AutoStatus(AutoPhase.LOADING))
    val state = status.asStateFlow()

    private data class Eligibility(val open: Boolean, val enabled: Boolean, val ready: Boolean, val available: Boolean,
        val trusted: List<Pair<String, String>>, val paused: Boolean, val retry: Int)

    init {
        scope.launch { peers.load() }
        scope.launch {
            combine(visible, store.library.map { it.settings.autoSync }.distinctUntilChanged(), peers.state,
                store.syncGate.pauses, retry) { open, enabled, trust, paused, step ->
                Eligibility(open, enabled, trust.ready, trust.available, trust.peers.map { it.id to it.revision }.sortedBy { it.first },
                    paused > 0, step)
            }.distinctUntilChanged().collectLatest { eligibility ->
                when {
                    !eligibility.enabled -> status.value = AutoStatus(AutoPhase.DISABLED)
                    !eligibility.open || eligibility.paused -> status.value = AutoStatus(AutoPhase.PAUSED)
                    !eligibility.ready -> status.value = AutoStatus(AutoPhase.LOADING)
                    !eligibility.available -> status.value = AutoStatus(AutoPhase.UNAVAILABLE)
                    eligibility.trusted.isEmpty() -> status.value = AutoStatus(AutoPhase.PAIR_FIRST)
                    else -> flow {
                        while (isActive) {
                            val hosts = eligibility.trusted.mapNotNull { peers.get(it.first)?.host }
                            emit(runCatching { automaticAddress(hosts) }.getOrNull())
                            delay(15_000)
                        }
                    }.distinctUntilChanged().collectLatest { address ->
                        if (address == null) {
                            status.value = AutoStatus(AutoPhase.NO_WIFI)
                            return@collectLatest
                        }
                        lateinit var engine: AutomaticEngine
                        val changes = store.library.map { Triple(it.notebooks, it.notes, it.workspace) }
                            .distinctUntilChanged().map { Unit }
                        engine = AutomaticEngine(scope, DesktopAutoNetwork(address), peers, DesktopSyncSource(store),
                            store.current.deviceId, desktopDeviceName(), changes,
                            report = { if (running.get() === engine) status.value = it }, workGate = store.syncGate)
                        running.set(engine)
                        try {
                            engine.start()
                            awaitCancellation()
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            status.value = AutoStatus(AutoPhase.ERROR)
                        } finally {
                            running.compareAndSet(engine, null)
                            engine.close()
                        }
                    }
                }
            }
        }
    }

    fun open(value: Boolean) { visible.value = value }

    fun syncNow() {
        val engine = running.get()
        if (engine != null) engine.requestAll() else scope.launch {
            peers.load()
            retry.value++
        }
    }

    suspend fun forget(id: String) {
        store.syncGate.pauseAutomatic().use { peers.forget(id) }
    }

    override fun close() { scope.cancel() }
}

internal fun desktopDeviceName(): String {
    val linux = Platform.isLinux()
    val platform = if (linux) "NoteLS Linux" else "NoteLS Windows"
    val name = System.getenv(if (linux) "HOSTNAME" else "COMPUTERNAME")
        ?.filterNot(Char::isISOControl)?.trim().orEmpty()
    return if (name.isBlank()) platform else "$platform · ${name.take(90)}"
}
