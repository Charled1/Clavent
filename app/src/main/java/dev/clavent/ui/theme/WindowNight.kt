package dev.clavent.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

/** A dark that a page lays over itself, handed on to the strips behind the clock and the gesture bar, which are not the page's. */
internal object WindowNight {
    var shade by mutableStateOf(Color.Transparent)

    /** What of the window lies outside [page]. Under a see-through page the dark would show through its holes. */
    fun strips(
        window: Size,
        page: Rect,
    ): List<Rect> =
        listOf(
            Rect(0f, 0f, window.width, page.top),
            Rect(0f, page.bottom, window.width, window.height),
            Rect(0f, page.top, page.left, page.bottom),
            Rect(page.right, page.top, window.width, page.bottom),
        ).filter { it.width > 0f && it.height > 0f }

    fun draw(
        scope: DrawScope,
        page: Rect,
    ) {
        if (shade.alpha > 0f) strips(scope.size, page).forEach { scope.drawRect(shade, it.topLeft, it.size) }
    }
}
