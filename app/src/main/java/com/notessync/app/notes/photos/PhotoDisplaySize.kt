package com.notessync.app.notes.photos

/** Display metadata only. Resizing never changes the original image file. */
data class PhotoDisplaySize(val width: Int = DEFAULT_WIDTH, val height: Int = DEFAULT_HEIGHT) {
    fun bounded() = PhotoDisplaySize(
        (if (width > 0) width else DEFAULT_WIDTH).coerceIn(MIN, MAX),
        (if (height > 0) height else DEFAULT_HEIGHT).coerceIn(MIN, MAX))
    companion object {
        const val MIN = 144
        const val MAX = 720
        const val DEFAULT_WIDTH = 240
        const val DEFAULT_HEIGHT = 180
    }
}
/** Power-of-two sampling bound; all calculations use Long to handle corrupt extreme dimensions. */
fun photoSampleSize(width: Int, height: Int, limit: Int): Int {
    require(limit > 0)
    var sample = 1
    val longest = maxOf(width, height).coerceAtLeast(0).toLong()
    while (sample < (1 shl 30) && (longest + sample - 1) / sample > limit) sample *= 2
    return sample
}
