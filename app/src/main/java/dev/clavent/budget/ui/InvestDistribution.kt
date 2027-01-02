package dev.clavent.budget.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.invest.AssetView
import dev.clavent.invest.ClassView
import dev.clavent.invest.InvestFormat
import dev.clavent.invest.PortfolioView
import dev.clavent.invest.label
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import java.util.Locale
import kotlin.math.roundToInt

/** Two-letter avatar of an asset ("TH" for THYAO); a blank symbol shows "?". */
internal fun assetInitials(symbol: String): String {
    return symbol.trim().uppercase(Locale.getDefault()).take(2).ifEmpty { "?" }
}

/** The first class far enough from its target to suggest rebalancing; null while every share has room. */
internal fun deviationClass(view: PortfolioView): ClassView? = view.classes.firstOrNull { it.target != null && InvestFormat.deviationFlag(it.deviation) }

internal val AssetView.displayName get() = asset.name.ifBlank { asset.symbol }
internal val AssetView.change get() = valueTry?.subtract(costTry)

@Composable
internal fun GainBars(
    assets: List<AssetView>,
    onOpen: (Long) -> Unit,
) {
    val c = Cp.colors
    val max = assets.mapNotNull { it.change?.abs() }.maxOrNull()?.toDouble()?.takeIf { it > 0 } ?: 1.0
    assets.sortedByDescending { it.change }.forEach { asset ->
        val change = asset.change
        Column(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(asset.asset.id) }
                .heightIn(min = 52.dp).padding(vertical = Space.xs),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text(asset.displayName, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = c.labelPrimary)
                val label = if (change == null) stringResource(R.string.iv_missing) else investmentAmount(change, signed = true)
                Text(label, style = MaterialTheme.typography.bodySmall, color = c.labelPrimary)
            }
            if (change != null) {
                Canvas(Modifier.fillMaxWidth().height(20.dp)) {
                    val dx = axis(change, max, center.x)
                    drawRoundRect(
                        if (dx < 0) c.warn else c.success,
                        Offset(center.x + minOf(0f, dx), center.y - 4.dp.toPx()),
                        Size(kotlin.math.abs(dx), 8.dp.toPx()),
                        CornerRadius(4.dp.toPx()),
                    )
                    drawLine(c.labelSecondary, Offset(center.x, 2.dp.toPx()), Offset(center.x, size.height - 2.dp.toPx()), 1.dp.toPx())
                }
            }
        }
    }
}

@Composable
internal fun Allocation(
    view: PortfolioView,
    actions: InvestActions,
) {
    val c = Cp.colors
    val context = LocalContext.current
    val scale = view.classes.maxOf { maxOf(it.share, (it.target ?: 0).toDouble()) }.coerceAtLeast(1.0)
    view.classes.sortedByDescending { it.share }.forEach { cls ->
        val name = cls.cls.label(context)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f).clickable(role = Role.Button) { actions.onOpenClass(cls.cls) }.heightIn(min = 48.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = c.labelPrimary)
                    Text(
                        if (view.incompleteValue) stringResource(R.string.iv_missing) else stringResource(R.string.iv_share, cls.share.roundToInt()),
                        style = MaterialTheme.typography.bodySmall,
                        color = c.labelSecondary,
                    )
                }
                Canvas(Modifier.fillMaxWidth().height(24.dp)) {
                    val w = size.width - 2.dp.toPx()
                    val radius = CornerRadius(4.dp.toPx())
                    if (!view.incompleteValue) {
                        drawRoundRect(
                            c.accent,
                            Offset(1.dp.toPx(), 6.dp.toPx()),
                            Size(axis(cls.share, scale, w), 12.dp.toPx()),
                            radius,
                        )
                    }
                    cls.target?.takeIf { it > 0 }?.let { target ->
                        drawRoundRect(
                            c.labelSecondary,
                            Offset(1.dp.toPx(), 3.dp.toPx()),
                            Size(axis(target, scale, w), 18.dp.toPx()),
                            radius,
                            style = Stroke(1.5.dp.toPx()),
                        )
                    }
                }
            }
            TextButton({ actions.onTarget(cls) }) {
                Text(cls.target?.let { stringResource(R.string.iv_target, it) } ?: stringResource(R.string.iv_set), color = c.accentText)
            }
        }
    }
    if (!view.incompleteValue) {
        deviationClass(view)?.let { hit ->
            TextButton({ actions.onDeviationChat(hit) }) {
                Text(
                    stringResource(R.string.iv_rebalance, hit.cls.label(context)),
                    color = c.accentText,
                )
            }
        }
    }
}
