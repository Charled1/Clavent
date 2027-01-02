package dev.clavent.ui.futures

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry
import dev.clavent.brain.ChartScene
import dev.clavent.futures.ChartInput
import dev.clavent.futures.Kind
import dev.clavent.futures.Timeframe
import dev.clavent.ui.theme.Cp
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How many candles the chart opens with; a pinch shows the rest. */
private const val OPEN_BARS = 80.0
private const val AXIS_DP = 58f
private const val NAME_ALPHA = 0.85f
private val Drawn = Color(0xFFFBBF24)

/**
 * Candles, RSI and MACD. Blood works out every position (native/beyin/grafik); this paints its list and writes the
 * numbers and times in the phone's language. One finger pans, two zoom, a touch without a move reads that candle.
 */
@Composable
internal fun CandleChart(
    input: ChartInput,
    timeframe: Timeframe,
    modifier: Modifier = Modifier,
) {
    val total = input.candles.size
    val start = minOf(OPEN_BARS, total.toDouble())
    // New candles of the same market keep the place the person scrolled to.
    var view by remember { mutableStateOf((total - start) to start) }
    var cursor by remember { mutableStateOf<Float?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current.density
    val now by rememberUpdatedState(total)
    val axis = AXIS_DP * density
    val shown = ChartGeometry.window(view.first, view.second, total, 0f, 1f, 0f, 1f) ?: view
    val scene =
        remember(input, shown, cursor, size, density) {
            if (size == IntSize.Zero) null else ChartGeometry.scene(input.pack(size.width.toFloat(), size.height.toFloat(), density, shown.first, shown.second, cursor))
        }
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val say = remember(locale, timeframe) { ChartWords(locale, timeframe) }
    val bar = input.candles.getOrNull(scene?.bar ?: (total - 1))
    val digits = scene?.decimals ?: 2
    val line =
        bar?.let {
            stringResource(R.string.field_bar, say.full(it.openTime), say.number(it.open, digits), say.number(it.high, digits), say.number(it.low, digits), say.number(it.close, digits))
        }.orEmpty()
    val rsi = stringResource(R.string.field_rsi, scene?.rsi?.let { say.number(it, 1) } ?: "–")
    val macd = stringResource(R.string.field_macd, scene?.macd?.let { say.number(it, digits + 1) } ?: "–")
    val kinds = Kind.entries.associateWith { stringResource(if (it == Kind.REAL) R.string.field_real else R.string.field_paper) }
    val levels =
        mapOf(
            ChartInput.Level.ENTRY to stringResource(R.string.field_entry),
            ChartInput.Level.STOP to stringResource(R.string.field_stop),
            ChartInput.Level.TP to stringResource(R.string.field_target),
        )
    val level = stringResource(R.string.field_level)
    val names = remember(input, kinds, levels, level) { input.names.map { n -> n.level?.let { "${kinds[n.kind]} · ${levels[it]}" } ?: n.text.ifBlank { level } } }
    val colors = Cp.colors
    val tints =
        remember(colors) {
            listOf(colors.border, colors.labelTertiary, colors.success, colors.error, colors.accent, if (colors.isDark) Drawn else colors.warn, colors.labelSecondary)
        }
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val small = TextStyle(fontSize = 10.sp)
    Column(modifier) {
        Text(line, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
        Canvas(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("candleChart")
                .onSizeChanged { size = it }
                .semantics { contentDescription = "$line. $rsi. $macd" }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        var moved = false
                        var far = Offset.Zero
                        do {
                            val event = awaitPointerEvent()
                            val pan = event.calculatePan()
                            val zoom = event.calculateZoom()
                            far += pan
                            if (!moved && (zoom != 1f || far.getDistance() > viewConfiguration.touchSlop)) moved = true
                            if (moved) {
                                val focus = event.calculateCentroid(useCurrent = false).let { if (it == Offset.Unspecified) 0f else it.x }
                                ChartGeometry.window(view.first, view.second, now, pan.x, zoom, focus, this.size.width - axis)?.let { view = it }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                        if (!moved) cursor = if (cursor == null) down.position.x else null
                    }
                },
        ) {
            scene ?: return@Canvas

            fun text(
                s: String,
                tint: Color,
            ): TextLayoutResult = measurer.measure(s, small.copy(color = tint), maxLines = 1)
            val times = say.axis((0 until scene.size).filter { scene.kind(it) == ChartScene.TIME }.map { scene.at(it, 2) })
            for (i in 0 until scene.size) paint(scene, i, tints, colors.bgBase, names, times, say, ::text)
            drawText(text(rsi, tints[ChartScene.TEXT]), topLeft = Offset(6.dp.toPx(), scene.rsiTop))
            drawText(text(macd, tints[ChartScene.TEXT]), topLeft = Offset(6.dp.toPx(), scene.macdTop))
        }
    }
}

private fun DrawScope.paint(
    scene: ChartScene,
    i: Int,
    tints: List<Color>,
    onTag: Color,
    names: List<String>,
    times: Map<Double, String>,
    say: ChartWords,
    text: (String, Color) -> TextLayoutResult,
) {
    val tint = tints[scene.tint(i)]
    val x = scene.at(i, 0).toFloat()
    val y = scene.at(i, 1).toFloat()
    val to = Offset(scene.at(i, 2).toFloat(), scene.at(i, 3).toFloat())
    when (val kind = scene.kind(i)) {
        ChartScene.LINE, ChartScene.DASHED, ChartScene.DOTTED -> {
            val wide = if (kind == ChartScene.LINE && (scene.tint(i) == ChartScene.ACCENT || scene.tint(i) == ChartScene.DRAWN)) 1.5.dp else 1.dp
            val gap = if (kind == ChartScene.DOTTED) 2.dp.toPx() else 4.dp.toPx()
            drawLine(tint, Offset(x, y), to, wide.toPx(), pathEffect = if (kind == ChartScene.LINE) null else PathEffect.dashPathEffect(floatArrayOf(gap, gap)))
        }
        ChartScene.BOX -> drawRect(tint, Offset(x, y), Size(to.x - x, to.y - y))
        ChartScene.NUMBER -> text(say.number(scene.at(i, 2), scene.at(i, 3).toInt()), tint).let { drawText(it, topLeft = Offset(x, y - it.size.height / 2f)) }
        ChartScene.TIME -> text(times.getValue(scene.at(i, 2)), tint).let { drawText(it, topLeft = Offset(x - it.size.width / 2f, y - it.size.height / 2f)) }
        ChartScene.NAME ->
            text(names.getOrElse(scene.at(i, 3).toInt()) { "" }, tint).let {
                val pad = 4.dp.toPx()
                val top = y - it.size.height - 2.dp.toPx()
                // The candles run behind the name.
                drawRoundRect(onTag.copy(alpha = NAME_ALPHA), Offset(x - pad, top), Size(it.size.width + 2 * pad, it.size.height.toFloat()), CornerRadius(pad))
                drawText(it, topLeft = Offset(x, top))
            }
        ChartScene.TAG ->
            text(say.number(scene.at(i, 2), scene.at(i, 3).toInt()), onTag).let {
                val pad = 4.dp.toPx()
                val top = (y - it.size.height / 2f).coerceAtLeast(0f)
                drawRoundRect(tint, Offset(x, top), Size(size.width - x, it.size.height.toFloat()), CornerRadius(pad))
                drawText(it, topLeft = Offset(x + pad, top))
            }
    }
}

/** Numbers and times as the phone's owner reads them. */
internal class ChartWords(
    private val locale: Locale,
    timeframe: Timeframe,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private val numbers = HashMap<Int, NumberFormat>()
    private val days = timeframe.millis >= DAY / 6
    private val day = DateTimeFormatter.ofPattern("d MMM", locale)
    private val hour = DateTimeFormatter.ofPattern("HH:mm", locale)
    private val full = DateTimeFormatter.ofPattern("d MMM HH:mm", locale)

    fun number(
        value: Double,
        decimals: Int,
    ): String =
        numbers.getOrPut(decimals) {
            NumberFormat.getNumberInstance(locale).apply {
                minimumFractionDigits = decimals
                maximumFractionDigits = decimals
            }
        }.format(value + 0.0)

    /** The bottom axis, by time: the first label of each day names the day, the others the hour. */
    fun axis(seconds: List<Double>): Map<Double, String> {
        var last: LocalDate? = null
        return seconds.associateWith { s ->
            val at = Instant.ofEpochSecond(s.toLong()).atZone(zone)
            val fresh = at.toLocalDate() != last
            last = at.toLocalDate()
            (if (days || fresh) day else hour).format(at)
        }
    }

    fun full(millis: Long): String = full.format(Instant.ofEpochMilli(millis).atZone(zone))

    private companion object {
        const val DAY = 86_400_000L
    }
}
