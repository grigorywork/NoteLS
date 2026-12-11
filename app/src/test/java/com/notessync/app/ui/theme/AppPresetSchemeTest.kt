package com.notessync.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.notessync.appearance.AppColorPreset
import org.junit.Assert.assertTrue
import org.junit.Test

class AppPresetSchemeTest {
    @Test fun `current search highlight differs from other matches and preserves text contrast`() {
        for (preset in AppColorPreset.entries) {
            val dark = preset.dark ?: continue
            val classic = preset.colorScheme()
            for (surface in listOf(classic.background, classic.surface, classic.surfaceVariant)) {
                assertTrue("$preset body text", contrast(classic.onSurface, surface) >= 4.5f)
                assertTrue("$preset action text", contrast(classic.primary, surface) >= 4.5f)
                assertTrue("$preset control outline", contrast(classic.outline, surface) >= 3f)
            }
            assertTrue("$preset filled action", contrast(classic.onPrimary, classic.primary) >= 4.5f)
            assertTrue("$preset preview icon", contrast(Color(preset.onPrimary), Color(preset.primary)) >= 3f)
            val glass = classic.glassified(dark, themedSurface = classic.surface)
            for (scheme in listOf(classic, glass)) {
                val ordinary = scheme.secondaryContainer
                val current = scheme.tertiaryContainer
                assertTrue("$preset match highlights", contrast(ordinary, current) >= 1.18f)
                assertTrue("$preset ordinary match readability", contrast(scheme.onSurface, ordinary) >= 4.5f)
                assertTrue("$preset current match readability", contrast(scheme.onSurface, current) >= 4.5f)
            }
        }
    }

    private fun contrast(a: Color, b: Color): Float {
        val first = a.luminance()
        val second = b.luminance()
        return (maxOf(first, second) + .05f) / (minOf(first, second) + .05f)
    }
}
