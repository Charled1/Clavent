package dev.clavent.ui.theme

import androidx.compose.ui.graphics.Color

/** The colours of the first start that do not follow the chosen look (ADR-0124). */
internal object WelcomeColors {
    /** The dark over the screen during the tour. */
    val shade = Color(0xD106040C)

    /** The small picture of Google's key page keeps that page's own light colours, so it is recognised there. */
    val picturePaper = Color.White
    val pictureInk = Color(0xFF202124)
    val pictureButton = Color(0xFF0B57D0)
    val onPictureButton = Color.White
}
