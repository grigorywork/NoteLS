package com.notessync.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.notessync.app.settings.GlassAppearance
import com.notessync.app.settings.GlassBackdrop
import com.notessync.app.ui.theme.auroraBlobColors
import com.notessync.app.ui.theme.glassTintColor

@Composable
internal fun DesktopGlass(glass: GlassAppearance, dark: Boolean, accent: Color, content: @Composable () -> Unit) {
    val base = glassTintColor(glass.tint, dark)
    val softness = glass.frost
    val blur = if (glass.backdrop == GlassBackdrop.SOLID) Modifier else Modifier.blur((18 * softness).dp)
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize().then(blur).drawWithCache {
            val width = size.width
            val height = size.height
            val blobs = auroraBlobColors(dark, accent)
            val centers = listOf(Offset(width * .12f, height * .10f), Offset(width * .95f, height * .22f),
                Offset(width * .8f, height * .92f), Offset(width * .05f, height * .78f))
            val radii = listOf(.85f, .70f, .75f, .60f).map { (width * it * (1f + softness * .7f)).coerceAtLeast(1f) }
            val aurora = centers.mapIndexed { index, center ->
                val color = blobs[index]
                Brush.radialGradient(listOf(color.copy(alpha = color.alpha * (1f - softness * .35f)),
                    Color.Transparent), center = center, radius = radii[index])
            }
            val bands = Brush.linearGradient(listOf(blobs[0], Color.Transparent, blobs[2]),
                start = Offset.Zero, end = Offset(width, height))
            onDrawBehind {
                drawRect(base)
                when (glass.backdrop) {
                    GlassBackdrop.SOLID -> Unit
                    GlassBackdrop.AURORA -> aurora.forEachIndexed { index, brush ->
                        drawCircle(brush, radius = radii[index], center = centers[index])
                    }
                    GlassBackdrop.BANDS -> {
                        drawRect(bands)
                        val color = accent.copy(alpha = (if (dark) .08f else .12f) * (1f - softness * .7f))
                        drawRect(color, topLeft = Offset(width * .12f, 0f), size = Size(width * .22f, height))
                        drawRect(color, topLeft = Offset(width * .66f, 0f), size = Size(width * .12f, height))
                    }
                }
            }
        })
        content()
    }
}
