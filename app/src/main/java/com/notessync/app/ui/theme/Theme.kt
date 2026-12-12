package com.notessync.app.ui.theme

import com.notessync.app.ui.motion.AppMotionContent

import android.os.Build
import com.notessync.app.i18n.LocalizedUiContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import com.notessync.app.settings.AccentColor
import com.notessync.app.settings.AppFont
import com.notessync.app.settings.InterfaceStyle
import com.notessync.app.settings.GlassAppearance
import com.notessync.appearance.AppColorPreset

// Запасная палитра для устройств без динамического цвета (Android < 12).
private val LightColors = lightColorScheme(
    primary = Color(0xFF6750A4),
    secondary = Color(0xFF625B71),
    tertiary = Color(0xFF7D5260)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFD0BCFF),
    secondary = Color(0xFFCCC2DC),
    tertiary = Color(0xFFEFB8C8)
)

/**
 * Акцентные палитры (Этап 29): primary + контейнеры для светлой и тёмной темы.
 * Остальные слоты — стандартные Material, чтобы компоненты не ломались.
 */
private data class AccentPalette(
    val lightPrimary: Color, val lightContainer: Color, val lightOnContainer: Color,
    val darkPrimary: Color, val darkContainer: Color, val darkOnContainer: Color
)

private val AccentPalettes = mapOf(
    AccentColor.VIOLET to AccentPalette(
        Color(0xFF6750A4), Color(0xFFEADDFF), Color(0xFF21005D),
        Color(0xFFD0BCFF), Color(0xFF4F378B), Color(0xFFEADDFF)
    ),
    AccentColor.BLUE to AccentPalette(
        Color(0xFF0061A4), Color(0xFFD1E4FF), Color(0xFF001D36),
        Color(0xFF9ECAFF), Color(0xFF00497D), Color(0xFFD1E4FF)
    ),
    AccentColor.GREEN to AccentPalette(
        Color(0xFF006E1C), Color(0xFF94F990), Color(0xFF002204),
        Color(0xFF78DC77), Color(0xFF005313), Color(0xFF94F990)
    ),
    AccentColor.ORANGE to AccentPalette(
        Color(0xFF964900), Color(0xFFFFDCC2), Color(0xFF311300),
        Color(0xFFFFB877), Color(0xFF713700), Color(0xFFFFDCC2)
    ),
    AccentColor.PINK to AccentPalette(
        Color(0xFF9C4054), Color(0xFFFFD9DF), Color(0xFF3F0015),
        Color(0xFFFFB1C0), Color(0xFF7B2940), Color(0xFFFFD9DF)
    ),
    AccentColor.TEAL to AccentPalette(
        Color(0xFF006874), Color(0xFF97F0FF), Color(0xFF001F24),
        Color(0xFF4FD8EB), Color(0xFF004F58), Color(0xFF97F0FF)
    )
)

internal fun accentScheme(accent: AccentColor, dark: Boolean) = AccentPalettes[accent]?.let { p ->
    if (dark) {
        DarkColors.copy(
            primary = p.darkPrimary,
            onPrimary = p.lightOnContainer,
            secondary = p.darkPrimary,
            onSecondary = p.lightOnContainer,
            secondaryContainer = p.darkContainer,
            onSecondaryContainer = p.darkOnContainer,
            onTertiary = p.lightOnContainer,
            primaryContainer = p.darkContainer,
            onPrimaryContainer = p.darkOnContainer,
            tertiary = p.darkPrimary,
            tertiaryContainer = p.darkContainer,
            onTertiaryContainer = p.darkOnContainer
        )
    } else {
        LightColors.copy(
            primary = p.lightPrimary,
            onPrimary = Color.White,
            secondary = p.lightPrimary,
            onSecondary = Color.White,
            secondaryContainer = p.lightContainer,
            onSecondaryContainer = p.lightOnContainer,
            onTertiary = Color.White,
            primaryContainer = p.lightContainer,
            onPrimaryContainer = p.lightOnContainer,
            tertiary = p.lightPrimary,
            tertiaryContainer = p.lightContainer,
            onTertiaryContainer = p.lightOnContainer
        )
    }
}

/** Цвет-точка для выбора акцента в настройках. */
fun accentPreviewColor(accent: AccentColor): Color = when (accent) {
    AccentColor.DYNAMIC -> Color(0xFF9E9E9E)
    else -> AccentPalettes.getValue(accent).lightPrimary
}

internal fun AppColorPreset.colorScheme() = run {
    val base = if (dark == true) DarkColors else LightColors
    val canvas = Color(background)
    val panel = Color(surface)
    val card = Color(surfaceVariant)
    val ink = Color(foreground)
    val actionInk = Color(onPrimary)
    val action = Color(actionPrimary)
    val selection = lerp(panel, action, 0.15f)
    val focusedContainer = lerp(panel, action, 0.30f)
    base.copy(
        primary = action, onPrimary = actionInk, primaryContainer = selection, onPrimaryContainer = ink,
        secondary = action, onSecondary = actionInk, secondaryContainer = selection, onSecondaryContainer = ink,
        tertiary = action, onTertiary = actionInk, tertiaryContainer = focusedContainer, onTertiaryContainer = ink,
        background = canvas, onBackground = ink, surface = panel, onSurface = ink,
        surfaceVariant = card, onSurfaceVariant = ink,
        surfaceContainerLowest = canvas, surfaceContainerLow = card, surfaceContainer = panel,
        surfaceContainerHigh = panel, surfaceContainerHighest = card,
        surfaceDim = canvas, surfaceBright = card, surfaceTint = Color.Transparent,
        inverseSurface = ink, inverseOnSurface = canvas, inversePrimary = actionInk,
        outline = lerp(panel, ink, 0.55f), outlineVariant = lerp(panel, ink, 0.24f),
    )
}

@Composable
internal fun rememberBaseColorScheme(
    dark: Boolean, accentColor: AccentColor, dynamicColor: Boolean = true,
    appColorPreset: AppColorPreset = AppColorPreset.DEFAULT,
): androidx.compose.material3.ColorScheme {
    val context = LocalContext.current
    return remember(accentColor, dark, dynamicColor, appColorPreset) {
        when {
            appColorPreset != AppColorPreset.DEFAULT -> appColorPreset.colorScheme()
            accentColor != AccentColor.DYNAMIC -> accentScheme(accentColor, dark)
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
            dark -> DarkColors
            else -> LightColors
        } ?: if (dark) DarkColors else LightColors
    }
}

@Composable
fun NoteSyncTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    accentColor: AccentColor = AccentColor.DYNAMIC,
    fontScale: Float = 1.0f,
    appFont: AppFont = AppFont.SYSTEM,
    interfaceStyle: InterfaceStyle = InterfaceStyle.CLASSIC,
    // Транслучентные активности (быстрая заметка, настройки виджета) передают false:
    // собственный градиент не рисуется; плотность панелей повышена для неизвестного фона.
    glassBackdrop: Boolean = true,
    glassAppearance: GlassAppearance = GlassAppearance(),
    appColorPreset: AppColorPreset = AppColorPreset.DEFAULT,
    content: @Composable () -> Unit
) {
    val dark = appColorPreset.dark ?: darkTheme
    val hasColorPreset = appColorPreset != AppColorPreset.DEFAULT
    // Палитра и типографика пересобираются только при реальной смене темы:
    // раньше любое изменение настроек (прозрачность виджета, цитата) заново
    // строило динамическую схему и перекрашивало всё дерево — на стекле это
    // давало заметные подвисания интерфейса.
    val baseScheme = rememberBaseColorScheme(dark, accentColor, dynamicColor, appColorPreset)

    // Этап 37: матовое стекло — палитра становится полупрозрачной,
    // под контентом рисуется аврора в цвет акцента.
    val glass = interfaceStyle == InterfaceStyle.GLASS
    val colorScheme = remember(baseScheme, glass, dark, glassAppearance, glassBackdrop, hasColorPreset) {
        if (glass) baseScheme.glassified(dark, glassAppearance, externalBackdrop = !glassBackdrop,
            themedSurface = baseScheme.surface.takeIf { hasColorPreset }) else baseScheme
    }
    val typography = remember(fontScale, appFont) { scaledTypography(fontScale, appFont) }

    AppMotionContent {
        LocalizedUiContent {
            com.notessync.app.ui.tasks.TaskDurationContent {
                MaterialTheme(
                    colorScheme = colorScheme,
                    typography = typography
                ) {
                    CompositionLocalProvider(
                        LocalGlassTheme provides GlassTheme(
                            enabled = glass,
                            dark = dark,
                            borderColor = glassBorderColor(dark),
                            appearance = glassAppearance.safe(),
                            externalBackdrop = !glassBackdrop
                        )
                    ) {
                        if (glassBackdrop) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                if (glass) {
                                    AuroraBackground(dark = dark, accent = colorScheme.primary, appearance = glassAppearance,
                                        themedBackground = baseScheme.background.takeIf { hasColorPreset })
                                }
                                content()
                            }
                        } else {
                            content()
                        }
                    }
                }
            }
        }
    }
}
