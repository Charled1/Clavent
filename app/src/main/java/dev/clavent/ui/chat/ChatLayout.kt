package dev.clavent.ui.chat

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import kotlin.math.roundToInt

/**
 * What the chat shows above the conversation while an app works on the background screen. The composer always
 * comes first: while the keyboard is open the live preview and the strip's open panel give way, so the field and
 * the send button keep their place on a short screen.
 */
object ChatLayout {
    fun showLivePeek(
        occupied: Boolean,
        displayId: Int?,
        imeVisible: Boolean,
    ): Boolean = occupied && displayId != null && !imeVisible

    /** The live window floats over the conversation, takes no room from the composer and so stays while the user types. */
    fun showLiveWindow(
        occupied: Boolean,
        displayId: Int?,
    ): Boolean = occupied && displayId != null

    const val LIVE_MIN_DP = 120
    private const val LIVE_MAX_DP = 264

    /** Width and height (dp) of the live window in a conversation area [roomDp] high; always the shape of a phone screen. */
    fun liveWindowDp(roomDp: Int): Pair<Int, Int> {
        val height = (roomDp - 16).coerceIn(LIVE_MIN_DP, LIVE_MAX_DP)
        return (height * 0.56f).roundToInt() to height
    }

    /** Floor for the cards above the composer, so one approval still fits on a short screen with the keyboard open. */
    const val TRAY_MIN_DP = 120

    /**
     * Most height (dp) the cards above the composer may take together: 40% of the screen, 20% while typing, 62% while
     * an approval waits for its answer. Past it
     * they scroll inside, so the conversation is always reachable.
     */
    fun trayMaxDp(
        screenDp: Int,
        imeVisible: Boolean,
        asking: Boolean = false,
    ): Int =
        maxOf(
            TRAY_MIN_DP,
            screenDp * (
                if (imeVisible) {
                    20
                } else if (asking) {
                    62
                } else {
                    40
                }
            ) / 100,
        )
}

/** Whether the keyboard is open over this window. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun imeVisible(): Boolean = WindowInsets.isImeVisible
