package dev.clavent.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.clavent.R
import dev.clavent.quick.BubbleMood
import dev.clavent.quick.ClaventMascotView
import dev.clavent.ui.home.AreaHue
import dev.clavent.ui.home.hueColor
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpColors
import dev.clavent.ui.theme.LivePalette
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/** An app in the universe: its logo, the light it gives off, and what it would be asked. */
internal class UniverseApp(
    val id: String,
    val name: String,
    val ask: String,
    /** What kind of app it is, in one emoji: it pops out when the light lands. */
    val emoji: String,
    val icon: ImageBitmap?,
    /** The logo's own colour; null: the app's accent. */
    val light: Color?,
)

/** An area of Clavent on the ring around its face. */
internal class UniverseArea(
    val key: String,
    val name: String,
    val icon: ImageVector,
    val hue: AreaHue,
)

internal class UniverseUi(
    val apps: List<UniverseApp>,
    val areas: List<UniverseArea>,
    /** The app Clavent looks at; -1: none. */
    val lit: Int,
    val typing: Boolean,
    val mood: BubbleMood,
    /** A question waits on the day page. */
    val asks: Boolean,
    /** No motion: the system's animations are off. */
    val still: Boolean,
    /** Nobody has touched the page for a while: the picture stays as it is until somebody does. */
    val rests: Boolean = false,
)

internal class UniverseActs(
    val today: () -> Unit = {},
    val area: (String) -> Unit = {},
    val app: (Int) -> Unit = {},
)

/** How much of the universe a map of this size carries (dp). */
internal object UniverseSize {
    const val MOST = 16
    private const val FULL_HEIGHT = 440f
    private const val SMALL_HEIGHT = 300f

    fun ring(height: Float): Boolean = height >= FULL_HEIGHT

    fun apps(height: Float): Int =
        when {
            height >= FULL_HEIGHT -> MOST
            height >= SMALL_HEIGHT -> 10
            else -> 6
        }

    /** The apps shown, by their place in the whole list; the lit one always has a place. */
    fun shown(
        count: Int,
        most: Int,
        lit: Int,
    ): List<Int> = if (lit in most until count) (0 until most - 1).toList() + lit else (0 until minOf(count, most)).toList()
}

/** The motion as plain functions of time in ms, so that it can be checked without a screen. */
internal object UniverseMotion {
    const val FLY_MS = 620f
    const val HOP_MS = 460f
    const val BIRTH_MS = 1500L

    /** The pause before the next frame: about 60 a second while a light flies, about 15 while things only drift, less than a pixel a step. */
    fun pause(busy: Boolean): Long = if (busy) 8L else 58L

    private const val STAGGER_MS = 42f
    private const val GROW_MS = 640f
    private const val BACK = 1.4f

    /** 0..1: how far the light Clavent throws has come. */
    fun flight(since: Long): Float {
        val t = (since / FLY_MS).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** A star comes out of the middle one after another and overshoots its size a little. */
    fun birth(
        rank: Int,
        since: Long,
    ): Float {
        val t = ((since - rank * STAGGER_MS) / GROW_MS).coerceIn(0f, 1f) - 1f
        return 1f + (BACK + 1f) * t * t * t + BACK * t * t
    }

    /** The jump of the app the light reaches: up and down once. */
    fun hop(since: Long): Float {
        val t = (since - FLY_MS) / HOP_MS
        return if (t <= 0f || t >= 1f) 0f else sin(t * PI).toFloat()
    }

    /** A point of the bow between [from] and [to]. */
    fun bow(
        from: Offset,
        to: Offset,
        t: Float,
    ): Offset {
        val d = to - from
        return from + d * t + Offset(-d.y, d.x) * (BOW * 4f * t * (1f - t))
    }

    private const val BOW = 0.16f
}

private class Star {
    var x = 0f
    var y = 0f
    var heat = 0f
    var placed = false
}

/** The one clock of the picture. Only the draw and layer phases read [now], so a frame recomposes nothing. */
private class UniverseClock(val still: Boolean) {
    var now by mutableLongStateOf(0L)
    var born = -1L
    var litAt = -1L
    var lit = -1

    val stars = HashMap<Int, Star>()

    fun sinceBirth() = if (still) UniverseMotion.BIRTH_MS else now - born

    fun sinceLit() = if (still) LONG_AGO else now - litAt

    fun turnTo(app: Int) {
        if (app == lit) return
        lit = app
        litAt = now
    }

    fun step(
        at: Long,
        targets: Map<Int, Offset>,
        middle: Offset,
    ) {
        if (born < 0) {
            born = at
            litAt = at
        }
        val dt = (at - now).coerceIn(0L, MOST_STEP_MS)
        val reached = still || at - litAt >= UniverseMotion.FLY_MS
        targets.forEach { (i, to) ->
            val s = stars.getOrPut(i) { Star() }
            val share = if (still) 1f else 1f - exp(-dt / MOVE_MS)
            if (!s.placed) {
                s.x = if (at - born < UniverseMotion.BIRTH_MS) to.x else middle.x
                s.y = if (at - born < UniverseMotion.BIRTH_MS) to.y else middle.y
                s.placed = true
            }
            s.x += (to.x - s.x) * share
            s.y += (to.y - s.y) * share
            s.heat += ((if (i == lit && reached) 1f else 0f) - s.heat) * share
        }
        now = at
    }

    /** Something runs that a slow frame rate would show. */
    fun busy(at: Long): Boolean = born < 0 || at - born < UniverseMotion.BIRTH_MS || at - litAt < UniverseMotion.FLY_MS + UniverseMotion.HOP_MS

    /** Where app [i] is drawn: its place, a slow drift, and on the way out of the middle while it is born. */
    fun at(
        i: Int,
        rank: Int,
        middle: Offset,
    ): Offset {
        val s = stars[i] ?: return middle
        if (still) return Offset(s.x, s.y)
        val t = now / 1000.0
        val home = Offset(s.x + (DRIFT * sin(t * 0.55 + i * 1.37)).toFloat(), s.y + (DRIFT * cos(t * 0.43 + i * 1.9)).toFloat())
        return middle + (home - middle) * UniverseMotion.birth(rank, sinceBirth())
    }

    private companion object {
        const val LONG_AGO = 1_000_000L
        const val MOST_STEP_MS = 80L
        const val MOVE_MS = 150f
        const val DRIFT = 4.5f
    }
}

private val RING = 92.dp
private val FACE = 108.dp
private val AREA = 40.dp
private val APP_BOX = 60.dp

/** The logos of the apps used most are the largest. */
private fun logo(rank: Int) =
    when {
        rank < 4 -> 50.dp
        rank < 10 -> 44.dp
        else -> 38.dp
    }

/**
 * Clavent's universe (ADR-0122): its face in the middle, its areas on the ring around it, the phone's apps further out.
 * The face looks at one app after another and throws it a light; a tap on the face opens the day.
 */
@Composable
internal fun Universe(
    ui: UniverseUi,
    acts: UniverseActs,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val width = maxWidth.value
        val height = maxHeight.value
        val ring = ui.areas.isNotEmpty() && UniverseSize.ring(height)
        val shown = UniverseSize.shown(ui.apps.size, UniverseSize.apps(height), ui.lit)
        val middle = Offset(width / 2, height / 2)
        val places = remember(ring, ui.areas.size) { if (ring) UniverseLayout.ring(ui.areas.size, RING.value) else emptyList() }
        val targets =
            remember(width, height, shown, places) {
                val points = UniverseLayout.compute(width, height, shown.size, places).points
                // The first apps stand nearest: the layout already hands its places out from the middle.
                shown.indices.associate { shown[it] to Offset(points[it].x, points[it].y) }
            }
        val over =
            remember(targets, places, ui.apps) {
                val rooms = places.flatMap { UniverseLayout.areaBlocks(UniverseLayout.Point(middle.x + it.x, middle.y + it.y)) }
                targets.mapValues { (i, at) ->
                    val others = targets.filterKeys { it != i }.values.map { UniverseLayout.appBlock(UniverseLayout.Point(it.x, it.y)) }
                    UniverseLayout.nameOver(UniverseLayout.Point(at.x, at.y), ui.apps[i].name.length, others + rooms, width, height)
                }
            }
        val clock = remember(ui.still) { UniverseClock(ui.still) }
        Beat(clock, targets, middle, ui.lit, ui.rests)
        val c = Cp.colors
        val dust = remember { UniverseLayout.dust() }
        val soft = remember { softDisc() }
        val lights = remember(ui.apps, c) { ui.apps.map { Glow(soft, it.light ?: c.accent) } }
        val accent = remember(c) { Glow(soft, c.accent) }
        val mint = remember { Glow(soft, LivePalette.mint) }
        Box(
            Modifier.matchParentSize().drawBehind {
                clock.now
                sky(clock, c, dust, accent, mint)
                if (ring) orbit(clock, c, middle * density)
                aura(clock, c, middle * density, accent)
                shown.forEachIndexed { rank, i -> glow(clock, clock.at(i, rank, middle) * density, lights[i], clock.stars[i]?.heat ?: 0f, c.isDark) }
                val rank = shown.indexOf(ui.lit)
                if (rank >= 0) thrown(clock, middle * density, clock.at(ui.lit, rank, middle) * density, lights[ui.lit].colour)
            },
        )
        shown.forEachIndexed { rank, i ->
            key(ui.apps[i].id) {
                App(ui.apps[i], rank, i == ui.lit, clock, { clock.stars[i]?.heat ?: 0f }, { clock.at(i, rank, middle) }, over[i] == true, width, ui.typing) { acts.app(i) }
            }
        }
        if (ring) {
            ui.areas.forEachIndexed { i, area ->
                Area(area, clock, Modifier.align(Alignment.Center).offset(places[i].x.dp, places[i].y.dp)) { acts.area(area.key) }
            }
        }
        val look = targets[ui.lit]?.let { it - middle }
        Face(ui, look, clock, Modifier.align(Alignment.Center), acts.today)
    }
}

/** Runs the clock while the page is in front; calm stretches are drawn slower and a resting page not at all. */
@Composable
private fun Beat(
    clock: UniverseClock,
    targets: Map<Int, Offset>,
    middle: Offset,
    lit: Int,
    rests: Boolean,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // A still picture stands complete at once; it waits for no frame.
    if (clock.still) {
        DisposableEffect(clock, targets, lit) {
            clock.turnTo(lit)
            clock.step(clock.now + 1, targets, middle)
            onDispose {}
        }
        return
    }
    LaunchedEffect(clock, targets, lit, rests, lifecycle) {
        clock.turnTo(lit)
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (!rests || clock.busy(clock.now)) {
                withFrameNanos { ns -> clock.step(ns / 1_000_000, targets, middle) }
                // Waiting here and not in the frame: a frame that only looks at the clock still wakes the whole page.
                delay(UniverseMotion.pause(clock.busy(clock.now)))
            }
        }
    }
}

@Composable
private fun App(
    app: UniverseApp,
    rank: Int,
    lit: Boolean,
    clock: UniverseClock,
    heat: () -> Float,
    at: () -> Offset,
    /** Its name stands over it, where it covers less, and the emoji under it. */
    over: Boolean,
    width: Float,
    typing: Boolean,
    onClick: () -> Unit,
) {
    val words = stringResource(R.string.atlas_node_description, app.name, app.ask)
    Box(
        Modifier.zIndex(if (lit) 1f else 0f).size(APP_BOX)
            .graphicsLayer {
                clock.now
                val p = at() * density
                translationX = p.x - size.width / 2
                translationY = p.y - size.height / 2 - (if (lit) UniverseMotion.hop(clock.sinceLit()) * 9f * density else 0f)
                val grown = UniverseMotion.birth(rank, clock.sinceBirth()).coerceAtLeast(0f) * (1f + 0.16f * heat())
                scaleX = grown
                scaleY = grown
                alpha = if (typing && !lit) 0.35f else 1f
            }
            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = words
                selected = lit
            },
        contentAlignment = Alignment.Center,
    ) {
        val icon = app.icon
        if (icon != null) {
            Image(icon, null, Modifier.size(logo(rank)))
        } else {
            Box(Modifier.size(logo(rank)).background(Cp.colors.accentSoft, CircleShape), Alignment.Center) {
                Text(app.name.take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = Cp.colors.accentText)
            }
        }
        if (lit) {
            Text(
                app.name,
                Modifier.align(if (over) Alignment.TopCenter else Alignment.BottomCenter).offset(y = if (over) (-15).dp else 15.dp)
                    .wrapContentSize(unbounded = true).graphicsLayer {
                        clock.now
                        alpha = heat()
                        // A long name beside the edge moves in rather than being cut.
                        val x = at().x * density
                        val half = size.width / 2 + Space.md.toPx()
                        translationX = maxOf(half - x, 0f) - maxOf(x + half - width * density, 0f)
                    }
                    .background(Cp.colors.bgLayer2, CircleShape).padding(horizontal = Space.sm, vertical = 1.dp),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = Cp.colors.labelPrimary,
                maxLines = 1,
            )
            Text(
                app.emoji,
                Modifier.align(if (over) Alignment.BottomEnd else Alignment.TopEnd).offset(6.dp, if (over) 8.dp else (-8).dp).clearAndSetSemantics {}.graphicsLayer {
                    clock.now
                    val up = heat()
                    val swing = if (clock.still) 0f else sin(clock.now / 260.0).toFloat()
                    scaleX = up
                    scaleY = up
                    rotationZ = 9f * swing
                    translationY = (14f * (1f - up) - 2f * swing) * density
                },
                color = Cp.colors.labelPrimary,
                fontSize = 20.sp,
            )
        }
    }
}

@Composable
private fun Area(
    area: UniverseArea,
    clock: UniverseClock,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val c = Cp.colors
    Box(
        modifier.size(AREA + Space.sm)
            .graphicsLayer {
                clock.now
                val grown = UniverseMotion.birth(0, clock.sinceBirth()).coerceAtLeast(0f)
                scaleX = grown
                scaleY = grown
            }
            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(AREA).background(c.bgLayer2, CircleShape).border(1.dp, c.borderStrong, CircleShape), Alignment.Center) {
            Icon(area.icon, null, Modifier.size(20.dp), tint = hueColor(area.hue))
        }
        Text(
            area.name,
            Modifier.align(Alignment.BottomCenter).offset(y = 11.dp).wrapContentSize(unbounded = true),
            style = MaterialTheme.typography.labelSmall,
            color = c.labelSecondary,
            maxLines = 1,
        )
    }
}

/** The balloon's own face, looking at the lit app, with the way into the day under it. */
@Composable
private fun Face(
    ui: UniverseUi,
    look: Offset?,
    clock: UniverseClock,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val c = Cp.colors
    val open = stringResource(R.string.universe_open_day)
    val context = LocalContext.current
    // Drawn in the picture's own frame: as a view of its own it asked for a second frame each time.
    val face = remember(context) { ClaventMascotView(context) }
    val far = look?.getDistance() ?: 0f
    face.mood = ui.mood
    face.lookAt(if (far > 0f) look!!.x / far else 0f, if (far > 0f) look!!.y / far else 0f)
    Box(
        modifier.zIndex(2f).tourSpot(AppTour.Stop.TODAY).size(FACE).graphicsLayer {
            clock.now
            translationY = if (clock.still) 0f else sin(clock.now / 1500.0).toFloat() * 2.5f * density
        }.clip(CircleShape).clickable(onClickLabel = open, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.matchParentSize().drawBehind {
                clock.now
                // Read here, so that a new mood is drawn even while the page rests.
                ui.mood
                drawIntoCanvas { face.paint(it.nativeCanvas, size.minDimension.roundToInt(), clock.still) }
            },
        )
    }
    Box(modifier.zIndex(2f).offset(y = 54.dp)) {
        Text(
            stringResource(R.string.thread_today),
            Modifier.clip(CircleShape).clickable(onClickLabel = open, role = Role.Button, onClick = onClick)
                .background(c.accentSoft).padding(horizontal = Space.md, vertical = 2.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = c.accentText,
        )
        if (ui.asks) Box(Modifier.align(Alignment.TopEnd).size(9.dp).background(c.warn, CircleShape))
    }
}

/** A light of one colour: one soft white disc, tinted. A gradient of its own for every light and frame cost most of the page. */
private class Glow(
    val disc: ImageBitmap,
    val colour: Color,
) {
    val tint = ColorFilter.tint(colour)
}

private const val DISC_PX = 128

private fun softDisc(): ImageBitmap {
    val image = ImageBitmap(DISC_PX, DISC_PX)
    val r = DISC_PX / 2f
    val middle = Offset(r, r)
    Canvas(image).drawCircle(middle, r, Paint().apply { shader = RadialGradientShader(middle, r, listOf(Color.White, Color.Transparent)) })
    return image
}

private fun DrawScope.light(
    glow: Glow,
    at: Offset,
    r: Float,
    alpha: Float,
) {
    val side = (2 * r).roundToInt()
    // Moved by the canvas, not by whole pixels: a slow drift must not tremble.
    translate(at.x - r, at.y - r) { drawImage(glow.disc, dstSize = IntSize(side, side), alpha = alpha, colorFilter = glow.tint) }
}

/** Two slow clouds of light and the dust between the stars. The clouds end before the picture does, so it has no edge. */
private fun DrawScope.sky(
    clock: UniverseClock,
    c: CpColors,
    dust: List<UniverseLayout.Dust>,
    accent: Glow,
    mint: Glow,
) {
    val t = if (clock.still) 0.0 else clock.now / 1000.0
    val reach = minOf(size.width * 0.62f, size.height * 0.34f)

    fun cloud(
        x: Double,
        y: Double,
        glow: Glow,
        alpha: Float,
    ) = light(glow, Offset((size.width * x).toFloat(), (size.height * y).toFloat()), reach, alpha)
    cloud(0.24 + 0.05 * sin(t / 9), 0.36 + 0.02 * cos(t / 7), accent, if (c.isDark) 0.22f else 0.14f)
    cloud(0.78 + 0.05 * cos(t / 11), 0.64 + 0.02 * sin(t / 8), mint, if (c.isDark) 0.10f else 0.16f)
    dust.forEach {
        val shine = if (clock.still) 0.4f else 0.25f + 0.45f * (0.5f + 0.5f * sin(t * 1.1 + it.phase).toFloat())
        drawCircle(c.labelTertiary, it.r * density, Offset(it.x * size.width, it.y * size.height), alpha = shine)
    }
}

/** The ring the areas stand on, with a light that goes round it. */
private fun DrawScope.orbit(
    clock: UniverseClock,
    c: CpColors,
    middle: Offset,
) {
    val r = RING.toPx() * UniverseMotion.birth(0, clock.sinceBirth()).coerceAtLeast(0f)
    drawCircle(c.borderStrong, r, middle, alpha = 0.7f, style = Stroke(1.dp.toPx()))
    if (clock.still) return
    val head = clock.now / 9000.0 * 2 * PI
    repeat(TAIL) { i ->
        val a = head - i * 0.035
        val fade = 1f - i / TAIL.toFloat()
        drawCircle(LivePalette.mint, (0.6f + 1.4f * fade).dp.toPx(), middle + Offset(cos(a).toFloat(), sin(a).toFloat()) * r, alpha = fade * fade)
    }
}

private fun DrawScope.aura(
    clock: UniverseClock,
    c: CpColors,
    middle: Offset,
    accent: Glow,
) {
    val breath = if (clock.still) 0f else sin(clock.now / 1500.0).toFloat()
    val r = (74f + 5f * breath).dp.toPx()
    light(accent, middle, r, if (c.isDark) 0.5f else 0.3f)
}

/** The light a logo gives off, stronger on the app Clavent looks at. */
private fun DrawScope.glow(
    clock: UniverseClock,
    at: Offset,
    light: Glow,
    heat: Float,
    dark: Boolean,
) {
    val r = (40f + 14f * heat).dp.toPx()
    val born = (clock.sinceBirth() / UniverseMotion.BIRTH_MS.toFloat()).coerceIn(0f, 1f)
    val alpha = ((if (dark) 0.30f else 0.20f) + 0.30f * heat) * born
    light(light, at, r, alpha)
}

/** The light on its way from the face to the app, the thread it leaves, and the ring where it lands. */
private fun DrawScope.thrown(
    clock: UniverseClock,
    from: Offset,
    to: Offset,
    colour: Color,
) {
    val since = clock.sinceLit()
    val head = UniverseMotion.flight(since)
    val d = to - from
    val far = d.getDistance()
    if (far <= 0f) return
    val start = from + d * (FACE.toPx() * 0.42f / far).coerceAtMost(1f)
    val end = to - d * (26.dp.toPx() / far).coerceAtMost(1f)
    val steps = 26
    repeat(steps) { i ->
        val t = i / steps.toFloat()
        if (t <= head) drawCircle(colour, 1.1.dp.toPx(), UniverseMotion.bow(start, end, t), alpha = 0.25f + 0.4f * t)
    }
    if (clock.still) return
    if (head < 1f) {
        repeat(TAIL) { i ->
            val t = head - i * 0.022f
            val fade = 1f - i / TAIL.toFloat()
            if (t >= 0f) drawCircle(LivePalette.mint, (1f + 2.6f * fade).dp.toPx(), UniverseMotion.bow(start, end, t), alpha = fade)
        }
    }
    val wave = (since - UniverseMotion.FLY_MS) / 700f
    if (wave in 0f..1f) drawCircle(LivePalette.mint, (28f + 24f * wave).dp.toPx(), to, alpha = (1f - wave) * 0.8f, style = Stroke(1.6.dp.toPx()))
}

private const val TAIL = 12
