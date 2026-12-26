package dev.clavent.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * The tour of the real screen (ADR-0124): a light over one control after the other. Where [Stop.real] the user taps the
 * control itself and it does what it always does; the others are shown, since a tap would open the keyboard, the
 * microphone or nothing at all. "Turu bitir" is always there; Ayarlar › Hakkında starts it again.
 */
object AppTour {
    enum class Stop(val real: Boolean) {
        WRITE(false),
        TALK(false),
        ADD(true),
        TODAY(true),
        APPROVAL(false),
        STOP(false),
        MENU(true),
        SETTINGS(true),
    }

    fun stop(step: Int): Stop = Stop.entries[step.coerceIn(0, Stop.entries.lastIndex)]

    fun next(step: Int): Int? = (step + 1).takeIf { it < Stop.entries.size }

    fun show(
        tourDone: Boolean,
        chatEmpty: Boolean,
    ): Boolean = !tourDone && chatEmpty

    /** The settings stand in the menu: with the menu open the tour is at them, and closing it goes back to the menu's button. */
    fun withMenu(
        step: Int,
        menuOpen: Boolean,
    ): Int =
        when {
            menuOpen -> Stop.SETTINGS.ordinal
            stop(step) == Stop.SETTINGS -> Stop.MENU.ordinal
            else -> step
        }
}

/** Where the tour's controls are on the screen now, and which of them was tapped. Costs nothing while no tour runs. */
internal object TourSpots {
    var on by mutableStateOf(false)
    val at = mutableStateMapOf<AppTour.Stop, Rect>()
    var onTap: (AppTour.Stop) -> Unit = {}
}

/** Names this control for the tour. */
@Composable
internal fun Modifier.tourSpot(stop: AppTour.Stop): Modifier {
    if (!TourSpots.on) return this
    val now by rememberUpdatedState(stop)
    return onGloballyPositioned { TourSpots.at[now] = it.boundsInWindow() }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                // Only watched: the tap still reaches the control.
                val up = event.type == PointerEventType.Release && event.changes.all { it.position.x in 0f..size.width.toFloat() && it.position.y in 0f..size.height.toFloat() }
                if (up) TourSpots.onTap(now)
            }
        }
    }
}
