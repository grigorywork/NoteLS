package com.notessync.app.security.applock

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleEventEffect
import com.notessync.app.i18n.uiText
import com.notessync.app.security.biometrics.canUseNotebookBiometrics

@Composable
internal fun AppLockGate(activity: FragmentActivity, compact: Boolean = false, content: @Composable () -> Unit) {
    val settings = remember(activity) { AppLockSettings.get(activity) }
    val enabled by settings.enabled.collectAsState()
    val session by AppLockSession.state.collectAsState()
    val stateHolder = rememberSaveableStateHolder()
    AppLockRecents(activity, enabled)
    if (enabled && !session.unlocked) {
        AppLockScreen(compact, AppLockSession::unlock)
    } else stateHolder.SaveableStateProvider("note-app-content", content = content)
}

@Composable
private fun AppLockScreen(compact: Boolean, onAccepted: (Long) -> Unit) {
    val context = LocalContext.current
    var credential by remember(context) { mutableStateOf(hasAppLockCredential(context)) }
    var fingerprint by remember(context) { mutableStateOf(credential && canUseNotebookBiometrics(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        credential = hasAppLockCredential(context)
        fingerprint = credential && canUseNotebookBiometrics(context)
    }
    val strictCredential = supportsDeviceCredentialOnly()
    var requestId by remember { mutableLongStateOf(0) }
    var pending by remember { mutableStateOf<AppLockMethod?>(null) }
    fun request(method: AppLockMethod) {
        requestId++
        pending = method
    }

    val frame = if (compact) Modifier.fillMaxWidth() else Modifier.fillMaxSize().safeDrawingPadding()
    Surface(frame.testTag("app-lock-screen"), color = MaterialTheme.colorScheme.background) {
        Box(contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(uiText("Вход в NoteLS"), style = MaterialTheme.typography.headlineSmall)
                Text(uiText(if (credential) "Выберите способ входа" else "В настройках телефона нужна блокировка экрана"),
                    textAlign = TextAlign.Center)
                if (fingerprint) Button(onClick = { request(AppLockMethod.FINGERPRINT) }, enabled = pending == null) {
                    Text(uiText("Разблокировать по отпечатку"))
                }
                if (credential) OutlinedButton(
                    onClick = { request(if (strictCredential) AppLockMethod.DEVICE_CREDENTIAL else AppLockMethod.LEGACY_SYSTEM_CONFIRMATION) },
                    enabled = pending == null
                ) {
                    Text(uiText(if (strictCredential) "PIN, графический ключ или пароль" else "Системное подтверждение"))
                }
            }
        }
    }
    pending?.let { method ->
        AppLockPrompt(requestId, uiText("Вход в NoteLS"), method, onAccepted = { generation ->
            pending = null
            onAccepted(generation)
        }, onDismissed = { pending = null })
    }
}

@Composable
private fun AppLockRecents(activity: FragmentActivity, enabled: Boolean) {
    DisposableEffect(activity, enabled) {
        val lifecycle = activity.lifecycle
        val secure = WindowManager.LayoutParams.FLAG_SECURE
        var owned = false
        fun protect() {
            if (activity.window.attributes.flags and secure == 0) {
                activity.window.addFlags(secure)
                owned = true
            }
        }
        fun restore() {
            if (owned) activity.window.clearFlags(secure)
            owned = false
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) protect()
            if (event == Lifecycle.Event.ON_RESUME) restore()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(!enabled)
        else if (enabled) {
            lifecycle.addObserver(observer)
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) protect()
        }
        onDispose {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(true)
            else { lifecycle.removeObserver(observer); restore() }
        }
    }
}
