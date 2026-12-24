package dev.clavent.ui.chat

import android.graphics.Paint
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/** One label-pill draw request: which node, above or below, at what fade. */
private data class LabelReq(val index: Int, val above: Boolean, val alpha: Float)

/** Draws one frame with native saveLayer alpha modulation (per-node opacities and the crossfade). */
private fun DrawScope.withLayerAlpha(
    alpha: Float,
    block: DrawScope.() -> Unit,
) {
    val nc = drawContext.canvas.nativeCanvas
    val paint = Paint().apply { this.alpha = (alpha.coerceIn(0f, 1f) * ALPHA_SCALE).roundToInt() }
    val saved = nc.saveLayer(null, paint)
    try {
        block()
    } finally {
        nc.restoreToCount(saved)
    }
}

private const val ALPHA_SCALE = 255f

internal fun DrawScope.drawMikrokosmos(
    holder: MikrokosmosHolder,
    cache: MikrokosmosCache,
    nowMs: Long,
    fadeAlpha: Float,
) {
    val cx = cache.geom.cx
    val cy = cache.geom.cy
    val posOf: (Int) -> Offset = { index ->
        if (index < 0) Offset(cx, cy) else Offset(holder.x[index] * cache.k, holder.y[index] * cache.k)
    }
    withLayerAlpha(fadeAlpha) {
        drawRect(cache.bg.base, size = size)
        drawRect(cache.bg.glowTl, size = size)
        drawRect(cache.bg.glowBr, size = size)
        drawDust(holder, cache, nowMs)
        drawSelectedRoute(holder, cache, nowMs, posOf)
        val order = cache.geom.order
        for (i in order) if (i != holder.primary) drawNode(i, holder, cache, nowMs)
        drawCore(holder, cache, nowMs)
        if (holder.primary in holder.init.indices) drawNode(holder.primary, holder, cache, nowMs)
        drawFlight(holder, cache, nowMs)
        drawLabels(holder, cache, nowMs)
    }
}

private fun DrawScope.drawDust(
    holder: MikrokosmosHolder,
    cache: MikrokosmosCache,
    nowMs: Long,
) {
    val frozen = holder.reduceMotion || holder.mode == MikrokosmosMode.TYPING || holder.mode == MikrokosmosMode.WAITING
    for (d in holder.dust) {
        val twinkle = abs(sin(nowMs * DUST_TWINKLE_FREQ + d.phase))
        val tw = if (frozen) DUST_ALPHA_FROZEN else DUST_ALPHA_BASE + DUST_ALPHA_SPAN * twinkle
        drawCircle(TOK_DUST.copy(alpha = tw), d.r * cache.k, Offset(d.x * size.width, d.y * size.height))
    }
}

private fun DrawScope.drawSelectedRoute(
    holder: MikrokosmosHolder,
    cache: MikrokosmosCache,
    nowMs: Long,
    posOf: (Int) -> Offset,
) {
    val index = holder.primary
    if (index !in holder.init.indices) return
    val a = posOf(-1)
    val b = posOf(index)
    val d = b - a
    val normal = Offset(-d.y, d.x)
    val control = a + d * 0.5f + normal * 0.58f
    val path = cache.track
    path.reset()
    path.moveTo(a.x, a.y)
    path.quadraticTo(control.x, control.y, b.x, b.y)
    val accent = if (holder.mode == MikrokosmosMode.WAITING) TOK_AMBER else TOK_VIOLET
    val alpha = if (holder.introActive(nowMs)) holder.introProgress(index, nowMs) else 1f
    drawPath(path, accent.copy(alpha = 0.10f * alpha), style = Stroke(6f * cache.k))
    drawPath(path, accent.copy(alpha = 0.62f * alpha), style = Stroke(1.25f * cache.k))
    if (!holder.reduceMotion) {
        repeat(3) { i ->
            val t = ((nowMs % 2100L) / 2100f + i / 3f) % 1f
            val pos = a + d * t + normal * (1.16f * t * (1 - t))
            drawCircle(dev.clavent.ui.theme.LivePalette.mint.copy(alpha = alpha * 0.9f), 1.55f * cache.k, pos)
        }
    }
}

private fun DrawScope.drawNode(
    i: Int,
    holder: MikrokosmosHolder,
    cache: MikrokosmosCache,
    nowMs: Long,
) {
    val k = cache.k
    val hot = i == holder.primary
    val waiting = hot && holder.mode == MikrokosmosMode.WAITING
    val working = hot && holder.mode == MikrokosmosMode.WORKING
    val litStyle = hot && !working
    val introScale =
        if (holder.reduceMotion) 1f else INTRO_SCALE_BASE + INTRO_SCALE_SPAN * holder.introProgress(i, nowMs)
    val sc = introScale * (1f + holder.bloom[i] * BLOOM_SCALE + if (hot) HOT_SCALE else 0f)
    val centreX = holder.x[i] * k
    val centreY = holder.y[i] * k
    val orbR = cache.geom.layout.orbDiameters[i] / 2 * k
    withLayerAlpha(holder.op[i]) {
        drawCircle(
            cache.orbs.shadow[i],
            orbR * SHADOW_RADIUS_FACTOR * sc,
            Offset(centreX, centreY + SHADOW_DY_DP * k * sc),
        )
        if (waiting) {
            drawCircle(
                TOK_AMBER_GLOW,
                (orbR + GLOW_OFFSET_DP * k) * sc,
                Offset(centreX, centreY),
                style = Stroke(GLOW_WIDTH_DP * k * sc),
            )
        }
        drawBloomRings(holder, cache, nowMs, NodeGeom(centreX, centreY, orbR, sc, litStyle, waiting))
        withTransform({
            translate(centreX, centreY)
            scale(sc, sc, Offset.Zero)
        }) {
            val brush =
                when {
                    working -> cache.orbs.working[i]
                    litStyle -> cache.orbs.lit[i]
                    else -> cache.orbs.normal[i]
                }
            drawCircle(brush, orbR, Offset.Zero)
            val border =
                if (waiting) {
                    TOK_AMBER
                } else if (litStyle || working) {
                    TOK_VIOLET
                } else {
                    TOK_VIOLET.copy(alpha = BORDER_ALPHA)
                }
            drawCircle(border, orbR, Offset.Zero, style = Stroke(ORB_BORDER_DP * k))
            drawOrbContent(i, cache, litStyle || working, orbR)
        }
    }
}

internal const val TOK_AMBER_GLOW_HEX = 0x4DF59E0BL
internal val TOK_AMBER_GLOW = Color(TOK_AMBER_GLOW_HEX)

/** One node's draw geometry: centre, orb radius, scale and its style flags. */
private data class NodeGeom(
    val centreX: Float,
    val centreY: Float,
    val orbR: Float,
    val scale: Float,
    val litStyle: Boolean,
    val waiting: Boolean,
)

private fun DrawScope.drawBloomRings(
    holder: MikrokosmosHolder,
    cache: MikrokosmosCache,
    nowMs: Long,
    geom: NodeGeom,
) {
    val k = cache.k

    fun ring(
        alpha: Float,
        scaleF: Float,
        colour: Color,
    ) {
        val radius = (geom.orbR + RING_INSET_DP * k) * scaleF * geom.scale
        drawCircle(
            colour.copy(alpha = alpha),
            radius,
            Offset(geom.centreX, geom.centreY),
            style = Stroke(RING_WIDTH_DP * k),
        )
    }
    if (!geom.litStyle) return
    val colour = if (geom.waiting) TOK_AMBER else TOK_VIOLET
    if (holder.reduceMotion) {
        ring(RING_STATIC_ALPHA, RING_STATIC_SCALE, colour)
        return
    }
    for (delay in listOf(0f, RING_DELAY_MS)) {
        val p =
            if (geom.waiting) {
                RING_WAITING_PHASE
            } else {
                (((nowMs - delay) % RING_PERIOD_MS) + RING_PERIOD_MS) % RING_PERIOD_MS / RING_PERIOD_MS
            }
        val e = MikrokosmosMath.easeOutCubic(p)
        val ringAlpha = if (geom.waiting) RING_WAITING_ALPHA else RING_ALPHA * (1f - p)
        ring(ringAlpha, RING_MIN_SCALE + RING_SPAN_SCALE * e, colour)
    }
}

private const val RING_STATIC_ALPHA = 0.5f
private const val RING_STATIC_SCALE = 1.05f

private fun DrawScope.drawOrbContent(
    i: Int,
    cache: MikrokosmosCache,
    litStyle: Boolean,
    orbR: Float,
) {
    val k = cache.k
    val icon = cache.icons.getOrNull(i)
    if (icon != null) {
        val iconSize = (orbR * 2 - ICON_INSET_DP * k).roundToInt().coerceAtLeast(1)
        val clip =
            androidx.compose.ui.graphics.Path().apply { addOval(Rect(Offset(-orbR, -orbR), Size(orbR * 2, orbR * 2))) }
        clipPath(clip) {
            drawImage(
                image = icon,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(icon.width, icon.height),
                dstOffset = IntOffset(-iconSize / 2, -iconSize / 2),
                dstSize = IntSize(iconSize, iconSize),
            )
        }
        return
    }
    val result = if (litStyle) cache.texts.lettersLit[i] else cache.texts.letters[i]
    if (result != null) {
        drawText(result, topLeft = Offset(-result.size.width / 2f, -result.size.height / 2f))
    }
}

private fun DrawScope.drawLabels(
    holder: MikrokosmosHolder,
    cache: MikrokosmosCache,
    nowMs: Long,
) {
    if (holder.introActive(nowMs)) return
    drawOneLabel(cache, LabelReq(holder.prevLabelPrimary, holder.prevLabelAbove, holder.prevLabelAlpha), holder)
    drawOneLabel(cache, LabelReq(holder.labelPrimary, holder.labelAbove, holder.labelAlpha), holder)
}

private fun DrawScope.drawOneLabel(
    cache: MikrokosmosCache,
    req: LabelReq,
    holder: MikrokosmosHolder,
) {
    if (req.index !in holder.init.indices || req.alpha <= LABEL_ALPHA_CUT) return
    val result = cache.texts.labels[req.index] ?: return
    val k = cache.k
    val nodeX = holder.x[req.index] * k
    val nodeY = holder.y[req.index] * k
    val pillW = result.size.width + LABEL_PAD_X_DP * k
    val pillH = result.size.height + LABEL_PAD_Y_DP * k
    val centreY = nodeY + if (req.above) -LABEL_OFF_DP * k else LABEL_OFF_DP * k
    val topLeft = Offset(nodeX - pillW / 2, centreY - pillH / 2)
    withLayerAlpha(req.alpha) {
        drawRoundRect(TOK_LABEL_BG, topLeft, Size(pillW, pillH), CornerRadius(pillH / 2))
        drawRoundRect(TOK_LABEL_BORDER, topLeft, Size(pillW, pillH), CornerRadius(pillH / 2), style = Stroke(k))
        drawText(result, topLeft = Offset(nodeX - result.size.width / 2f, centreY - result.size.height / 2f))
    }
}
