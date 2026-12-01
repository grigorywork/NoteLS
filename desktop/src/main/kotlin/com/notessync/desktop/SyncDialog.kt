package com.notessync.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.notessync.app.sync.core.SyncResources
import com.notessync.app.sync.core.SyncResult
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
internal fun SyncDialog(store: DesktopStore, dismiss: () -> Unit) {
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
            } catch (_: Exception) {
                if (current === owned) message = t("Обмен не завершился. Проверьте сеть, ключ и объём записей.",
                    "Sync did not finish. Check the network, pairing key and library size.")
            } finally {
                owned.close()
                deadline.cancel()
                if (current === owned) {
                    busy = false
                    invitation = null
                    current = null
                }
            }
        }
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
                        waitForPhone(store, local.ip, local.secret, owner) {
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
                start { connectToPhone(store, payload, it) }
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
