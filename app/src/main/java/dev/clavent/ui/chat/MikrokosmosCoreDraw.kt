package dev.clavent.ui.chat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.drawText

/** The character leaves its home halo when flying to the selected app. */
internal fun DrawScope.drawCore(
    holder: MikrokosmosHolder,
    cache: MikrokosmosCache,
    nowMs: Long,
) {
    val k = cache.k
    val cx = cache.geom.cx
    val cy = cache.geom.cy
    val origin = Offset(cx, cy)
    val t = if (holder.reduceMotion) 0f else (nowMs % 9200L) / 9200f
    val highlight = if (holder.mode == MikrokosmosMode.WAITING) TOK_AMBER else TOK_VIOLET
    drawCircle(cache.bg.coreGlow, CORE_RING_DP * k, origin)
    drawCircle(cache.bg.core, CORE_DIAMETER_DP / 2 * k, origin)
    drawCircle(highlight.copy(alpha = 0.32f), 37f * k, origin, style = Stroke(k))
    val r = 41f * k
    repeat(3) { i ->
        drawArc(
            highlight.copy(alpha = if (i == 0) 0.8f else 0.34f), t * 360f + i * 120f,
            48f, false, origin - Offset(r, r), androidx.compose.ui.geometry.Size(2 * r, 2 * r),
            style = Stroke(1.4f * k, cap = androidx.compose.ui.graphics.StrokeCap.Round),
        )
    }
    drawWord(cache)
}

private fun DrawScope.drawWord(cache: MikrokosmosCache) {
    val k = cache.k
    val w = cache.texts.wordWhite.size
    val topLeft = Offset(cache.geom.cx - w.width / 2f, cache.geom.cy + WORD_TOP_DP * k)
    drawText(cache.texts.wordShadow, topLeft = Offset(topLeft.x, topLeft.y + WORD_SHADOW_DY_DP * k))
    drawText(cache.texts.wordWhite, topLeft = topLeft)
}
