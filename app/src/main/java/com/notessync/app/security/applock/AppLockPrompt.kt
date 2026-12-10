package com.notessync.app.security.applock

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricPrompt
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withStarted
import com.notessync.app.i18n.uiText
import com.notessync.app.security.biometrics.canUseNotebookBiometrics

internal fun hasAppLockCredential(context: Context): Boolean =
    context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

/** Only Android's successful fingerprint or device credential result can authorize an attempt. */
@Composable
internal fun AppLockPrompt(requestId: Long, title: String, preferCredential: Boolean = false,
    onAccepted: (Long) -> Unit, onDismissed: () -> Unit) {
    val context = LocalContext.current
    val activity = context.fragmentActivity()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val accepted by rememberUpdatedState(onAccepted)
    val dismissed by rememberUpdatedState(onDismissed)
    var credential by remember(requestId) { mutableStateOf(preferCredential) }
    var credentialLaunched by remember(requestId) { mutableStateOf(false) }
    var credentialApproval by remember(requestId) { mutableStateOf<Long?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (credentialLaunched) {
            credentialLaunched = false
            if (result.resultCode == Activity.RESULT_OK && activity?.isFinishing == false) {
                credentialApproval = AppLockSession.state.value.generation
            } else dismissed()
        }
    }
    credentialApproval?.let { generation ->
        LaunchedEffect(generation) {
            lifecycle.withStarted {
                if (activity?.isFinishing == false && AppLockSession.state.value.generation == generation) {
                    accepted(generation)
                } else dismissed()
            }
        }
    }

    if (credential) LaunchedEffect(requestId) {
        lifecycle.withStarted {
            @Suppress("DEPRECATION") // The secure device credential works independently of enrolled biometrics on API 26+.
            val intent = context.getSystemService(KeyguardManager::class.java)?.createConfirmDeviceCredentialIntent(title, null)
            if (intent == null) dismissed()
            else {
                credentialLaunched = true
                try { launcher.launch(intent) }
                catch (_: Exception) {
                    credentialLaunched = false
                    dismissed()
                }
            }
        }
    } else DisposableEffect(requestId, activity, lifecycle) {
        var active = true
        var prompt: BiometricPrompt? = null
        fun showPrompt() {
            if (!active || prompt != null) return
            if (activity == null || !canUseNotebookBiometrics(context)) {
                dismissed()
                return
            }
            val generation = AppLockSession.state.value.generation
            prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(context), object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (active && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && !activity.isFinishing &&
                        AppLockSession.state.value.generation == generation) {
                        accepted(generation)
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (!active) return
                    if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON) credential = true else dismissed()
                }
            })
            val info = BiometricPrompt.PromptInfo.Builder().setTitle(title)
                .setAllowedAuthenticators(BIOMETRIC_STRONG)
                .setNegativeButtonText(uiText("Пароль телефона"))
                .build()
            try { prompt?.authenticate(info) }
            catch (_: Exception) { dismissed() }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) showPrompt()
            if (event == Lifecycle.Event.ON_STOP && active) {
                active = false
                prompt?.cancelAuthentication()
                dismissed()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            active = false
            prompt?.cancelAuthentication()
        }
    }
}

private tailrec fun Context.fragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> if (baseContext !== this) baseContext.fragmentActivity() else null
    else -> null
}
