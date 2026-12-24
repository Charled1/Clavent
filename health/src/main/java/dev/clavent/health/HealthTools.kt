package dev.clavent.health

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToLong

/** ADR-0045 slice 1: recording and reading measurements. Values never reach the logs (rule 6). */
fun healthTools(
    repo: HealthRepo,
    prefs: HealthPrefs,
    clock: () -> Long = System::currentTimeMillis,
    zone: ZoneId = ZoneId.systemDefault(),
    /** ADR-0100: the health area is on "Modelle"; anything else keeps the numbers from the model. */
    modelMayRead: () -> Boolean,
    /** The approval prompt's title (strings.xml) when a metric's "record without asking" is off. */
    approvalTitle: () -> String,
): List<PhoneTool> =
    listOf(
        HealthRecordTool(repo, prefs, clock, zone, approvalTitle),
        HealthQueryTool(repo, prefs, clock, zone, modelMayRead),
    )

private const val GROUP = "health"
private val TIME_OUT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

private fun notTracked(m: HealthMetric) =
    ToolResult("NOT_TRACKED: the user does not track ${m.key} (Settings > Health). Do not record or ask about it.", Effect.FAILED)

private fun metricOf(args: Args): HealthMetric {
    val key = args.reqStr("metric")
    return HealthMetric.byKey(key) ?: throw ToolArgumentException("unknown metric \"$key\"; one of ${HealthMetric.KEYS.joinToString()}")
}

private class HealthRecordTool(
    private val repo: HealthRepo,
    private val prefs: HealthPrefs,
    private val clock: () -> Long,
    private val zone: ZoneId,
    private val approvalTitle: () -> String,
) : SimpleTool(
        "health_record",
        GROUP,
        Risk.WRITE,
        "Record one health measurement for the user (from the watch app's screen, the user's words or a device). " +
            "metric: ${HealthMetric.KEYS.joinToString()}. value: blood_pressure \"128/82\" (\"13/8\" = 130/80), sleep \"5:35\" or " +
            "minutes (+ quality 0-100), water in ml, others a number. time: local \"2026-12-05T09:02\" (default now). " +
            "source: where it came from (e.g. \"FitCloud\", \"manual\"). For blood_pressure \"manual\" means an upper-arm cuff; " +
            "a watch's pressure must carry the watch app's name, it is kept apart from the averages. For a device's reading " +
            "always give the time the device shows. The same metric, minute and source updates the " +
            "earlier reading. Never interpret readings medically.",
        {
            string("metric", "Which measurement", required = true, enum = HealthMetric.KEYS)
            string("value", "The reading as text, e.g. \"128/82\", \"97\", \"81.4\", \"5:35\"", required = true)
            integer("quality", "Sleep quality 0-100 (sleep only)")
            string("time", "Local time it was measured, ISO \"2026-12-05T09:02\"; default now")
            string("source", "Where the reading came from; default \"manual\"")
            string("note", "Short context, e.g. \"after coffee\"")
        },
    ) {
    override suspend fun run(
        args: Args,
        ctx: ToolContext,
    ): ToolResult {
        val metric =
            runCatching { metricOf(args) }.getOrElse {
                return ToolResult(it.message ?: "unknown metric", Effect.FAILED)
            }
        if (!prefs.tracked(metric)) return notTracked(metric)
        val reading =
            HealthParse.reading(metric, args.reqStr("value"), args.int("quality")).getOrElse {
                return ToolResult("Not recorded: ${it.message}", Effect.FAILED)
            }
        val source = args.str("source")?.trim()?.takeIf { it.isNotEmpty() } ?: HealthToday.MANUAL
        val time = args.str("time")?.takeIf { it.isNotBlank() }
        val takenAt =
            time?.let { t ->
                runCatching { LocalDateTime.parse(t.trim()).atZone(zone).toInstant().toEpochMilli() }.getOrElse {
                    return ToolResult("Not recorded: time must look like 2026-12-05T09:02", Effect.FAILED)
                }
            } ?: clock()
        val m =
            Measurement(
                metric = metric,
                takenAt = takenAt,
                reading = reading,
                source = source,
                note = args.str("note")?.trim()?.takeIf { it.isNotEmpty() },
                timeKnown = time != null || Cuff.by(source),
            )
        val shown = "${metric.key} ${HealthFormat.reading(metric, reading)} · ${TIME_OUT.format(Instant.ofEpochMilli(takenAt).atZone(zone))}"
        if (!prefs.auto(metric) && !ctx.requestApproval(approvalTitle(), shown)) {
            return ToolResult("The user declined recording $shown.", Effect.NEEDS_USER)
        }
        val replaced = repo.upsert(m)
        val done = if (replaced) "Recorded (updated the same reading): $shown" else "Recorded: $shown"
        return ToolResult(done + dangerNote(m), Effect.CHANGED)
    }

    private fun dangerNote(m: Measurement): String =
        when {
            Danger.side(m.metric, m.reading) == null -> ""
            !m.timeKnown -> "\n$NO_TIME"
            Danger.fresh(m, clock()) -> "\n$FIXED_NOTICE"
            else -> ""
        }

    private companion object {
        const val FIXED_NOTICE =
            "The phone itself tells the user what to do about this value, in fixed words. Repeat no advice, name no cause; " +
                "point them to the notice."
        const val NO_TIME =
            "This value is far out and its own time is missing, so the phone cannot tell whether it is from now. Read the " +
                "time next to it on the device's screen and record it again with that time."
    }
}

private class HealthQueryTool(
    private val repo: HealthRepo,
    private val prefs: HealthPrefs,
    private val clock: () -> Long,
    private val zone: ZoneId,
    private val modelMayRead: () -> Boolean,
) : SimpleTool(
        HealthShare.QUERY,
        GROUP,
        Risk.READ,
        "The user's health readings: for each tracked metric (or one), the number of readings in the last N days, the " +
            "latest with its time and source, the average, highest and lowest. Report numbers and trends only; never " +
            "diagnose or advise treatment, suggest asking a doctor instead. While the user keeps health on the phone " +
            "you get no numbers: the phone draws them on a card under your reply.",
        {
            string("metric", "One measurement; default all tracked ones", enum = HealthMetric.KEYS)
            integer("days", "How many days back, 1-365; default 7")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val days = (args.int("days") ?: 7).coerceIn(1, 365)
        val one = args.str("metric")?.takeIf { it.isNotBlank() }?.let { key -> HealthMetric.byKey(key) ?: return ToolResult("unknown metric \"$key\"", Effect.FAILED) }
        if (one != null && !prefs.tracked(one)) return notTracked(one)
        val now = clock()
        val from = now - days * 86_400_000L
        val metrics = one?.let { listOf(it) } ?: HealthMetric.entries.filter(prefs::tracked)
        if (HealthShare.closed(modelMayRead)) {
            // Without a record there is nothing to draw, so no card is promised.
            if (metrics.all { repo.between(it, from, now).isEmpty() }) return ToolResult(HealthShare.KEPT, Effect.FAILED)
            return ToolResult(HealthCard.answer(HealthCard.Ref(one, now)), Effect.NO_CHANGE)
        }
        val lines = mutableListOf<String>()
        val empty = mutableListOf<String>()
        for (m in metrics) {
            val rows = repo.between(m, from, now)
            if (rows.isEmpty()) {
                empty += m.key
                continue
            }
            val (judged, watch) = rows.partition { it.judged }
            if (judged.isNotEmpty()) lines += summary(m.key, m, judged)
            if (watch.isNotEmpty()) lines += summary("${m.key} from a watch (not a cuff, never average it with one)", m, watch)
        }
        if (empty.isNotEmpty()) lines += "no data: ${empty.joinToString()}"
        return ToolResult(untrusted("health", "Last $days days\n" + lines.joinToString("\n")), Effect.NO_CHANGE)
    }

    private fun summary(
        name: String,
        m: HealthMetric,
        rows: List<Measurement>,
    ): String {
        val last = rows.last()
        val f = { r: Reading -> HealthFormat.reading(m, r) }
        val avg =
            Reading(
                rows.map { it.reading.v1 }.average().roundToLong().toDouble(),
                rows.mapNotNull { it.reading.v2 }.takeIf { it.isNotEmpty() }?.average()?.roundToLong()?.toDouble(),
                rows.mapNotNull { it.reading.quality }.takeIf { it.isNotEmpty() }?.average()?.roundToLong()?.toInt(),
            )
        val hi = rows.maxBy { it.reading.v1 }.reading
        val lo = rows.minBy { it.reading.v1 }.reading
        val at = TIME_OUT.format(Instant.ofEpochMilli(last.takenAt).atZone(zone))
        return "$name: ${rows.size} readings; latest ${f(last.reading)} at $at (${last.source}); average ${f(avg)}; " +
            "highest ${f(hi)}; lowest ${f(lo)}"
    }
}
