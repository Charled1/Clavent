package dev.clavent.crew

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.clavent.engine.CrewArea
import kotlinx.coroutines.delay

/** The fixed colours of the drawings: they look the same in every look of the app. */
object CrewInk {
    val ink = Color(0xFF11152A)
    val eye = Color(0xFFE6CF86)
    val bone = Color(0xFFE4E0D5)
    val neck = Color(0xFF2A3146)
    val feather = Color(0xFF7D83A0)
    val wing = Color(0xFFD3CDBF)
    val sun = Color(0xFF964D3B)
    val stand = Color(0xFFB6B0A2)
    val dim = Color(0xFFC5CADC)
    val line = Color(0xFF39426A)
    val skins = listOf(bone, Color(0xFF98A3BD), Color(0xFFCFAE8B), Color(0xFF5F6A86))

    fun of(area: CrewArea): Color =
        when (area) {
            CrewArea.CORE -> bone
            CrewArea.MONEY -> Color(0xFF6BAB98)
            CrewArea.LIFE -> Color(0xFFCF8A70)
            CrewArea.WORK -> Color(0xFFC9A35C)
            CrewArea.PROACTIVE -> Color(0xFF8BACC7)
        }
}

internal enum class Gear { CAP, BACK_CAP, PHONES, MIC, GLASSES, GOGGLES, BERET, HELMET, BEANIE, MONOCLE, SCARF, TIE, STETHOSCOPE, PENCIL, SHADE, BUCKET, BOLT, COLLAR, ZIP, WHISTLE, BAND, HOOD }

/** How one agent looks: whose colours, which skin of the four and what it wears; [head] is one of four face shapes. */
internal data class Look(
    val area: CrewArea,
    val skin: Int,
    val gear: List<Gear>,
    val head: Int,
    /** A coat of its own, for one that belongs to no area. */
    val coat: Color? = null,
)

private val ORDER =
    listOf(
        Triple("arastirmaci", 1, listOf(Gear.MONOCLE, Gear.COLLAR)),
        Triple("yazar", 2, listOf(Gear.PENCIL, Gear.SCARF)),
        Triple("gorselci", 3, listOf(Gear.BERET, Gear.ZIP)),
        Triple("ekranci", 0, listOf(Gear.BOLT, Gear.ZIP)),
        Triple("denetci", 1, listOf(Gear.GLASSES, Gear.TIE)),
        Triple("kanitci", 2, listOf(Gear.HELMET, Gear.ZIP)),
        Triple("gozcu", 2, listOf(Gear.MONOCLE, Gear.ZIP)),
        Triple("yon", 0, listOf(Gear.CAP, Gear.ZIP)),
        Triple("piyasa", 1, listOf(Gear.PHONES, Gear.TIE)),
        Triple("risk", 3, listOf(Gear.HELMET, Gear.COLLAR)),
        Triple("fon", 0, listOf(Gear.GLASSES, Gear.COLLAR)),
        Triple("bilanco", 2, listOf(Gear.SHADE, Gear.TIE)),
        Triple("kayitci", 1, listOf(Gear.PENCIL, Gear.SHADE)),
        Triple("planlayici", 0, listOf(Gear.BEANIE, Gear.ZIP)),
        Triple("iz", 2, listOf(Gear.BUCKET, Gear.SCARF)),
        Triple("denemeci", 3, listOf(Gear.GOGGLES, Gear.ZIP)),
        Triple("olcumcu", 0, listOf(Gear.BAND, Gear.STETHOSCOPE)),
        Triple("hatirlatici", 1, listOf(Gear.BACK_CAP, Gear.ZIP)),
        Triple("koc", 2, listOf(Gear.CAP, Gear.WHISTLE)),
        Triple("gunkuran", 3, listOf(Gear.BERET, Gear.TIE)),
        Triple("spiker", 1, listOf(Gear.PHONES, Gear.MIC, Gear.COLLAR)),
        Triple("gezgin", 0, listOf(Gear.BUCKET, Gear.ZIP)),
        Triple("stratejist", 0, listOf(Gear.GLASSES, Gear.SCARF)),
        Triple("yayinci", 2, listOf(Gear.PHONES, Gear.MIC, Gear.ZIP)),
        Triple("ayiklayici", 1, listOf(Gear.CAP, Gear.TIE)),
        Triple("gelistirici", 3, listOf(Gear.HOOD)),
        Triple("sinayan", 0, listOf(Gear.GOGGLES, Gear.ZIP)),
        Triple("arsivci", 2, listOf(Gear.GLASSES, Gear.TIE)),
        Triple("bagci", 3, listOf(Gear.HOOD)),
        Triple("gececi", 0, listOf(Gear.BEANIE, Gear.SCARF)),
    )

private const val HEADS = 4

internal val LOOKS: Map<String, Look> =
    ORDER.mapIndexed { i, (id, skin, gear) ->
        id to Look(dev.clavent.engine.Crew.byId(id)?.area ?: CrewArea.CORE, skin, gear, i % HEADS)
    }.toMap()

private val LOW = setOf(Gear.COLLAR, Gear.ZIP, Gear.TIE, Gear.STETHOSCOPE, Gear.SCARF, Gear.WHISTLE)

private const val W = 120f
private const val H = 138f

/**
 * One agent of the crew. [awake] draws open eyes, [moving] lets them blink: only for work that is really under way.
 * A decoration beside its name, so a screen reader passes over it.
 */
@Composable
fun AgentFace(
    id: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    awake: Boolean = true,
    moving: Boolean = false,
) {
    val look = LOOKS[id]
    val still = quietMotion()
    val shut by produceState(false, moving, still) {
        while (moving && !still) {
            delay(BLINK_EVERY)
            value = true
            delay(BLINK_FOR)
            value = false
        }
    }
    Canvas(modifier.size(width = size, height = size * (H / W)).aspectRatio(W / H)) {
        val s = this.size.width / W
        scale(s, s, Offset.Zero) { translate(0f, 4f) { if (look == null) clavent() else bust(look, awake && !shut) } }
    }
}

private const val BLINK_EVERY = 3_400L
private const val BLINK_FOR = 140L

/** Animations are switched off on the phone. */
@Composable
internal fun quietMotion(): Boolean {
    val context = LocalContext.current
    return runCatching {
        android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
}

private val parsed = HashMap<String, Path>()

/** Drawn on the main thread only, so a plain map is enough. */
private fun path(d: String): Path = parsed.getOrPut(d) { PathParser().parsePathString(d).toPath() }

private fun DrawScope.fill(
    d: String,
    color: Color,
    alpha: Float = 1f,
) = drawPath(path(d), color, alpha)

private fun DrawScope.line(
    d: String,
    color: Color,
    width: Float,
    round: Boolean = false,
) = drawPath(path(d), color, style = Stroke(width, cap = if (round) StrokeCap.Round else StrokeCap.Butt))

private fun DrawScope.box(
    x: Float,
    y: Float,
    w: Float,
    h: Float,
    r: Float,
    color: Color,
) = drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(r, r))

private fun DrawScope.ring(
    x: Float,
    y: Float,
    w: Float,
    h: Float,
    r: Float,
    color: Color,
    width: Float,
) = drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(r, r), Stroke(width))

internal fun DrawScope.bust(
    look: Look,
    open: Boolean,
    /** One eye narrows: it wants to know something. */
    asking: Boolean = false,
) {
    val coat = look.coat ?: CrewInk.of(look.area)
    val skin = CrewInk.skins[look.skin]
    val hood = Gear.HOOD in look.gear
    fill("M4 134Q4 88 38 82H82Q116 88 116 134Z", coat)
    fill("M82 82Q116 88 116 134H94Q96 100 82 82Z", CrewInk.ink, SHADOW)
    box(48f, 68f, 24f, 18f, 0f, CrewInk.neck)
    look.gear.filter { it in LOW }.forEach { wear(it, coat) }
    if (hood) {
        fill("M17 88Q8 4 60 3Q112 4 103 88Q82 78 60 78Q38 78 17 88Z", coat)
        fill("M27 82Q18 14 60 13Q102 14 93 82Q78 74 60 74Q42 74 27 82Z", CrewInk.ink, HOOD_SHADE)
    }
    box(29f, 18f, 62f, 58f, listOf(25f, 29f, 15f, 27f)[look.head], skin)
    fill("M74 20Q91 24 91 44V52Q91 72 74 75.5Q84 62 84 47Q84 32 74 20Z", CrewInk.ink, CHEEK)
    if (!hood) {
        box(24f, 41f, 8f, 19f, 4f, skin)
        box(88f, 41f, 8f, 19f, 4f, skin)
    }
    box(35f, 36f, 50f, 28f, if (look.head == 2) 7f else 14f, CrewInk.ink)
    eyes(look.head, open, asking)
    look.gear.filter { it !in LOW }.forEach { wear(it, coat) }
}

private const val SHADOW = 0.2f
private const val HOOD_SHADE = 0.38f
private const val CHEEK = 0.16f

private fun DrawScope.eyes(
    head: Int,
    open: Boolean,
    asking: Boolean,
) {
    val c = CrewInk.eye
    if (!open) {
        line("M45 52H55M65 52H75", c.copy(alpha = 0.7f), 4f, round = true)
        return
    }
    when (head) {
        0 -> {
            if (asking) box(47.5f, 46f, 6f, 8f, 3f, c) else box(47.5f, 42.5f, 6f, 15f, 3f, c)
            box(66.5f, 42.5f, 6f, 15f, 3f, c)
        }
        1 -> {
            drawCircle(c, 5.5f, Offset(50f, 50f))
            drawCircle(c, 5.5f, Offset(70f, 50f))
        }
        2 -> box(43f, 47f, 34f, 6f, 3f, c)
        else -> {
            box(43f, 47f, 12f, 6f, 3f, c)
            box(65f, 47f, 12f, 6f, 3f, c)
        }
    }
}

/** What an agent wears says what it does. */
@Suppress("CyclomaticComplexMethod")
private fun DrawScope.wear(
    gear: Gear,
    coat: Color,
) {
    val ink = CrewInk.ink
    val bone = CrewInk.bone
    val eye = CrewInk.eye
    when (gear) {
        Gear.CAP -> {
            fill("M29 41Q28 12 60 12Q92 12 91 41Z", coat)
            fill("M29 36H88Q106 36 109 45H29Z", ink)
        }
        Gear.BACK_CAP -> {
            fill("M29 41Q28 12 60 12Q92 12 91 41Z", coat)
            fill("M8 45Q12 35 32 36V45Z", ink)
        }
        Gear.PHONES -> {
            line("M27 46Q26 9 60 9Q94 9 93 46", ink, 7f)
            box(17f, 38f, 15f, 28f, 7.5f, coat)
            box(88f, 38f, 15f, 28f, 7.5f, coat)
        }
        Gear.MIC -> {
            line("M24 62Q26 78 45 76", ink, 4f)
            drawCircle(eye, 5f, Offset(47f, 75.5f))
        }
        Gear.GLASSES -> {
            ring(33f, 35f, 26f, 29f, 11f, bone, 4f)
            ring(61f, 35f, 26f, 29f, 11f, bone, 4f)
        }
        Gear.GOGGLES -> {
            line("M29 32H91", ink, 9f)
            box(38f, 15f, 44f, 21f, 10f, coat)
            ring(38f, 15f, 44f, 21f, 10f, ink, 4f)
            line("M47 29L55 20", Color.White, 3.5f, round = true)
        }
        Gear.BERET -> {
            fill("M24 31Q20 7 56 8Q98 9 100 25Q100 35 60 33Z", coat)
            line("M60 9L64 2", coat, 5f, round = true)
        }
        Gear.HELMET -> {
            fill("M25 44Q24 10 60 10Q96 10 95 44Z", coat)
            fill("M53 11H67V44H53Z", bone)
            fill("M20 41H100V48H20Z", ink)
        }
        Gear.BEANIE -> {
            fill("M29 36Q28 6 60 6Q92 6 91 36Z", coat)
            box(26f, 27f, 68f, 13f, 6.5f, bone)
        }
        Gear.MONOCLE -> {
            drawCircle(eye, 14f, Offset(69f, 50f), style = Stroke(4.5f))
            line("M80 60Q92 70 88 92", eye, 2.5f)
        }
        Gear.SCARF -> {
            fill("M32 74H88Q92 90 60 91Q28 92 32 74Z", eye)
            fill("M72 86L84 118L68 116L64 88Z", eye)
        }
        Gear.TIE -> {
            fill("M46 80L60 92L74 80L78 84L62 100H58L42 84Z", bone)
            fill("M55 93H65L68 122L60 131L52 122Z", ink)
        }
        Gear.STETHOSCOPE -> {
            line("M40 82Q36 112 56 113Q76 114 74 100V82", bone, 4.5f)
            drawCircle(bone, 7f, Offset(74f, 104f))
        }
        Gear.PENCIL -> {
            line("M84 34L106 20", eye, 7f)
            line("M106 20L113 15.5", bone, 5f)
        }
        Gear.SHADE -> fill("M27 34H93L103 46H17Z", coat)
        Gear.BUCKET -> {
            fill("M36 12H84L92 36H28Z", coat)
            fill("M16 42L28 32H92L104 42Z", coat)
            line("M29 32H91", ink, 4f)
        }
        Gear.BOLT -> fill("M64 -2L42 24H57L52 40L78 14H62Z", eye)
        Gear.COLLAR -> fill("M42 78L60 100L78 78L88 84L70 114L60 100L50 114L32 84Z", ink)
        Gear.ZIP -> line("M60 86V132", ink, 4f)
        Gear.WHISTLE -> {
            line("M44 80L60 106L76 80", bone, 3.5f)
            box(52f, 104f, 18f, 11f, 5.5f, bone)
        }
        Gear.BAND -> line("M29 34H91", coat, 10f)
        Gear.HOOD -> Unit
    }
}

/** Clavent itself, for a line that is nobody else's: the winged telephone, small. */
private fun DrawScope.clavent() {
    scale(CLAVENT, CLAVENT, Offset(60f, 66f)) {
        translate(-40f, 6f) {
            wings(27f, -41f, 173f, -41f, WING, CrewInk.wing)
            box(42f, 38f, 116f, 84f, 40f, CrewInk.wing)
            box(52f, 48f, 96f, 64f, 31f, CrewInk.ink)
            box(76f, 61f, 12f, 38f, 6f, CrewInk.eye)
            box(112f, 61f, 12f, 38f, 6f, CrewInk.eye)
        }
    }
}

private const val CLAVENT = 0.7f
private const val WING = 0.46f

private const val WING_SHAPE = "M130 190C96 176 40 150 4 78C0 116 4 140 14 160C6 158 -2 154 -10 148C-8 182 4 206 22 222C14 222 6 220 -2 216C4 250 26 276 60 290Z"
private const val WING_FEATHERS = "M110 206C84 196 54 180 32 152M96 236C74 230 52 220 36 204M80 262C64 258 48 252 36 242"

/** The two wings, the second one mirrored. */
internal fun DrawScope.wings(
    leftX: Float,
    leftY: Float,
    rightX: Float,
    rightY: Float,
    by: Float,
    color: Color,
) {
    translate(leftX, leftY) { scale(by, by, Offset.Zero) { fill(WING_SHAPE, color) } }
    translate(rightX, rightY) { scale(-by, by, Offset.Zero) { fill(WING_SHAPE, color) } }
}

internal fun DrawScope.feathers(
    x: Float,
    y: Float,
    by: Float,
    mirrored: Boolean,
) = translate(x, y) { scale(if (mirrored) -by else by, by, Offset.Zero) { line(WING_FEATHERS, CrewInk.feather, 7f, round = true) } }

/** The smallest a face is still told apart. */
val FACE_ROW = 44.dp
