package com.notessync.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.Density
import com.notessync.app.settings.AppFont
import com.notessync.app.ui.theme.glassified
import com.notessync.app.ui.theme.glassTintColor
import com.notessync.app.ui.tasks.taskColorOptionOrNull
import java.util.Locale

private val light = lightColorScheme(
    primary = Color(0xff485c91), onPrimary = Color.White,
    primaryContainer = Color(0xffdae2ff), onPrimaryContainer = Color(0xff001848),
    secondary = Color(0xff575e76), secondaryContainer = Color(0xffdde2f9),
    onSecondaryContainer = Color(0xff151b30), background = Color(0xfffaf8ff),
    onBackground = Color(0xff191b22), surface = Color(0xfffaf8ff), onSurface = Color(0xff191b22),
    surfaceVariant = Color(0xffe2e2ec), onSurfaceVariant = Color(0xff454650),
    surfaceContainerLow = Color(0xfff4f3fa), surfaceContainer = Color(0xffeeedf4),
    surfaceContainerHigh = Color(0xffe8e7ef), outline = Color(0xff767681),
    outlineVariant = Color(0xffc7c6d1)
)

private val dark = darkColorScheme(
    primary = Color(0xffb3c5ff), onPrimary = Color(0xff172d60),
    primaryContainer = Color(0xff314578), onPrimaryContainer = Color(0xffdae2ff),
    secondary = Color(0xffc0c6df), secondaryContainer = Color(0xff414659),
    onSecondaryContainer = Color(0xffdde2f9), background = Color(0xff121318),
    onBackground = Color(0xffe3e1ea), surface = Color(0xff121318), onSurface = Color(0xffe3e1ea),
    surfaceVariant = Color(0xff464650), onSurfaceVariant = Color(0xffc7c6d0),
    surfaceContainerLow = Color(0xff1a1b21), surfaceContainer = Color(0xff1e1f25),
    surfaceContainerHigh = Color(0xff292a2f), outline = Color(0xff90909a),
    outlineVariant = Color(0xff464650)
)

private data class Palette(val lightPrimary: Long, val lightContainer: Long, val darkPrimary: Long,
    val darkContainer: Long, val low: Long)

private val accents = mapOf(
    AccentColor.VIOLET to Palette(0xff6750a4, 0xffeaddff, 0xffd0bcff, 0xff4f378b, 0xff21005d),
    AccentColor.BLUE to Palette(0xff0061a4, 0xffd1e4ff, 0xff9ecaff, 0xff00497d, 0xff001d36),
    AccentColor.GREEN to Palette(0xff006e1c, 0xff94f990, 0xff78dc77, 0xff005313, 0xff002204),
    AccentColor.ORANGE to Palette(0xff964900, 0xffffdcc2, 0xffffb877, 0xff713700, 0xff311300),
    AccentColor.PINK to Palette(0xff9c4054, 0xffffd9df, 0xffffb1c0, 0xff7b2940, 0xff3f0015),
    AccentColor.TEAL to Palette(0xff006874, 0xff97f0ff, 0xff4fd8eb, 0xff004f58, 0xff001f24)
)

private val LocalGlassBackdrop = staticCompositionLocalOf<Color?> { null }

@Composable
internal fun desktopOverlayColor(color: Color): Color {
    val backdrop = LocalGlassBackdrop.current ?: return color
    return color.compositeOver(backdrop)
}

@Composable
internal fun DesktopOverlayTheme(content: @Composable () -> Unit) {
    val backdrop = LocalGlassBackdrop.current
    if (backdrop == null) {
        content()
        return
    }
    val colors = MaterialTheme.colorScheme
    val opaque = remember(colors, backdrop) {
        colors.copy(
            surface = colors.surface.compositeOver(backdrop),
            surfaceContainerLow = colors.surfaceContainerLow.compositeOver(backdrop),
            surfaceContainer = colors.surfaceContainer.compositeOver(backdrop),
            surfaceContainerHigh = colors.surfaceContainerHigh.compositeOver(backdrop),
            surfaceContainerHighest = colors.surfaceContainerHighest.compositeOver(backdrop)
        )
    }
    MaterialTheme(colorScheme = opaque, content = content)
}

internal fun desktopNoteBackground(key: String?, base: Color): Color {
    val accent = taskColorOptionOrNull(key)?.accent ?: return base
    return if (base.alpha == 0f) accent.copy(alpha = .22f)
    else lerp(base, accent.copy(alpha = base.alpha), .22f)
}

@Composable
internal fun DesktopTheme(settings: DesktopSettings, content: @Composable () -> Unit) {
    val useDark = when (settings.theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val classicColors = remember(useDark, settings.accent) {
        val base = if (useDark) dark else light
        val p = accents[settings.accent] ?: return@remember base
        val primary = Color(if (useDark) p.darkPrimary else p.lightPrimary)
        val onPrimary = if (useDark) Color(p.low) else Color.White
        val container = Color(if (useDark) p.darkContainer else p.lightContainer)
        val onContainer = Color(if (useDark) p.lightContainer else p.low)
        base.copy(primary = primary, onPrimary = onPrimary, primaryContainer = container,
            onPrimaryContainer = onContainer, secondary = primary, onSecondary = onPrimary,
            secondaryContainer = container, onSecondaryContainer = onContainer)
    }
    val appearance = settings.glass
    val colors = remember(classicColors, useDark, settings.glassStyle, appearance) {
        if (settings.glassStyle) classicColors.glassified(useDark, appearance) else classicColors
    }
    val typography = remember(settings.font) { desktopTypography(settings.font) }
    val density = LocalDensity.current
    val scale = settings.fontScale.takeIf(Float::isFinite)?.coerceIn(0.85f, 1.5f) ?: 1f
    val glassBackdrop = if (settings.glassStyle) glassTintColor(appearance.tint, useDark) else null
    CompositionLocalProvider(
        LocalDensity provides Density(density.density, density.fontScale * scale),
        LocalGlassBackdrop provides glassBackdrop
    ) {
        MaterialTheme(colorScheme = colors, typography = typography) {
            if (settings.glassStyle) DesktopGlass(appearance, useDark, colors.primary, content)
            else content()
        }
    }
}

internal fun desktopFont(font: AppFont): FontFamily = when (font) {
    AppFont.SANS -> FontFamily.SansSerif
    AppFont.SERIF -> FontFamily.Serif
    AppFont.MONO -> FontFamily.Monospace
    AppFont.CURSIVE -> FontFamily.Cursive
    else -> {
        val resource = if (font == AppFont.SYSTEM) "roboto" else font.name.lowercase(Locale.ROOT)
        FontFamily(Font("fonts/${resource}_regular.ttf", FontWeight.Normal),
            Font("fonts/${resource}_bold.ttf", FontWeight.Bold))
    }
}

private fun desktopTypography(font: AppFont): Typography {
    val family = desktopFont(font)
    val defaults = Typography()
    return Typography(
        displayLarge = defaults.displayLarge.copy(fontFamily = family),
        displayMedium = defaults.displayMedium.copy(fontFamily = family),
        displaySmall = defaults.displaySmall.copy(fontFamily = family),
        headlineLarge = defaults.headlineLarge.copy(fontFamily = family),
        headlineMedium = defaults.headlineMedium.copy(fontFamily = family),
        headlineSmall = defaults.headlineSmall.copy(fontFamily = family),
        titleLarge = defaults.titleLarge.copy(fontFamily = family),
        titleMedium = defaults.titleMedium.copy(fontFamily = family),
        titleSmall = defaults.titleSmall.copy(fontFamily = family),
        bodyLarge = defaults.bodyLarge.copy(fontFamily = family),
        bodyMedium = defaults.bodyMedium.copy(fontFamily = family),
        bodySmall = defaults.bodySmall.copy(fontFamily = family),
        labelLarge = defaults.labelLarge.copy(fontFamily = family),
        labelMedium = defaults.labelMedium.copy(fontFamily = family),
        labelSmall = defaults.labelSmall.copy(fontFamily = family)
    )
}
