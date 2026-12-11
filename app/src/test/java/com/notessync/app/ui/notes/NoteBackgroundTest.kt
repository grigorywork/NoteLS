package com.notessync.app.ui.notes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.notessync.appearance.NoteBackgroundPreset
import com.notessync.app.ui.tasks.taskColorOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteBackgroundTest {
    @Test fun `all ten note backgrounds fit existing projections and keep text legible in both modes`() {
        val choices = NoteBackgroundPreset.entries
        assertEquals(10, choices.size)
        assertEquals(10, choices.map { it.key }.toSet().size)
        assertTrue(choices.all { it.key.length <= 16 })

        for (dark in listOf(false, true)) {
            val foreground = notePresetForeground(dark).luminance()
            val colors = choices.map { preset ->
                val editor = noteBackground(preset.key, Color.Transparent, dark)
                val card = noteBackground(preset.key, Color.Magenta, dark)
                assertEquals(editor, card)
                assertEquals(1f, card.alpha, 0f)
                val background = card.luminance()
                val contrast = (maxOf(foreground, background) + .05f) / (minOf(foreground, background) + .05f)
                assertTrue("${preset.key} contrast in dark mode $dark: $contrast", contrast >= 4.5f)
                card
            }
            assertEquals(10, colors.toSet().size)
        }
    }

    @Test fun `legacy colors still mix with the existing surface and unknown colors use it as-is`() {
        val base = Color(0xFF151922)
        val legacy = taskColorOption("mint").accent
        assertEquals(lerp(base, legacy, .22f), noteBackground("mint", base, true))
        assertEquals(legacy.copy(alpha = .22f), noteBackground("mint", Color.Transparent, true))
        assertEquals(base, noteBackground("", base, true))
        assertEquals(base, noteBackground("unknown", base, true))
    }
}
