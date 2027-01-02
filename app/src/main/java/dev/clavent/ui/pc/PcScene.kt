package dev.clavent.ui.pc

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import dev.clavent.crew.CrewInk
import dev.clavent.crew.Gear
import dev.clavent.crew.Look
import dev.clavent.crew.bust
import dev.clavent.crew.quietMotion
import dev.clavent.engine.CrewArea
import dev.clavent.pc.PcWork
import kotlinx.coroutines.delay

internal enum class Mood { AWAKE, ASLEEP, ASKING }

/** The agents of the computer as it draws them itself (`pc/app/faces.blood`); any other gets a quiet one. */
private val GUESTS =
    mapOf(
        "claude" to guest(0xFFCF8A70, 0, 0, Gear.HOOD),
        "codex" to guest(0xFF8BACC7, 1, 2, Gear.PHONES, Gear.ZIP),
        "antigravity" to guest(0xFF6BAB98, 2, 1, Gear.GOGGLES, Gear.ZIP),
        "opencode" to guest(0xFFC9A35C, 1, 0, Gear.BUCKET, Gear.ZIP),
        "copilot" to guest(0xFF98A3BD, 3, 3, Gear.BACK_CAP, Gear.ZIP),
        "grok" to guest(0xFF6D7697, 0, 2, Gear.BEANIE, Gear.ZIP),
        "clavent" to guest(0xFFD3CDBF, 3, 3, Gear.CAP, Gear.COLLAR),
    )
private val OTHER = guest(0xFF8A93BB, 2, 1, Gear.ZIP)

private fun guest(
    coat: Long,
    skin: Int,
    head: Int,
    vararg gear: Gear,
) = Look(CrewArea.CORE, skin, gear.toList(), head, Color(coat))

internal data class Seat(
    val look: String,
    val mood: Mood,
)

private const val SEATS = 3

/** Who sits at the computer: whoever asks first, then those at work, then the last one that finished, asleep. */
internal fun seats(
    works: List<PcWork>,
    asker: String?,
    away: Boolean,
): List<Seat> {
    val busy = works.flatMap { w -> w.lanes.filter { it.busy } }.map { Seat(it.look, Mood.AWAKE) }
    val rest = works.flatMap { it.lanes }.map { Seat(it.look, Mood.ASLEEP) }
    val all = (listOfNotNull(asker?.let { Seat(it, Mood.ASKING) }) + busy + rest).distinctBy { it.look }.take(SEATS)
    return if (away) all.map { it.copy(mood = Mood.ASLEEP) } else all
}

private const val W = 390f
private const val H = 256f
private const val FACE = 120f
private const val FOOT = 134f
private const val FLOOR = 208f
private val SCREEN = Rect(57f, 34f, 333f, 202f)

/** The user's computer, the sister of the winged telephone on the home page, with the agents behind its glass. */
@Composable
internal fun PcScene(
    seats: List<Seat>,
    modifier: Modifier = Modifier,
) {
    val shut by blink(seats.any { it.mood != Mood.ASLEEP })
    Canvas(modifier.fillMaxWidth().aspectRatio(W / H)) {
        val k = size.width / W
        scale(k, k, Offset.Zero) {
            drawCircle(CrewInk.sun, SUN, Offset(W / 2, SUN_Y))
            drawPath(
                Path().apply {
                    moveTo(172f, 206f)
                    lineTo(218f, 206f)
                    lineTo(226f, 244f)
                    lineTo(164f, 244f)
                    close()
                },
                CrewInk.stand,
            )
            box(Rect(128f, 238f, 262f, 250f), 6f, CrewInk.wing)
            box(Rect(45f, 22f, 345f, 214f), 34f, CrewInk.wing)
            box(SCREEN, 22f, CrewInk.ink)
            clipPath(Path().apply { addRoundRect(RoundRect(SCREEN, CornerRadius(22f, 22f))) }) {
                // The one in front is drawn last.
                places(seats).asReversed().forEach { (seat, x, w) -> sit(seat, x, w, shut) }
            }
        }
    }
}

private const val SUN = 122f
private const val SUN_Y = 128f

private fun DrawScope.box(
    at: Rect,
    round: Float,
    color: Color,
) = drawRoundRect(color, at.topLeft, at.size, CornerRadius(round, round))

private data class Place(
    val seat: Seat,
    val x: Float,
    val w: Float,
)

/** One that asks comes forward; otherwise they sit side by side. */
private fun places(seats: List<Seat>): List<Place> {
    val first = seats.firstOrNull() ?: return emptyList()
    val middle = W / 2
    return when {
        seats.size == 1 -> listOf(Place(first, middle - FRONT / 2, FRONT))
        seats.size == 2 && first.mood != Mood.ASKING -> listOf(Place(first, 72f, PAIR), Place(seats[1], 206f, PAIR))
        seats.size == 2 -> listOf(Place(first, 92f, FRONT), Place(seats[1], 226f, BACK))
        else -> listOf(Place(first, middle - FRONT / 2, FRONT), Place(seats[1], 64f, BACK), Place(seats[2], W - 64f - BACK, BACK))
    }
}

private const val FRONT = 138f
private const val PAIR = 112f
private const val BACK = 86f

private fun DrawScope.sit(
    seat: Seat,
    x: Float,
    w: Float,
    shut: Boolean,
) {
    val k = w / FACE
    translate(x, FLOOR - FOOT * k) { scale(k, k, Offset.Zero) { face(seat, shut) } }
}

private fun DrawScope.face(
    seat: Seat,
    shut: Boolean,
) = bust(GUESTS[seat.look] ?: OTHER, seat.mood != Mood.ASLEEP && !shut, seat.mood == Mood.ASKING)

/** One agent of the computer beside its job; a decoration, so a screen reader passes over it. */
@Composable
internal fun GuestFace(
    look: String,
    size: Dp,
    mood: Mood,
    modifier: Modifier = Modifier,
) {
    val shut by blink(mood == Mood.AWAKE)
    Canvas(modifier.size(size, size * (FACE_TALL / FACE))) {
        val k = this.size.width / FACE
        scale(k, k, Offset.Zero) { translate(0f, FACE_TALL - FOOT) { face(Seat(look, mood), shut) } }
    }
}

private const val FACE_TALL = 138f

/** Blinks only while work is really under way, and never where animations are off. */
@Composable
private fun blink(on: Boolean): androidx.compose.runtime.State<Boolean> {
    val still = quietMotion()
    return produceState(false, on, still) {
        value = false
        while (on && !still) {
            delay(OPEN_MS)
            value = true
            delay(SHUT_MS)
            value = false
        }
    }
}

private const val OPEN_MS = 3_800L
private const val SHUT_MS = 140L
