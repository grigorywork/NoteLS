package com.notessync.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.notessync.app.sync.auto.AutoPhase
import com.notessync.app.sync.core.LegacyAttachmentPeerException
import com.notessync.app.sync.core.SyncResources
import com.notessync.app.sync.core.SyncResult
import com.notessync.app.sync.core.fileAttachmentUpdateMessage
import com.notessync.app.sync.crypto.PairingSecret
import com.notessync.app.sync.qr.SyncQr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class Invitation(val ip: String, val secret: String) {
    val qr = SyncQr.encode(ip, SyncQr.PORT, secret)
}

@Composable
internal fun SyncDialog(store: DesktopStore, automatic: DesktopAutomaticSync?, autoEnabled: Boolean,
    setAutoEnabled: (Boolean) -> Unit, dismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var ip by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var addresses by remember { mutableStateOf(emptyList<String>()) }
    var invitation by remember { mutableStateOf<Invitation?>(null) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<SyncResult?>(null) }
    var message by remember { mutableStateOf("") }
    var worker by remember { mutableStateOf<Job?>(null) }
    var current by remember { mutableStateOf<SyncResources?>(null) }

    LaunchedEffect(Unit) {
        try {
            addresses = withContext(Dispatchers.IO) { lanAddresses() }
            address = addresses.firstOrNull().orEmpty()
        } catch (_: java.net.SocketException) {
            message = t("Не удалось получить адреса локальной сети.", "Local network addresses could not be read.")
        }
    }

    fun cancel() {
        val old = current
        current = null
        worker?.cancel()
        old?.close()
        worker = null
        invitation = null
        busy = false
    }
    DisposableEffect(Unit) { onDispose { cancel() } }

    fun start(local: Invitation? = null, block: suspend (SyncResources) -> SyncResult) {
        if (busy) return
        val owned = SyncResources()
        val pause = store.syncGate.pauseAutomatic()
        current = owned
        invitation = local
        busy = true
        result = null
        message = ""
        val deadline = scope.launch {
            delay(10 * 60 * 1000L)
            if (current === owned) {
                cancel()
                message = t("Время обмена истекло.", "Sync timed out.")
            }
        }
        worker = scope.launch {
            try {
                val done = block(owned)
                if (current === owned) result = done
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: LegacyAttachmentPeerException) {
                if (current === owned) message = fileAttachmentUpdateMessage()
            } catch (_: Exception) {
                if (current === owned) message = t("Обмен не завершился. Проверьте сеть, ключ и объём записей.",
                    "Sync did not finish. Check the network, pairing key and library size.")
            } finally {
                owned.close()
                pause.close()
                deadline.cancel()
                if (current === owned) {
                    busy = false
                    invitation = null
                    current = null
                }
            }
        }
        worker?.invokeOnCompletion { pause.close() }
    }

    val manual = SyncQr.localAddress(ip.trim()) && PairingSecret.valid(key.trim())
    Form(t("Обмен с телефоном", "Sync with phone"), {
        cancel()
        dismiss()
    }) {
        Text(t("Подключите телефон и компьютер к одной локальной сети.",
            "Connect your phone and computer to the same local network."))
        Text(t("Код даёт выбранному устройству доступ к обмену всеми записями, включая защищённые.",
            "The pairing key lets the selected device sync all items, including protected ones."),
            style = MaterialTheme.typography.bodySmall)
        if (automatic != null) AutoSyncPanel(automatic, autoEnabled, busy, setAutoEnabled)
        val shown = invitation
        if (shown != null) {
            Text(t("Отсканируйте QR-код в NoteLS на телефоне. Ключ действует пять минут.",
                "Scan the QR code in NoteLS on your phone. The key is valid for five minutes."))
            InviteCode(shown.qr)
            SelectionContainer { Text(shown.ip + " · " + shown.secret) }
        } else if (!busy) {
            if (addresses.isNotEmpty()) {
                if (addresses.size > 1) Choice(address, addresses.map { it to it }) { address = it }
                Button(onClick = {
                    val local = Invitation(address, PairingSecret.generate())
                    start(local) { owner ->
                        waitForPhone(store, local.ip, local.secret, owner, automatic?.peers) {
                            withContext(Dispatchers.Main) { if (current === owner) invitation = null }
                        }
                    }
                }) { Text(t("Показать QR-код для телефона", "Show QR for phone")) }
            }
            Text(t("Можно также ввести адрес и ключ, показанные на телефоне.", "You can also enter the address and key shown on your phone."))
            OutlinedTextField(ip, { if (it.length <= 15) ip = it }, Modifier.fillMaxWidth(),
                label = { Text(t("IPv4 телефона", "Phone IPv4")) }, singleLine = true)
            OutlinedTextField(key, { if (it.length <= 64) key = it }, Modifier.fillMaxWidth(),
                label = { Text(t("Ключ с телефона", "Phone key")) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation())
            Button(onClick = {
                val payload = SyncQr.Payload(ip.trim(), SyncQr.PORT, key.trim())
                key = ""
                start { connectToPhone(store, payload, it, automatic?.peers) }
            }, enabled = manual) { Text(t("Подключиться", "Connect")) }
        } else Text(t("Идёт защищённый обмен…", "Secure sync in progress…"))
        if (busy) TextButton(onClick = ::cancel) { Text(t("Прервать обмен", "Cancel sync")) }
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
        result?.let { done ->
            Text(t("Обмен завершён. Отправлено записей — ${done.sentNotes}, принято — ${done.receivedNotes}, конфликтных копий — ${done.conflicts}.",
                "Sync complete. Sent ${done.sentNotes}, received ${done.receivedNotes}, conflict copies ${done.conflicts}."))
        }
    }
}

@Composable
private fun AutoSyncPanel(automatic: DesktopAutomaticSync, enabled: Boolean, busy: Boolean, update: (Boolean) -> Unit) {
    val trust by automatic.peers.state.collectAsState()
    val status by automatic.state.collectAsState()
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(t("Автосинхронизация", "Automatic sync"), Modifier.weight(1f))
        Switch(enabled, update, enabled = !busy)
    }
    val label = when (status.phase) {
        AutoPhase.LOADING -> t("Загрузка устройств", "Loading devices")
        AutoPhase.PAUSED -> t("Автообмен приостановлен", "Automatic sync paused")
        AutoPhase.DISABLED -> t("Автообмен выключен", "Automatic sync is off")
        AutoPhase.PAIR_FIRST -> t("Сначала свяжите устройства вручную", "Pair the devices first")
        AutoPhase.NO_WIFI -> t("Нет подключения к локальной сети", "No local network connection")
        AutoPhase.WAITING -> t("Ожидание доверенных устройств", "Waiting for trusted devices")
        AutoPhase.SYNCING -> t("Идёт обмен", "Sync in progress")
        AutoPhase.SUCCESS -> t("Обмен завершён", "Sync complete")
        AutoPhase.FILES_REQUIRE_UPDATE -> fileAttachmentUpdateMessage()
        AutoPhase.ERROR -> t("Автообмен не завершился", "Automatic sync did not finish")
        AutoPhase.UNAVAILABLE -> t("Хранилище доверенных устройств недоступно", "Trusted device storage is unavailable")
    }
    Text(if (status.peer.isBlank()) label else "$label · ${status.peer}",
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    if (trust.peers.isNotEmpty()) {
        Text(t("Доверенные устройства", "Trusted devices"), style = MaterialTheme.typography.titleSmall)
        for (peer in trust.peers) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(peer.name.ifBlank { t("Устройство NoteLS", "NoteLS device") }, Modifier.weight(1f))
                TextButton(onClick = { pending = peer.id }, enabled = !busy) {
                    Text(t("Забыть", "Forget"))
                }
            }
        }
        TextButton(onClick = automatic::syncNow, enabled = enabled && !busy) { Text(t("Обменяться сейчас", "Sync now")) }
    }
    if (failure) Text(t("Не удалось удалить доверенное устройство.", "The trusted device could not be removed."),
        color = MaterialTheme.colorScheme.error)
    val target = trust.peers.firstOrNull { it.id == pending }
    if (target != null) {
        Form(t("Забыть устройство?", "Forget device?"), { pending = null }, confirm = {
            pending = null
            scope.launch {
                try {
                    automatic.forget(target.id)
                    failure = false
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    failure = true
                }
            }
        }, confirmLabel = t("Забыть", "Forget")) { Text(target.name) }
    }
}

@Composable
private fun InviteCode(raw: String) {
    val matrix = remember(raw) { QRCodeWriter().encode(raw, BarcodeFormat.QR_CODE, 0, 0) }
    Canvas(Modifier.size(200.dp).menuDescription(t("Код сопряжения NoteLS", "NoteLS pairing code"))) {
        drawRect(Color.White)
        val cells = matrix.width
        val unit = (size.width.toInt() / cells).coerceAtLeast(1).toFloat()
        val margin = (size.width - unit * cells) / 2f
        for (y in 0 until cells) for (x in 0 until cells) if (matrix[x, y]) {
            drawRect(Color.Black, Offset(margin + x * unit, margin + y * unit), Size(unit, unit))
        }
    }
}
