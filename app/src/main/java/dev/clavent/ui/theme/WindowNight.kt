package dev.clavent.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** A dark that a page lays over itself, handed on to the strips behind the clock and the gesture bar, which are not the page's. */
internal object WindowNight {
    var shade by mutableStateOf(Color.Transparent)
}
