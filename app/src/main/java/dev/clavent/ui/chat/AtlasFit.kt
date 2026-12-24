package dev.clavent.ui.chat

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.flow.conflate

internal const val SLOT_IDLE_HEIGHT_DP = 86f
internal const val SLOT_WORK_HEIGHT_DP = 104f
internal const val MAP_HEIGHT_DP = 460f

/**
 * How the map fits the space the caller actually has (2026-12-13, device bug): the header and the slot under
 * the map keep their heights, the map takes whatever height is left, so header + map + slot fill the available
 * box exactly and nothing runs below the composer. On a screen too short for even the smallest map the caller
 * scrolls instead of clipping the slot.
 */
internal object AtlasFit {
    /** Smallest height the map stays readable at; below the available height the screen scrolls. */
    const val MIN_MAP_DP = 180f
    private const val HEAD_DP = 24f

    /** Height the slot under the map reserves per mode (approval uses the chat tray). */
    fun slotDp(mode: MikrokosmosMode): Float =
        when (mode) {
            MikrokosmosMode.WORKING -> SLOT_WORK_HEIGHT_DP
            MikrokosmosMode.WAITING -> 0f
            MikrokosmosMode.IDLE, MikrokosmosMode.TYPING -> SLOT_IDLE_HEIGHT_DP
        }

    /** Everything that is not the map: the compact header plus the slot. */
    fun reservedDp(mode: MikrokosmosMode): Float = HEAD_DP + slotDp(mode)

    /** The map's height inside [availableDp] once [reservedDp] is taken out, never under the readable floor. */
    fun mapHeightDp(
        availableDp: Float,
        reservedDp: Float,
    ): Float = (availableDp - reservedDp).coerceAtLeast(MIN_MAP_DP)

    /** Whether header + a readable map + slot fit [availableDp] without scrolling. */
    fun fits(
        availableDp: Float,
        reservedDp: Float,
    ): Boolean = availableDp - reservedDp >= MIN_MAP_DP
}

/**
 * Header, map and slot fitted into the height this box is given: when the box is bounded and tall enough the
 * map weighs the leftover height (the composer and approval tray are already outside this box).
 * When even the smallest map would not fit the column scrolls; unbounded
 * (previews) keeps the old fixed height.
 */
@Composable
internal fun AtlasMapBody(
    input: MikrokosmosInput,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    slot: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val reservedDp = AtlasFit.reservedDp(input.mode)
        val availableDp = maxHeight.value
        val bounded = constraints.hasBoundedHeight
        val fits = bounded && AtlasFit.fits(availableDp, reservedDp)
        val scrollable = bounded && !fits
        Column(
            Modifier
                .fillMaxWidth()
                .then(if (fits) Modifier.fillMaxHeight() else Modifier)
                .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AtlasMapHead()
            val mapModifier = Modifier.bleed(Space.page).fillMaxWidth()
            if (fits) {
                MikrokosmosMap(input, onPick, mapModifier.weight(1f))
            } else if (scrollable) {
                val scrollHeightDp = AtlasFit.mapHeightDp(availableDp, reservedDp)
                MikrokosmosMap(input, onPick, mapModifier.height(scrollHeightDp.dp))
            } else {
                MikrokosmosMap(input, onPick, mapModifier.height(MAP_HEIGHT_DP.dp))
            }
            slot()
        }
    }
}

@Composable
internal fun rememberMapSize(measured: State<IntSize>): IntSize {
    var sizePx by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { measured.value }.conflate().collect { size ->
            if (size != IntSize.Zero) {
                sizePx = size
                kotlinx.coroutines.delay(LAYOUT_INTERVAL_MS)
            }
        }
    }
    return sizePx
}

private const val LAYOUT_INTERVAL_MS = 90L
