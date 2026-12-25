package dev.clavent.ui.futures

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.futures.TradingDay
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.CpSwitch
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine
import java.text.NumberFormat
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/** Money, shares and times as the Vadeli pages say them. The account holds USDT; one is about a dollar, so it reads "$". */
internal class Cash(
    private val locale: Locale,
) {
    /** "12,1 $": cents only while they matter. */
    fun usd(
        v: Double,
        digits: Int = digits(v),
    ): String = sign(v, digits, plus = false) + number(abs(v), digits) + NBSP + "$"

    fun signed(
        v: Double,
        digits: Int = digits(v),
    ): String = sign(v, digits, plus = true) + number(abs(v), digits) + NBSP + "$"

    /** A result per unit of risk, told as what ten dollars at risk made. */
    fun ten(r: Double): String = signed(r * TEN, 1)

    fun number(
        v: Double,
        digits: Int,
    ): String =
        NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = if (round(v, digits) == round(v, 0)) 0 else digits
            maximumFractionDigits = digits
        }.format(v)

    /** An amount of a coin, without zeros at its end: "4,200" would read as thousands. */
    fun quantity(v: Double): String = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 3 }.format(v)

    /** [value] in percent, "%4,5" in Turkish. */
    fun percent(
        value: Double,
        digits: Int = 0,
    ): String = NumberFormat.getPercentInstance(locale).apply { maximumFractionDigits = digits }.format(value / 100).replace('-', '\u2212')

    /** A probability never reads as certain. */
    fun chance(p: Double): String = if (p > 0.99) percent(99.0) + "+" else percent((p * 100).coerceAtLeast(1.0))

    /** A price with as many digits as tell its moves apart. */
    fun price(v: Double): String =
        number(
            v,
            if (v >= 1_000) {
                0
            } else if (v >= 1) {
                2
            } else if (v >= 0.01) {
                4
            } else {
                6
            },
        )

    fun clock(at: Long): String = format(at, "HH:mm")

    fun day(at: Long): String = format(at, "d MMMM")

    private fun format(
        at: Long,
        pattern: String,
    ): String = Instant.ofEpochMilli(at).atZone(TradingDay.ZONE).format(DateTimeFormatter.ofPattern(pattern, locale))

    private fun digits(v: Double): Int = if (abs(v) >= 20) 0 else 1

    private fun sign(
        v: Double,
        digits: Int,
        plus: Boolean,
    ): String =
        if (round(v, digits) == 0.0) {
            ""
        } else if (v < 0) {
            "\u2212"
        } else if (plus) {
            "+"
        } else {
            ""
        }

    private fun round(
        v: Double,
        digits: Int,
    ): Double = 10.0.pow(digits).let { (v * it).roundToLong() / it }

    private companion object {
        const val NBSP = "\u00A0"
        const val TEN = 10
    }
}

@Composable
internal fun rememberCash(): Cash {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale) { Cash(locale) }
}

/** The one thing on the page that waits for an answer. */
@Composable
internal fun VadeliCard(
    title: String,
    text: String,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().padding(top = Space.lg).clip(Radius.lg).panelFill().panelLine(Radius.lg).padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
        content()
    }
}

/** One of several, in a row that scrolls sideways when it does not fit. */
@Composable
internal fun VadeliChips(
    labels: List<String>,
    selected: Int,
    onPick: (Int) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = Space.sm),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        labels.forEachIndexed { i, label -> CpFilterChip(i == selected, { onPick(i) }, label) }
    }
}

@Composable
internal fun VadeliSwitch(
    title: String,
    detail: String?,
    on: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().toggleable(on, enabled, Role.Switch, onChange).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Column(Modifier.weight(1f).padding(vertical = Space.sm)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
        }
        CpSwitch(on, null, enabled = enabled)
    }
}

/** Two or three numbers side by side, each with its name above. */
@Composable
internal fun VadeliFigures(items: List<Triple<String, String, Color>>) {
    Row(Modifier.fillMaxWidth().padding(top = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        items.forEach { (name, value, tone) ->
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(name, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
                Text(value, style = MaterialTheme.typography.titleMedium, color = tone)
            }
        }
    }
}

/** One moment of the day: a dot, what happened, and why. */
@Composable
internal fun VadeliMoment(
    title: String,
    detail: String,
    loss: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val c = Cp.colors
    Row(modifier.fillMaxWidth().padding(vertical = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Box(Modifier.padding(top = 7.dp).size(9.dp).clip(CircleShape).background(if (loss) c.warn else c.accent))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
        }
    }
}

/** Money at risk but not lost: slanted lines, so it never reads as a loss by colour alone. */
internal fun DrawScope.hatch(
    shape: Path,
    color: Color,
) {
    drawPath(shape, color, alpha = 0.28f)
    val gap = 6.dp.toPx()
    val box = shape.getBounds()
    clipPath(shape) {
        var x = box.left - box.height
        while (x < box.right) {
            drawLine(color, Offset(x, box.bottom), Offset(x + box.height, box.top), 2.dp.toPx())
            x += gap
        }
    }
}

internal fun DrawScope.bar(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    round: Float = 4.dp.toPx(),
): Path =
    Path().apply {
        addRoundRect(
            RoundRect(left, top, left + width.coerceAtLeast(1f), top + height, CornerRadius(round)),
        )
    }

/** Colour of a result: a gain or a loss, nothing for nothing. */
@Composable
internal fun tone(v: Double): Color =
    Cp.colors.let {
        if (v > 0.005) {
            it.success
        } else if (v < -0.005) {
            it.warn
        } else {
            it.labelPrimary
        }
    }

/** Labels that keep [gap] between them inside [low]..[high], each as near to its own place as it can be. */
internal fun spread(
    places: List<Float>,
    gap: Float,
    low: Float,
    high: Float,
): List<Float> {
    val order = places.indices.sortedBy { places[it] }
    val out = places.toMutableList()
    var last = low - gap
    for (i in order) {
        out[i] = maxOf(out[i], last + gap)
        last = out[i]
    }
    var next = high + gap
    for (i in order.asReversed()) {
        out[i] = minOf(out[i], next - gap)
        next = out[i]
    }
    return out
}
