package com.notessync.app.security.applock

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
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

internal enum class AppLockMethod { FINGERPRINT, DEVICE_CREDENTIAL, LEGACY_SYSTEM_CONFIRMATION }

internal fun hasAppLockCredential(context: Context): Boolean =
    context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

internal fun supportsDeviceCredentialOnly(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

@Composable
internal fun AppLockPrompt(
    requestId: Long, title: String, method: AppLockMethod,
    onAccepted: (Long) -> Unit, onDismissed: () -> Unit
) {
    if (method == AppLockMethod.LEGACY_SYSTEM_CONFIRMATION) {
        LegacyAppLockPrompt(requestId, title, onAccepted, onDismissed)
        return
    }

    val context = LocalContext.current
    val activity = context.fragmentActivity()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val accepted by rememberUpdatedState(onAccepted)
    val dismissed by rememberUpdatedState(onDismissed)
    val cancelLabel = uiText("Отмена")
    val credentialOnly = method == AppLockMethod.DEVICE_CREDENTIAL
    DisposableEffect(requestId, method, activity, lifecycle) {
        var active = true
        var prompt: BiometricPrompt? = null

        fun dismiss() {
            if (!active) return
            active = false
            dismissed()
        }

        fun showPrompt() {
            if (!active || prompt != null) return
            if (activity == null || !hasAppLockCredential(context) ||
                (credentialOnly && !supportsDeviceCredentialOnly()) ||
                (!credentialOnly && !canUseNotebookBiometrics(context))
            ) {
                dismiss()
                return
            }
            val generation = AppLockSession.state.value.generation
            val created = BiometricPrompt(activity, ContextCompat.getMainExecutor(context), object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (!active) return
                    val verified = !credentialOnly ||
                        result.authenticationType == BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL
                    if (verified && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && !activity.isFinishing &&
                        hasAppLockCredential(context) && AppLockSession.state.value.generation == generation
                    ) {
                        active = false
                        accepted(generation)
                    } else dismiss()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = dismiss()
            })
            prompt = created
            val info = BiometricPrompt.PromptInfo.Builder().setTitle(title)
                .setAllowedAuthenticators(if (credentialOnly) DEVICE_CREDENTIAL else BIOMETRIC_STRONG)
            if (!credentialOnly) info.setNegativeButtonText(cancelLabel)
            try { created.authenticate(info.build()) }
            catch (_: Exception) { dismiss() }
        }

        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) showPrompt()
            if (event == Lifecycle.Event.ON_STOP && active) {
                dismiss()
                prompt?.cancelAuthentication()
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

/** Android 8–10 cannot report which method its confirmation screen accepted. Only existing locks use it. */
@Composable
private fun LegacyAppLockPrompt(requestId: Long, title: String, onAccepted: (Long) -> Unit, onDismissed: () -> Unit) {
    val context = LocalContext.current
    val activity = context.fragmentActivity()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val accepted by rememberUpdatedState(onAccepted)
    val dismissed by rememberUpdatedState(onDismissed)
    var launched by remember(requestId) { mutableStateOf(false) }
    var approval by remember(requestId) { mutableStateOf<Long?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (launched) {
            launched = false
            if (result.resultCode == Activity.RESULT_OK && activity?.isFinishing == false && hasAppLockCredential(context)) {
                // Android's external activity can put NoteLS in the background before the result is delivered.
                approval = AppLockSession.state.value.generation
            } else dismissed()
        }
    }
    approval?.let { generation ->
        LaunchedEffect(generation) {
            lifecycle.withStarted {
                if (activity?.isFinishing == false && hasAppLockCredential(context) &&
                    AppLockSession.state.value.generation == generation
                ) accepted(generation) else dismissed()
            }
        }
    }
    LaunchedEffect(requestId) {
        lifecycle.withStarted {
            @Suppress("DEPRECATION") // For an existing protection setting on systems that lack typed credential-only results.
            val intent = context.getSystemService(KeyguardManager::class.java)?.createConfirmDeviceCredentialIntent(title, null)
            if (intent == null || activity?.isFinishing != false) dismissed()
            else {
                launched = true
                try { launcher.launch(intent) }
                catch (_: Exception) {
                    launched = false
                    dismissed()
                }
            }
        }
    }
}

private tailrec fun Context.fragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> if (baseContext !== this) baseContext.fragmentActivity() else null
    else -> null
}
