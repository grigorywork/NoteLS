package com.notessync.app.ui.settings

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.fingerprint.FingerprintManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.biometric.BiometricManager
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.notessync.app.i18n.uiText
import com.notessync.app.security.applock.AppLockPrompt
import com.notessync.app.security.applock.AppLockSettings
import kotlinx.coroutines.launch

private enum class FingerprintAvailability {
    READY, NEEDS_SCREEN_LOCK, NEEDS_ENROLLMENT, UNAVAILABLE
}

@Suppress("DEPRECATION") // FingerprintManager distinguishes no enrollment on Android 9 and 10.
private fun fingerprintAvailability(context: Context): FingerprintAvailability {
    if (context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure != true) {
        return FingerprintAvailability.NEEDS_SCREEN_LOCK
    }
    val result = runCatching { BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) }
        .getOrDefault(BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE)
    if (result == BiometricManager.BIOMETRIC_STATUS_UNKNOWN && Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
        val needsEnrollment = runCatching {
            context.getSystemService(FingerprintManager::class.java)?.let {
                it.isHardwareDetected && !it.hasEnrolledFingerprints()
            } == true
        }.getOrDefault(false)
        if (needsEnrollment) return FingerprintAvailability.NEEDS_ENROLLMENT
    }
    return when (result) {
        BiometricManager.BIOMETRIC_SUCCESS -> FingerprintAvailability.READY
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> FingerprintAvailability.NEEDS_ENROLLMENT
        else -> FingerprintAvailability.UNAVAILABLE
    }
}

@Suppress("DEPRECATION") // Android 9 and 10 expose the fingerprint-specific enrollment action.
internal fun openPhoneSecuritySettings(context: Context, enrollFingerprint: Boolean): Boolean {
    val enrollment = when {
        !enrollFingerprint -> null
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> Intent(Settings.ACTION_BIOMETRIC_ENROLL).putExtra(
            Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED, BiometricManager.Authenticators.BIOMETRIC_STRONG
        )
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> Intent(Settings.ACTION_FINGERPRINT_ENROLL)
        else -> null
    }
    for (intent in listOfNotNull(enrollment, Intent(Settings.ACTION_SECURITY_SETTINGS))) {
        try {
            context.startActivity(intent)
            return true
        } catch (_: ActivityNotFoundException) {
            // Some devices provide only the general security settings screen.
        } catch (_: SecurityException) {
            // Some device policies restrict direct enrollment.
        }
    }
    return false
}

@Composable
internal fun AppProtectionSettings(snackbarHostState: SnackbarHostState) {
    val context = LocalContext.current
    val settings = remember(context) { AppLockSettings.get(context) }
    val enabled by settings.enabled.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var availability by remember(context) { mutableStateOf(fingerprintAvailability(context)) }
    var pendingRequest by remember { mutableStateOf<Long?>(null) }
    var saving by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { availability = fingerprintAvailability(context) }

    fun applyProtection(authenticatedGeneration: Long?) {
        saving = true
        scope.launch {
            val saved = try {
                if (authenticatedGeneration == null) settings.disable() else settings.enable(authenticatedGeneration)
            } finally { saving = false }
            if (!saved) snackbarHostState.showSnackbar(uiText("Не удалось сохранить настройку защиты."))
        }
    }

    pendingRequest?.let { request ->
        AppLockPrompt(request, uiText("Включить вход по отпечатку"),
            onAccepted = { generation ->
                if (pendingRequest == request) {
                    pendingRequest = null
                    availability = fingerprintAvailability(context)
                    if (availability == FingerprintAvailability.READY) applyProtection(generation)
                }
            },
            onDismissed = { if (pendingRequest == request) pendingRequest = null })
    }

    val canChange = !saving && pendingRequest == null && (enabled || availability == FingerprintAvailability.READY)
    val description = when (availability) {
        FingerprintAvailability.READY -> "Для резервного входа используйте PIN-код, графический ключ или пароль телефона."
        FingerprintAvailability.NEEDS_SCREEN_LOCK -> "Сначала настройте блокировку экрана телефона."
        FingerprintAvailability.NEEDS_ENROLLMENT -> "Добавьте отпечаток в настройках телефона."
        FingerprintAvailability.UNAVAILABLE -> "Отпечаток недоступен на этом устройстве."
    }
    SettingsCard(Modifier.fillMaxWidth()) {
        SettingsItem(
            headlineContent = { Text(uiText("Вход по отпечатку")) },
            supportingContent = { Text(uiText(description)) },
            leadingContent = { Icon(Icons.Default.Fingerprint, contentDescription = null) },
            trailingContent = { Switch(checked = enabled, enabled = canChange, onCheckedChange = null) },
            modifier = Modifier.fillMaxWidth().testTag("app-fingerprint-lock")
                .toggleable(value = enabled, enabled = canChange, role = Role.Switch) { checked ->
                    if (checked) {
                        availability = fingerprintAvailability(context)
                        if (availability == FingerprintAvailability.READY) pendingRequest = SystemClock.elapsedRealtimeNanos()
                    } else applyProtection(null)
                }
        )
        if (availability != FingerprintAvailability.READY) {
            val enrollment = availability == FingerprintAvailability.NEEDS_ENROLLMENT
            TextButton(
                enabled = !saving && pendingRequest == null,
                modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
                onClick = {
                    if (!openPhoneSecuritySettings(context, enrollFingerprint = enrollment)) {
                        scope.launch { snackbarHostState.showSnackbar(uiText("Не удалось открыть настройки телефона.")) }
                    }
                }
            ) { Text(uiText(if (enrollment) "Настроить отпечаток" else "Настройки защиты телефона")) }
        }
    }
}
