package dev.clavent.health

import dev.clavent.tools.screen.TextFinder
import dev.clavent.tools.screen.UiNode
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max

/** Where something stands, measured from a fixed text on the same screen, in pixels between the middles. */
@Serializable
data class Place(
    val dx: Int,
    val dy: Int,
    val reach: Int,
)

/** Where the watch's app shows one value and its time (ADR-0113). It never holds a value. */
@Serializable
data class WatchSpot(
    val metric: String,
    val label: String,
    val value: Place,
    val time: Place? = null,
)

/** What one look brought. [label] false: this is not the screen that was learned. */
data class WatchLook(
    val label: Boolean,
    val reading: Reading? = null,
    val takenAt: Long? = null,
)

/**
 * Reads a number off a watch app's screen the way it was once shown by example. It never guesses: two numbers where one
 * is expected, a missing name or a time it cannot read are said, not filled in.
 */
object WatchEye {
    /** Learns a spot from what is on screen now; the failure says what does not fit, without a value in it. */
    fun learn(
        nodes: List<UiNode>,
        metric: HealthMetric,
        label: String,
        value: String,
        time: String?,
        now: Long,
        zone: ZoneId,
    ): Result<WatchSpot> =
        runCatching {
            val from = label(nodes, label) ?: error("the label must be a text that stands on this screen exactly once")
            val want = reading(metric, value) ?: error("the value does not read as ${metric.key}")
            val at = teach(nodes, from, { reading(metric, it) }, want) ?: error("the value is not on the screen now, or another number stands too close to it")
            val clock = time?.takeIf { it.isNotBlank() }
            val moment = clock?.let { time(it, now, zone) ?: error("the time cannot be read; give it as the screen shows it, or leave it out") }
            val place = moment?.let { m -> teach(nodes, from, { time(it, now, zone) }, m) ?: error("the time is not on the screen now, or another time stands too close to it") }
            WatchSpot(metric.key, label.trim(), at, place)
        }

    fun look(
        nodes: List<UiNode>,
        spot: WatchSpot,
        now: Long,
        zone: ZoneId,
    ): WatchLook {
        val metric = HealthMetric.byKey(spot.metric)
        val from = label(nodes, spot.label)
        if (metric == null || from == null) return WatchLook(false)
        return WatchLook(true, only(nodes, from, spot.value) { reading(metric, it) }, spot.time?.let { p -> only(nodes, from, p) { time(it, now, zone) } })
    }

    /** The nearest element that shows [want], but only when its place alone finds it again. */
    private fun <T : Any> teach(
        nodes: List<UiNode>,
        from: UiNode,
        read: (String) -> T?,
        want: T,
    ): Place? =
        nodes.filter { said(it)?.let(read) == want }
            .minByOrNull { abs(it.centerX - from.centerX) + abs(it.centerY - from.centerY) }
            ?.let { Place(it.centerX - from.centerX, it.centerY - from.centerY, max(it.bottom - it.top, from.bottom - from.top)) }
            ?.takeIf { only(nodes, from, it, read) == want }

    private fun <T : Any> only(
        nodes: List<UiNode>,
        from: UiNode,
        p: Place,
        read: (String) -> T?,
    ): T? =
        nodes.filter { abs(it.centerX - from.centerX - p.dx) <= 2 * p.reach && abs(it.centerY - from.centerY - p.dy) <= p.reach * NEAR }
            .mapNotNull { said(it)?.let(read) }.distinct().singleOrNull()

    /** The one element with this name: the whole text, else the only one that holds it as whole words. */
    private fun label(
        nodes: List<UiNode>,
        label: String,
    ): UiNode? {
        val q = TextFinder.fold(label).trim()
        if (q.none { it.isLetter() }) return null
        val exact = nodes.filter { said(it)?.let(TextFinder::fold)?.trim() == q }
        if (exact.isNotEmpty()) return exact.singleOrNull()
        val word = Regex("""(?<![\p{L}\d])${Regex.escape(q)}(?![\p{L}\d])""")
        return nodes.filter { n -> said(n)?.let { word.containsMatchIn(TextFinder.fold(it)) } == true }.singleOrNull()
    }

    private fun said(n: UiNode) = if (n.passwordLike || n.editable) null else n.text?.takeIf { it.isNotBlank() } ?: n.desc?.takeIf { it.isNotBlank() }

    // -- numbers -----------------------------------------------------------------------------------------------------

    /** The one [metric] value in [text]; null when there is none or more than one. */
    fun reading(
        metric: HealthMetric,
        text: String,
    ): Reading? {
        val raw =
            when (metric) {
                // A date such as 24/12 is no pressure.
                HealthMetric.BLOOD_PRESSURE -> PRESSURE.findAll(text).toList().singleOrNull()?.destructured?.let { (a, b) -> "$a/$b".takeIf { a.toInt() >= LEAST_UPPER } }
                HealthMetric.SLEEP -> SLEPT.findAll(TextFinder.fold(text)).toList().singleOrNull()?.destructured?.let { (h, m) -> "$h:${m.padStart(2, '0')}".takeIf { h.toInt() <= MOST_SLEEP } }
                // "5432/8000" is a count and its goal.
                HealthMetric.STEPS -> COUNT.findAll(plain(text).substringBefore('/')).toList().singleOrNull()?.value?.filter { it.isDigit() }
                else -> NUMBER.findAll(plain(text)).toList().singleOrNull()?.value
            }
        return raw?.let { HealthParse.reading(metric, it).getOrNull() }
    }

    private fun plain(text: String) = text.replace(CLOCK, " ").replace(ISO, " ").replace(DAY_MONTH, " ")

    // -- times -------------------------------------------------------------------------------------------------------

    /** When a text like "15:42", "Dün 23:10", "24.12.2026 15:42" or "5 dk önce" says it was; null when it does not say it. */
    fun time(
        text: String,
        now: Long,
        zone: ZoneId,
    ): Long? {
        val t = TextFinder.fold(text)
        val here = Instant.ofEpochMilli(now).atZone(zone).toLocalDateTime()
        AGO.find(t)?.destructured?.let { (n, unit) -> return now - n.toLong() * if (unit.startsWith("sa") || unit.startsWith("h")) 60 * MINUTE_MS else MINUTE_MS }
        if (JUST_NOW.containsMatchIn(t)) return now
        val clock = CLOCK.findAll(t).toList().singleOrNull()?.let(::clock) ?: return null
        val rest = t.replace(CLOCK, " ")
        val day =
            when {
                TODAY.containsMatchIn(rest) -> here.toLocalDate()
                YESTERDAY.containsMatchIn(rest) -> here.toLocalDate().minusDays(1)
                else -> {
                    val written = written(rest, here.toLocalDate())
                    if (written == null && dated(rest)) return null
                    // A bare hour that has not come yet was yesterday's.
                    written ?: here.toLocalDate().let { if (it.atTime(clock) > here.plusMinutes(AHEAD)) it.minusDays(1) else it }
                }
            }
        return day.atTime(clock).takeIf { it <= here.plusMinutes(AHEAD) }?.atZone(zone)?.toInstant()?.toEpochMilli()
    }

    private fun clock(m: MatchResult): LocalTime {
        val (h, min, half) = m.destructured
        val hour = h.toInt()
        return LocalTime.of(
            when {
                half == "pm" && hour < 12 -> hour + 12
                half == "am" && hour == 12 -> 0
                else -> hour
            },
            min.toInt(),
        )
    }

    private fun written(
        text: String,
        today: LocalDate,
    ): LocalDate? {
        ISO.find(text)?.destructured?.let { (y, m, d) -> return date(y.toInt(), m.toInt(), d.toInt()) }
        NAMED.find(text)?.destructured?.let { (a, name, b) ->
            a.ifEmpty { b }.toIntOrNull()?.let { d -> return last(today, MONTHS.indexOfFirst { name in it } + 1, d) }
        }
        val (a, b, y) = DAY_MONTH.find(text)?.destructured ?: return null
        val pairs = listOf(a.toInt() to b.toInt(), b.toInt() to a.toInt()).distinct()
        val days = pairs.mapNotNull { (d, m) -> if (y.isEmpty()) last(today, m, d) else date(if (y.length == 2) 2_000 + y.toInt() else y.toInt(), m, d) }
        // 05.12 is 5 December or 12 May: only one of them is from this week, or it is not known.
        return days.singleOrNull() ?: days.filter { it <= today && it > today.minusDays(WEEK) }.distinct().singleOrNull()
    }

    /** A day is written there, only not one that can be told for sure; 36.5 is no day. */
    private fun dated(text: String) = DAY_MONTH.find(text)?.destructured?.let { (a, b) -> date(LEAP, a.toInt(), b.toInt()) ?: date(LEAP, b.toInt(), a.toInt()) } != null

    private fun date(
        y: Int,
        m: Int,
        d: Int,
    ) = runCatching { LocalDate.of(y, m, d) }.getOrNull()

    /** A day without its year: the last one that has come. */
    private fun last(
        today: LocalDate,
        m: Int,
        d: Int,
    ) = date(today.year, m, d)?.let { if (it > today) date(today.year - 1, m, d) else it }

    private const val NEAR = 0.6
    private const val LEAST_UPPER = 60
    private const val MOST_SLEEP = 16
    private const val AHEAD = 5L
    private const val WEEK = 7L
    private const val LEAP = 2024

    private val PRESSURE = Regex("""(?<![\d/.])(\d{2,3})\s*/\s*(\d{2,3})(?![\d/.])""")
    private val SLEPT = Regex("""(?<!\d)(\d{1,2})\s*(?:saat|sa|hours?|hr|h|s|:)\.?\s*([0-5]?\d)(?!\d)""")
    private val COUNT = Regex("""(?<![\p{L}\d.,])(?:\d{1,3}(?:[.,\u00a0 ]\d{3})+|\d+)(?![\d])""")
    private val NUMBER = Regex("""(?<![\p{L}\d.,])\d+(?:[.,]\d+)?(?!\d)""")
    private val CLOCK = Regex("""(?<![\d:])([01]?\d|2[0-3]):([0-5]\d)(?::[0-5]\d)?(?!\d)\s*(am|pm)?(?!\p{L})""", RegexOption.IGNORE_CASE)
    private val ISO = Regex("""(?<!\d)(\d{4})[-./](\d{1,2})[-./](\d{1,2})(?!\d)""")
    private val DAY_MONTH = Regex("""(?<![\d./-])(\d{1,2})[./-](\d{1,2})(?:[./-](\d{4}|\d{2}))?(?![\d./-])""")
    private val AGO = Regex("""(?<!\d)(\d{1,3})\s*(dakika|dk|minutes?|mins?|saat|sa|hours?|h)\.?\s*(?:once|ago)""")
    private val JUST_NOW = Regex("""\b(simdi|az once|just now)\b""")
    private val TODAY = Regex("""\b(bugun|today)\b""")
    private val YESTERDAY = Regex("""\b(dun|yesterday)\b""")
    private val MONTHS =
        listOf("oca|jan", "sub|feb", "mar", "nis|apr", "may", "haz|jun", "tem|jul", "agu|aug", "eyl|sep", "eki|oct", "kas|nov", "ara|dec").map { it.split('|') }
    private val NAMED = MONTHS.flatten().joinToString("|").let { Regex("""(?:(?<!\d)(\d{1,2})\s*)?(?<!\p{L})($it)\p{L}*\.?\s*(\d{1,2})?(?![\d:])""") }
}
