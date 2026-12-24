package dev.clavent.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.clavent.R
import kotlin.math.max

/** One node of the Mikrokosmos map: a real installed app (or a letter when it has no icon). */
data class MikrokosmosNode(val label: String, val example: String, val icon: ImageBitmap?)

private const val EASE_X1 = 0.2f
private const val EASE_X2 = 0.01f
internal val MIKROKOSMOS_EASING = CubicBezierEasing(EASE_X1, 0f, EASE_X2, 1f)

// Design tokens (COMPOSE-SPEC §9), as hex constants so usages stay literal-free.
internal const val TOK_NIGHT_HEX = 0xFF0F0E16L
internal const val TOK_BG_MID_HEX = 0xFF100E1CL
internal const val TOK_BG_CORE_HEX = 0xFF161328L
internal const val TOK_VIOLET_HEX = 0xFFA78BFAL
internal const val TOK_VIOLET_DEEP_HEX = 0xFF5B21B6L
internal const val TOK_AMBER_HEX = 0xFFF59E0BL
internal const val TOK_INK_HEX = 0xFFF3F1FFL
internal const val TOK_HOT_EDGE_HEX = 0xC7C4B5FDL
internal const val TOK_NORMAL_EDGE_HEX = 0x338B74DCL
internal const val TOK_LABEL_BG_HEX = 0xE00D0B18L
internal const val TOK_LABEL_BORDER_HEX = 0x8CA78BFAL
internal const val TOK_ORB_DARK_HEX = 0xE01E1B30L
internal const val TOK_ORB_LIGHT_HEX = 0x29FFFFFFL
internal const val TOK_LIT_A_HEX = 0xFF8B5CF6L
internal const val TOK_WORK_A_HEX = 0xFF7C5CD6L
internal const val TOK_WORK_B_HEX = 0xFF3B1678L
internal const val TOK_DUST_HEX = 0xFFDCD2FFL
internal val TOK_NIGHT = Color(TOK_NIGHT_HEX)
internal val TOK_BG_MID = Color(TOK_BG_MID_HEX)
internal val TOK_BG_CORE = Color(TOK_BG_CORE_HEX)
internal val TOK_VIOLET = Color(TOK_VIOLET_HEX)
internal val TOK_VIOLET_DEEP = Color(TOK_VIOLET_DEEP_HEX)
internal val TOK_AMBER = Color(TOK_AMBER_HEX)
internal val TOK_INK = Color(TOK_INK_HEX)
internal val TOK_HOT_EDGE = Color(TOK_HOT_EDGE_HEX)
internal val TOK_NORMAL_EDGE = Color(TOK_NORMAL_EDGE_HEX)
internal val TOK_LABEL_BG = Color(TOK_LABEL_BG_HEX)
internal val TOK_LABEL_BORDER = Color(TOK_LABEL_BORDER_HEX)
internal val TOK_ORB_DARK = Color(TOK_ORB_DARK_HEX)
internal val TOK_ORB_LIGHT = Color(TOK_ORB_LIGHT_HEX)
internal val TOK_LIT_A = Color(TOK_LIT_A_HEX)
internal val TOK_WORK_A = Color(TOK_WORK_A_HEX)
internal val TOK_WORK_B = Color(TOK_WORK_B_HEX)
internal val TOK_DUST = Color(TOK_DUST_HEX)

// Shared draw constants (COMPOSE-SPEC §5/§9 values; dp unless noted).
internal const val BORDER_ALPHA = 0.45f
internal const val EDGE_HOT_W_DP = 1.6f
internal const val EDGE_ALPHA_HOT = 0.78f
internal const val EDGE_ALPHA_NORMAL = 0.20f
internal const val DUST_ALPHA_FROZEN = 0.32f
internal const val DUST_ALPHA_BASE = 0.22f
internal const val DUST_ALPHA_SPAN = 0.28f
internal const val DUST_TWINKLE_FREQ = 0.0005f
internal const val PACKET_SMALL_DP = 13f
internal const val PACKET_BIG_DP = 22f
internal const val ORB_BORDER_DP = 1.5f
internal const val SHADOW_DY_DP = 4f
internal const val SHADOW_RADIUS_FACTOR = 1.3f
internal const val GLOW_OFFSET_DP = 2.5f
internal const val GLOW_WIDTH_DP = 5f
internal const val RING_INSET_DP = 6f
internal const val RING_MIN_SCALE = 0.72f
internal const val RING_SPAN_SCALE = 0.83f
internal const val RING_ALPHA = 0.9f
internal const val RING_WAITING_ALPHA = 0.6f
internal const val RING_WAITING_PHASE = 0.35f
internal const val RING_WIDTH_DP = 1.5f
internal const val RING_PERIOD_MS = 1700f
internal const val RING_DELAY_MS = 850f
internal const val LABEL_OFF_DP = 30f
internal const val LABEL_PAD_X_DP = 18f
internal const val LABEL_PAD_Y_DP = 6f
internal const val LABEL_ALPHA_CUT = 0.01f
internal const val LABEL_FONT_SP = 10f
internal const val CORE_RING_DP = 53f
internal const val CORE_DIAMETER_DP = 74f
internal const val CORE_BORDER_DP = 2f
internal const val CORE_BORDER_ALPHA = 0.8f
internal const val CORE_PERIOD_IDLE_MS = 3600f
internal const val CORE_PERIOD_WORKING_MS = 1600f
internal const val CORE_RING_DELAY_MS = 1800f
internal const val PULSE_MIN_SCALE = 0.82f
internal const val PULSE_SPAN_SCALE = 0.30f
internal const val PULSE_MIN_ALPHA = 0.15f
internal const val PULSE_SPAN_ALPHA = 0.60f
internal const val PULSE_FROZEN_SCALE = 0.97f
internal const val PULSE_FROZEN_ALPHA = 0.45f
internal const val WING_PERIOD_MS = 8400f
internal const val WING_MIN = 0.70f
internal const val WING_SPAN = 0.18f
internal const val WING_CALM = 0.88f
internal const val WORD_TOP_DP = 46f
internal const val WORD_SHADOW_DY_DP = 2f
internal const val WORD_FONT_SP = 14f
internal const val ICON_INSET_DP = 8f
internal const val LETTER_FRACTION = 0.44f
internal const val INTRO_SCALE_BASE = 0.35f
internal const val INTRO_SCALE_SPAN = 0.65f
internal const val BLOOM_SCALE = 0.22f
internal const val HOT_SCALE = 0.10f
internal const val HIT_DP = 48f
private const val FRAME_DT_DEFAULT = 16.7f
private const val FRAME_DT_MAX = 80f
private const val MILLIS_PER_NANO = 1_000_000L
private const val SPRITE_PX = 32
private const val SPRITE_MID_STOP = 0.35f

/** The frame clock: a timestamp state read only in draw, plus the reduced-motion crossfade. */
private class MikrokosmosClock {
    val frameMs = mutableLongStateOf(0L)
    val fade = Animatable(1f)
}

internal class Geom(val layout: MikrokosmosLayout.Result, val k: Float) {
    val cx: Float get() = layout.widthDp / 2 * k
    val cy: Float get() = layout.heightDp / 2 * k

    /** Every edge as one cached path at layout targets (hot edges are redrawn live on top). */
    val edges = MikrokosmosLayout.edges(layout.count)
    val order = layout.norms.indices.sortedBy { layout.norms[it] }
    val normalPath: Path =
        Path().apply {
            for (e in edges) {
                val pa = layout.points.getOrNull(e.first)
                val pb = layout.points.getOrNull(e.second)
                val ax = if (e.first < 0 || pa == null) cx else pa.x * k
                val ay = if (e.first < 0 || pa == null) cy else pa.y * k
                moveTo(ax, ay)
                val bx = if (e.second < 0 || pb == null) cx else pb.x * k
                val by = if (e.second < 0 || pb == null) cy else pb.y * k
                lineTo(bx, by)
            }
        }
}

internal class BgBrushes(val base: Brush, val glowTl: Brush, val glowBr: Brush, val coreGlow: Brush, val core: Brush)

internal class OrbBrushes(
    val normal: List<Brush>,
    val lit: List<Brush>,
    val working: List<Brush>,
    val shadow: List<Brush>,
)

internal class MikrokosmosTexts(
    val letters: Map<Int, TextLayoutResult>,
    val lettersLit: Map<Int, TextLayoutResult>,
    val labels: Map<Int, TextLayoutResult>,
    val wordWhite: TextLayoutResult,
    val wordShadow: TextLayoutResult,
)

internal class MikrokosmosCache(
    val geom: Geom,
    val icons: List<ImageBitmap?>,
    val bg: BgBrushes,
    val orbs: OrbBrushes,
    val texts: MikrokosmosTexts,
) {
    val wing = androidx.compose.ui.graphics.Path()
    val track = androidx.compose.ui.graphics.Path()
    val k: Float get() = geom.k
}

/** Everything the map needs from its caller, bundled to keep the composable signature short. */
data class MikrokosmosInput(
    val nodes: List<MikrokosmosNode>,
    val mode: MikrokosmosMode,
    val primaryIndex: Int,
    val reduceMotion: Boolean,
)

/**
 * The Mikrokosmos map (Tur 3): one Canvas (edges, dust, packets, orbs, core, label) driven by a
 * withFrameNanos loop through a plain holder — no recomposition per frame. 30fps idle, 60fps in
 * transitions, static + 400ms crossfade with reduced motion, paused off-screen (repeatOnLifecycle).
 */
@Composable
fun MikrokosmosMap(
    input: MikrokosmosInput,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val nodes = input.nodes
    val mode = input.mode
    val primaryIndex = input.primaryIndex
    val reduceMotion = input.reduceMotion
    if (nodes.isEmpty()) {
        Box(modifier)
        return
    }
    val labels = remember(nodes) { nodes.map { it.label } }
    val holder = remember(labels, reduceMotion) { MikrokosmosHolder(labels, reduceMotion) }
    val clock = remember { MikrokosmosClock() }
    var firstFade by remember { mutableStateOf(true) }
    val currentMode = rememberUpdatedState(mode)
    val currentPrimary = rememberUpdatedState(primaryIndex)
    LaunchedEffect(primaryIndex, mode, reduceMotion) {
        if (!reduceMotion || firstFade) {
            firstFade = false
            clock.fade.snapTo(1f)
        } else {
            clock.fade.snapTo(0f)
            clock.fade.animateTo(
                1f,
                tween(durationMillis = MikrokosmosPolicy.CROSSFADE_MS.toInt(), easing = MIKROKOSMOS_EASING),
            )
        }
    }
    MikrokosmosLoop(holder, clock, currentMode, currentPrimary)
    MikrokosmosSurface(nodes, holder, clock, onPick, modifier)
}

@Composable
private fun MikrokosmosLoop(
    holder: MikrokosmosHolder,
    clock: MikrokosmosClock,
    modeState: State<MikrokosmosMode>,
    primaryState: State<Int>,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    if (!holder.reduceMotion) {
        LaunchedEffect(holder, lifecycleOwner, modeState.value, primaryState.value) {
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var lastDrawMs = 0L
                do {
                    withFrameNanos { frameNs ->
                        val nowMs = frameNs / MILLIS_PER_NANO
                        val changed = holder.pollChange(nowMs, modeState.value, primaryState.value)
                        if (holder.shouldDraw(nowMs, changed, clock.fade.isRunning, lastDrawMs)) {
                            val elapsedMs = (nowMs - lastDrawMs).toFloat()
                            val dt = if (lastDrawMs == 0L) FRAME_DT_DEFAULT else minOf(FRAME_DT_MAX, elapsedMs)
                            holder.advance(MikrokosmosFrame(nowMs, dt, modeState.value, primaryState.value))
                            clock.frameMs.longValue = nowMs
                            lastDrawMs = nowMs
                        }
                    }
                } while (!holder.frozenSettled)
            }
        }
    } else {
        LaunchedEffect(holder, modeState.value, primaryState.value) {
            withFrameNanos { frameNs ->
                val nowMs = frameNs / MILLIS_PER_NANO
                holder.pollChange(nowMs, modeState.value, primaryState.value)
                holder.layout?.let { holder.attachLayout(it) }
                holder.advance(MikrokosmosFrame(nowMs, FRAME_DT_DEFAULT, modeState.value, primaryState.value))
                clock.frameMs.longValue = nowMs
            }
        }
    }
}

@Composable
private fun MikrokosmosSurface(
    nodes: List<MikrokosmosNode>,
    holder: MikrokosmosHolder,
    clock: MikrokosmosClock,
    onPick: (Int) -> Unit,
    modifier: Modifier,
) {
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val measured = remember { mutableStateOf(IntSize.Zero) }
    val sizePx = rememberMapSize(measured)
    val layout =
        remember(sizePx, nodes.size, density) {
            if (sizePx == IntSize.Zero) {
                null
            } else {
                MikrokosmosLayout.compute(
                    with(density) { sizePx.width.toDp().value },
                    with(density) { sizePx.height.toDp().value },
                    nodes.size,
                )
            }
        }
    val coreWord = stringResource(R.string.atlas_core_word)
    val texts =
        remember(layout, nodes, textMeasurer, coreWord) {
            MikrokosmosTexts(
                letters = measureLetters(layout, nodes, textMeasurer, lit = false),
                lettersLit = measureLetters(layout, nodes, textMeasurer, lit = true),
                labels = measureLabels(layout, nodes, textMeasurer),
                wordWhite = measureWord(textMeasurer, TOK_INK, coreWord),
                wordShadow = measureWord(textMeasurer, TOK_NIGHT.copy(alpha = WORD_SHADOW_ALPHA), coreWord),
            )
        }
    Box(modifier.onSizeChanged { measured.value = it }) {
        if (layout != null) {
            Canvas(
                Modifier
                    .matchParentSize()
                    .clipToBounds()
                    .clearAndSetSemantics {}
                    .drawWithCache {
                        holder.attachLayout(layout)
                        val cache = buildCache(layout, density.density, nodes.map { it.icon }, texts)
                        onDrawBehind {
                            drawMikrokosmos(holder, cache, clock.frameMs.longValue, clock.fade.value)
                        }
                    },
            ) {}
            MikrokosmosHitBoxes(nodes, layout, holder, onPick)
            val descFormat = stringResource(R.string.atlas_node_description)

            val fallbackText = nodes.joinToString("\n") { descFormat.format(it.label, it.example) }
            Box(
                Modifier
                    .size(1.dp)
                    .semantics { contentDescription = fallbackText },
            )
        }
    }
}

private const val WORD_SHADOW_ALPHA = 0.95f

@Composable
private fun MikrokosmosHitBoxes(
    nodes: List<MikrokosmosNode>,
    layout: MikrokosmosLayout.Result,
    holder: MikrokosmosHolder,
    onPick: (Int) -> Unit,
) {
    val density = LocalDensity.current
    val hitPx = with(density) { HIT_DP.dp.toPx() }
    val descFormat = stringResource(R.string.atlas_node_description)
    val selectedText = stringResource(R.string.atlas_state_selected)
    val pressSource = remember { MutableInteractionSource() }
    nodes.forEachIndexed { i, node ->
        val target = layout.points[i]
        Box(
            Modifier
                .offset {
                    androidx.compose.ui.unit.IntOffset(
                        (target.x * density.density - hitPx / 2).toInt(),
                        (target.y * density.density - hitPx / 2).toInt(),
                    )
                }.size(HIT_DP.dp)
                .clickable(interactionSource = pressSource, indication = null, role = Role.Button) { onPick(i) }
                .semantics {
                    contentDescription = descFormat.format(node.label, node.example)
                    if (i == holder.primary) {
                        stateDescription = selectedText
                        if (holder.mode != MikrokosmosMode.IDLE) liveRegion = LiveRegionMode.Polite
                    }
                },
        )
    }
}

private fun measureLetters(
    layout: MikrokosmosLayout.Result?,
    nodes: List<MikrokosmosNode>,
    measurer: TextMeasurer,
    lit: Boolean,
): Map<Int, TextLayoutResult> {
    if (layout == null) return emptyMap()
    val color = if (lit) Color.White else TOK_VIOLET
    return nodes.mapIndexed { i, node ->
        val orb = layout.orbDiameters.getOrNull(i) ?: ORB_FALLBACK_DP
        val letter = if (node.icon != null) "" else node.label.take(1).uppercase()
        val style = TextStyle(fontSize = (orb * LETTER_FRACTION).sp, fontWeight = FontWeight.ExtraBold, color = color)
        i to measurer.measure(letter, style = style)
    }.toMap()
}

private fun measureLabels(
    layout: MikrokosmosLayout.Result?,
    nodes: List<MikrokosmosNode>,
    measurer: TextMeasurer,
): Map<Int, TextLayoutResult> {
    if (layout == null) return emptyMap()
    val style = TextStyle(fontSize = LABEL_FONT_SP.sp, fontWeight = FontWeight.Bold, color = Color.White)
    return nodes.mapIndexed { i, node -> i to measurer.measure(node.label, style = style) }.toMap()
}

private fun measureWord(
    measurer: TextMeasurer,
    color: Color,
    word: String,
): TextLayoutResult {
    val style =
        TextStyle(
            fontSize = WORD_FONT_SP.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = WORD_LETTER_SPACING.em,
            color = color,
        )
    return measurer.measure(word, style = style)
}

private const val WORD_LETTER_SPACING = 0.26f

internal const val TOK_SPRITE_HEX = 0xFFEBE4FFL
private const val ORB_FALLBACK_DP = 40f

private fun orbBrushes(
    layout: MikrokosmosLayout.Result,
    k: Float,
    kind: Int,
): List<Brush> =
    layout.orbDiameters.map { d ->
        val r = d / 2 * k
        val centre = Offset(CENTRE_X_FACTOR * r, CENTRE_Y_FACTOR * r)
        val radius = r * GRADIENT_RADIUS_FACTOR
        when (kind) {
            KIND_LIT ->
                Brush.radialGradient(
                    0f to TOK_LIT_A,
                    ORB_LIT_STOP to TOK_VIOLET_DEEP,
                    center = centre,
                    radius = radius,
                )
            KIND_WORKING ->
                Brush.radialGradient(
                    0f to TOK_WORK_A,
                    ORB_WORK_STOP to TOK_WORK_B,
                    center = centre,
                    radius = radius,
                )
            else ->
                Brush.radialGradient(
                    0f to TOK_ORB_LIGHT,
                    ORB_NORMAL_STOP to TOK_ORB_DARK,
                    center = centre,
                    radius = radius,
                )
        }
    }

private const val KIND_LIT = 1
private const val KIND_WORKING = 2
private const val CENTRE_X_FACTOR = -0.32f
private const val CENTRE_Y_FACTOR = -0.44f
private const val GRADIENT_RADIUS_FACTOR = 1.16f
private const val ORB_LIT_STOP = 0.70f
private const val ORB_WORK_STOP = 0.72f
private const val ORB_NORMAL_STOP = 0.58f
private const val GLOW_STOP = 0.62f
private const val BG_MID_STOP = 0.5f
private const val BG_RADIUS_FACTOR = 0.75f
private const val GLOW_TL_X = 0.22f
private const val GLOW_TL_Y = 0.18f
private const val GLOW_TL_R = 0.70f
private const val GLOW_BR_X = 0.82f
private const val GLOW_BR_Y = 0.72f
private const val GLOW_BR_R = 0.65f
private const val GLOW_ALPHA_TL = 0.38f
private const val GLOW_ALPHA_BR = 0.30f
private const val CORE_GLOW_ALPHA = 0.20f
private const val CORE_CENTRE_ALPHA = 0.32f
private const val CORE_OFF_X_DP = 11f
private const val CORE_OFF_Y_DP = 17f
private const val CORE_RADIUS_FACTOR = 1.05f

private fun shadowBrushes(
    layout: MikrokosmosLayout.Result,
    k: Float,
): List<Brush> =
    layout.orbDiameters.map { d ->
        val r = d / 2 * k
        Brush.radialGradient(
            0f to TOK_SHADOW,
            1f to TOK_SHADOW_CLEAR,
            center = Offset(0f, SHADOW_DY_DP * k),
            radius = r * SHADOW_RADIUS_FACTOR,
        )
    }

internal const val TOK_SHADOW_HEX = 0x73000000L
internal const val TOK_SHADOW_CLEAR_HEX = 0x00000000L
internal val TOK_SHADOW = Color(TOK_SHADOW_HEX)
internal val TOK_SHADOW_CLEAR = Color(TOK_SHADOW_CLEAR_HEX)

private fun buildCache(
    layout: MikrokosmosLayout.Result,
    k: Float,
    icons: List<ImageBitmap?>,
    texts: MikrokosmosTexts,
): MikrokosmosCache {
    val wPx = layout.widthDp * k
    val hPx = layout.heightDp * k
    val cx = wPx / 2
    val cy = hPx / 2
    val bg =
        BgBrushes(
            base =
                Brush.radialGradient(
                    0f to TOK_BG_CORE,
                    BG_MID_STOP to TOK_BG_MID,
                    1f to TOK_NIGHT,
                    center = Offset(cx, cy),
                    radius = max(wPx, hPx) * BG_RADIUS_FACTOR,
                ),
            glowTl =
                Brush.radialGradient(
                    0f to TOK_VIOLET_DEEP.copy(alpha = GLOW_ALPHA_TL),
                    GLOW_STOP to TOK_VIOLET_DEEP.copy(alpha = 0f),
                    center = Offset(wPx * GLOW_TL_X, hPx * GLOW_TL_Y),
                    radius = wPx * GLOW_TL_R,
                ),
            glowBr =
                Brush.radialGradient(
                    0f to TOK_VIOLET_DEEP.copy(alpha = GLOW_ALPHA_BR),
                    GLOW_STOP to TOK_VIOLET_DEEP.copy(alpha = 0f),
                    center = Offset(wPx * GLOW_BR_X, hPx * GLOW_BR_Y),
                    radius = wPx * GLOW_BR_R,
                ),
            coreGlow =
                Brush.radialGradient(
                    0f to TOK_VIOLET.copy(alpha = CORE_GLOW_ALPHA),
                    1f to TOK_VIOLET.copy(alpha = 0f),
                    center = Offset(cx, cy),
                    radius = CORE_RING_DP * k,
                ),
            core =
                Brush.radialGradient(
                    0f to TOK_VIOLET.copy(alpha = CORE_CENTRE_ALPHA),
                    GLOW_STOP to TOK_CORE_EDGE,
                    center = Offset(cx - CORE_OFF_X_DP * k, cy - CORE_OFF_Y_DP * k),
                    radius = CORE_DIAMETER_DP / 2 * k * CORE_RADIUS_FACTOR,
                ),
        )
    val orbs =
        OrbBrushes(
            normal = orbBrushes(layout, k, kind = 0),
            lit = orbBrushes(layout, k, kind = KIND_LIT),
            working = orbBrushes(layout, k, kind = KIND_WORKING),
            shadow = shadowBrushes(layout, k),
        )
    return MikrokosmosCache(Geom(layout, k), icons, bg, orbs, texts)
}

internal const val TOK_CORE_EDGE_HEX = 0xF0171326L
internal val TOK_CORE_EDGE = Color(TOK_CORE_EDGE_HEX)
