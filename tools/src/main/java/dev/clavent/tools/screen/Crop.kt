package dev.clavent.tools.screen

/** A screen region for screen_capture, clamped to the screen; null when no region (or an empty one) was asked for. */
data class Crop(val x: Int, val y: Int, val width: Int, val height: Int) {
    companion object {
        fun of(
            x: Int?,
            y: Int?,
            width: Int?,
            height: Int?,
            screenW: Int,
            screenH: Int,
        ): Crop? {
            if (x == null && y == null && width == null && height == null) return null
            val left = (x ?: 0).coerceAtLeast(0)
            val top = (y ?: 0).coerceAtLeast(0)
            val right = minOf(screenW, (x ?: 0) + (width ?: screenW))
            val bottom = minOf(screenH, (y ?: 0) + (height ?: screenH))
            if (right <= left || bottom <= top) return null
            return Crop(left, top, right - left, bottom - top)
        }
    }
}
