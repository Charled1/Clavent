package dev.clavent.budget.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.ui.theme.Cp
import java.math.BigDecimal

/** A plain line of the last prices (oldest first); green when the last is above the first, red when below. */
@Composable
fun PriceSpark(
    prices: List<BigDecimal>,
    modifier: Modifier = Modifier,
) {
    if (prices.size < 2) return
    val values = prices.map { it.toFloat() }
    val color =
        when {
            values.last() > values.first() -> Cp.colors.success
            values.last() < values.first() -> Cp.colors.error
            else -> Cp.colors.labelSecondary
        }
    Canvas(modifier.fillMaxWidth().height(64.dp)) {
        val min = values.min()
        val span = (values.max() - min).takeIf { it > 0f } ?: 1f
        val pad = 2.dp.toPx()
        val h = size.height - pad * 2
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = axis(i, values.size - 1, size.width)
            val y = axis(v, span, pad, pad + h, min)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
    }
}
