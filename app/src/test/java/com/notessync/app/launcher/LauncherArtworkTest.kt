package com.notessync.app.launcher

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import com.notessync.app.R
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LauncherArtworkTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private fun draw(drawable: Drawable, size: Int): Bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also {
        drawable.mutate().apply { setBounds(0, 0, size, size); draw(Canvas(it)) }
    }
    private fun pixels(bitmap: Bitmap): IntArray = IntArray(bitmap.width * bitmap.height).also {
        bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    }
    private fun dark(color: Int) = Color.alpha(color) > 240 && Color.red(color) < 125 && Color.green(color) < 80 && Color.blue(color) < 145
    private fun save(bitmap: Bitmap, name: String) {
        File("build/reports/launcher-outline-preview/$name.png").apply { parentFile.mkdirs() }.outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
    @Test fun `compiled contour changes only the checkmark perimeter and preserves the original glass texture`() {
        val original = BitmapFactory.decodeResource(app.resources, R.drawable.launcher_glass,
            BitmapFactory.Options().apply { inScaled = false })
        val outlined = draw(app.resources.getDrawable(R.drawable.launcher_glass_artwork, null), 1254)
        assertEquals(1254, original.width); assertEquals(1254, original.height)
        val before = pixels(original); val after = pixels(outlined)
        var changed = 0; var outside = 0
        for (i in before.indices) if (before[i] != after[i]) {
            changed++
            val x = i % 1254; val y = i / 1254
            if (x !in 180..1110 || y !in 315..1025) outside++
        }
        val darkPixels = after.count(::dark)
        println("ICON_CONTOUR changed=$changed outside=$outside dark=$darkPixels")
        assertEquals("Background and outer glass frame must be byte-identical pixels", 0, outside)
        assertTrue("A visible narrow contour must be rendered", changed in 15_000..100_000)
        assertTrue(darkPixels > 15_000)
        assertEquals(original.getPixel(800, 600), outlined.getPixel(800, 600))
        val preview = draw(app.resources.getDrawable(R.drawable.launcher_glass_artwork, null), 512)
        val basePreview = draw(app.resources.getDrawable(R.drawable.launcher_glass, null), 512)
        save(preview, "glass-outlined-512"); save(basePreview, "glass-original-512")
        original.recycle(); outlined.recycle(); preview.recycle(); basePreview.recycle()
    }
    @Test fun `bounded off-main thumbnails preserve other artwork and reuse the actual contour`() = runBlocking {
        val strip = Bitmap.createBitmap(LauncherIcon.entries.size * 192, 192, Bitmap.Config.ARGB_8888)
        for ((index, icon) in LauncherIcon.entries.withIndex()) {
            val preview = requireNotNull(LauncherArtwork.preview(app, icon, 192))
            assertEquals(192, preview.width); assertEquals(192, preview.height)
            if (icon == LauncherIcon.GLASS || icon == LauncherIcon.GRADIENT) {
                assertTrue(pixels(preview).count(::dark) > 200)
            } else {
                val raw = BitmapFactory.decodeResource(app.resources, icon.artwork,
                    BitmapFactory.Options().apply { inSampleSize = 4; inScaled = false })
                val expected = Bitmap.createScaledBitmap(raw, 192, 192, true)
                assertArrayEquals(icon.name, pixels(expected), pixels(preview))
                if (expected !== raw) expected.recycle()
                raw.recycle()
            }
            Canvas(strip).drawBitmap(preview, index * 192f, 0f, null); preview.recycle()
        }
        save(strip, "launcher-thumbnails-192"); strip.recycle()
        assertThrows(IllegalArgumentException::class.java) { runBlocking { LauncherArtwork.preview(app, LauncherIcon.GLASS, 1024) } }
        Unit // JUnit4 requires a void method; assertThrows itself returns the exception.
    }
    private fun adaptive(api: Int) {
        val component = ComponentName(app.packageName, app.packageName + ".launcher.GlassIcon")
        assertEquals(R.mipmap.launcher_glass,
            app.packageManager.getActivityInfo(component, android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS).icon)
        val drawable = app.resources.getDrawable(R.mipmap.launcher_glass, null)
        assertTrue(drawable is AdaptiveIconDrawable)
        for (size in listOf(48, 96)) {
            val bitmap = draw(drawable, size)
            val count = pixels(bitmap).count(::dark)
            println("ICON_ADAPTIVE api=$api size=$size dark=$count")
            assertTrue("Contour must remain visible in the actual adaptive mask at $size px", count > 10)
            save(bitmap, "adaptive-api$api-$size"); bitmap.recycle()
            for (resource in listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round)) {
                val unchanged = draw(app.resources.getDrawable(resource, null), size)
                val defaultDark = pixels(unchanged).count(::dark)
                println("ICON_DEFAULT api=$api size=$size resource=$resource dark=$defaultDark")
                assertEquals("Default application artwork must remain without the new contour", 0, defaultDark)
                unchanged.recycle()
            }
        }
        assertEquals(R.mipmap.ic_launcher, app.applicationInfo.icon)
        val gradientAlias = ComponentName(app.packageName, app.packageName + ".launcher.GradientIcon")
        assertEquals(R.mipmap.launcher_gradient,
            app.packageManager.getActivityInfo(gradientAlias, android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS).icon)
        val gradient = app.resources.getDrawable(R.mipmap.launcher_gradient, null)
        assertTrue(gradient is AdaptiveIconDrawable)
        for (size in listOf(48, 96)) {
            val bitmap = draw(gradient, size)
            assertTrue("Gradient checkmark outline must remain visible at $size px", pixels(bitmap).count(::dark) > 10)
            save(bitmap, "gradient-api$api-$size")
            bitmap.recycle()
        }
    }
    @Test fun `Android28 adaptive launcher keeps the contour inside48 and96 pixel masks`() = adaptive(28)
    @Test @Config(sdk = [35]) fun `Android35 adaptive launcher keeps the contour inside48 and96 pixel masks`() = adaptive(35)
}
