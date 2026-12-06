package com.notessync.app.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.content.res.ResourcesCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Decode a bounded thumbnail once, off the UI thread, and reuse the launcher's contour resource. */
internal object LauncherArtwork {
    suspend fun preview(context: Context, icon: LauncherIcon, pixels: Int): Bitmap? = withContext(Dispatchers.IO) {
        require(pixels in 32..512)
        val resources = context.resources
        if (icon == LauncherIcon.GRADIENT) {
            val drawable = requireNotNull(ResourcesCompat.getDrawable(resources, icon.artwork, null)).mutate()
            return@withContext Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888).also { target ->
                drawable.setBounds(0, 0, pixels, pixels)
                drawable.draw(Canvas(target))
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true; inScaled = false }
        BitmapFactory.decodeResource(resources, icon.artwork, bounds)
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= pixels) sample *= 2
        val original = BitmapFactory.decodeResource(resources, icon.artwork,
            BitmapFactory.Options().apply { inSampleSize = sample; inScaled = false }) ?: return@withContext null
        try {
            Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888).also { target ->
                val canvas = Canvas(target)
                canvas.drawBitmap(original, null, Rect(0, 0, pixels, pixels), Paint(Paint.FILTER_BITMAP_FLAG))
                icon.outline?.let { resource ->
                    requireNotNull(ResourcesCompat.getDrawable(resources, resource, null)).mutate().apply {
                        setBounds(0, 0, pixels, pixels); draw(canvas)
                    }
                }
            }
        } finally { original.recycle() }
    }
}
