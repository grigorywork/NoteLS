package com.notessync.app.ui.motion

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.ui.navigation.Routes

@Immutable
internal data class AppMotion(val enabled: Boolean = true, val systemDisabled: Boolean = false)

internal val LocalAppMotion = staticCompositionLocalOf { AppMotion() }

/** Reuse Compose's existing observable system scale; no additional settings observer or ticker. */
@Composable
internal fun AppMotionContent(appEnabled: Boolean? = null, content: @Composable () -> Unit) {
    val enabled = appEnabled ?: SettingsRepository.get(LocalContext.current).state.collectAsStateWithLifecycle().value.uiAnimations
    val context = rememberCoroutineScope().coroutineContext
    val scale = context[MotionDurationScale]?.scaleFactor ?: if (ValueAnimator.areAnimatorsEnabled()) 1f else 0f
    val disabled = !scale.isFinite() || scale <= 0f
    CompositionLocalProvider(LocalAppMotion provides AppMotion(enabled && !disabled, disabled), content = content)
}

internal fun supportsEntryMotion(route: String): Boolean = route in setOf(
    Routes.NOTES, Routes.CALENDAR, Routes.AGENDA, Routes.ANALYTICS, Routes.QUOTES
)

/** Only the current screen appears. Navigation never animates or retains the outgoing screen. */
@Composable
internal fun PublicScreenEntry(route: String, content: @Composable () -> Unit) {
    if (!supportsEntryMotion(route)) { content(); return }
    val enabled = LocalAppMotion.current.enabled
    val opacity = remember(route) { Animatable(if (enabled) 0.9f else 1f) }
    LaunchedEffect(enabled, route) {
        if (enabled) opacity.animateTo(1f, tween(140)) else opacity.snapTo(1f)
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (enabled) opacity.value else 1f }) { content() }
}
