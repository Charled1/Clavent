package dev.clavent.tools.system

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.shizuku.ShizukuState
import dev.clavent.tools.R
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** ADR-0048: screen time per app. Pure parts, kept apart from Android for tests. */
object UsageSummary {
    val RANGES = listOf("today", "yesterday", "week")

    data class Row(val pkg: String, val label: String, val foregroundMs: Long, val lastUsed: Long)

    /** UsageEvents.Event.ACTIVITY_RESUMED / ACTIVITY_PAUSED. */
    const val RESUMED = 1
    const val PAUSED = 2

    data class Ev(val pkg: String, val type: Int, val at: Long)

    /**
     * Screen time per app as resumed..paused spans inside [start, end), one app in front at a time (Orion t9: the
     * aggregated stats counted foreground-service time, so a day came out as 32 h). An app paused before any resume in the
     * window was in front from the start; one still resumed at the end counts up to [end]. pkg → (ms, last used).
     */
    fun foreground(
        events: List<Ev>,
        start: Long,
        end: Long,
    ): Map<String, Pair<Long, Long>> {
        val out = HashMap<String, Pair<Long, Long>>()
        val seen = HashSet<String>()

        fun add(
            pkg: String,
            from: Long,
            to: Long,
        ) {
            val (ms, _) = out[pkg] ?: (0L to 0L)
            out[pkg] = (ms + (to - from).coerceAtLeast(0)) to to
        }
        var cur: String? = null
        var since = start
        var cursor = start
        for (e in events.filter { it.at in start until end && (it.type == RESUMED || it.type == PAUSED) }.sortedBy { it.at }) {
            when (e.type) {
                RESUMED -> {
                    cur?.let { add(it, since, e.at) }
                    cur = e.pkg
                    since = e.at
                }
                PAUSED ->
                    if (cur == e.pkg) {
                        add(e.pkg, since, e.at)
                        cur = null
                    } else if (cur == null && e.pkg !in seen) {
                        add(e.pkg, cursor, e.at)
                    }
            }
            seen += e.pkg
            cursor = e.at
        }
        cur?.let { add(it, since, end) }
        return out
    }

    /** [start, end) in epoch millis for a range in the phone's own time zone; week = today and the six days before. */
    fun range(
        name: String,
        now: ZonedDateTime,
    ): Pair<Long, Long> {
        val midnight = now.toLocalDate().atStartOfDay(now.zone)
        val end = now.toInstant().toEpochMilli()
        return when (name) {
            "yesterday" -> midnight.minusDays(1).toInstant().toEpochMilli() to midnight.toInstant().toEpochMilli()
            "week" -> midnight.minusDays(6).toInstant().toEpochMilli() to end
            else -> midnight.toInstant().toEpochMilli() to end
        }
    }

    fun render(
        rows: List<Row>,
        range: String,
        limit: Int,
        zone: ZoneId,
    ): String {
        val used = rows.filter { it.foregroundMs > 0 }.sortedByDescending { it.foregroundMs }
        if (used.isEmpty()) return "No app was in the foreground $range."
        val clock = DateTimeFormatter.ofPattern(if (range == "week") "EEE HH:mm" else "HH:mm")
        val lines =
            used.take(limit).map {
                "- ${it.label} (${it.pkg}): ${duration(it.foregroundMs)}, last ${clock.format(Instant.ofEpochMilli(it.lastUsed).atZone(zone))}"
            }
        val more = (used.size - limit).takeIf { it > 0 }?.let { "\n($it more)" }.orEmpty()
        return "Screen time $range: ${duration(used.sumOf { it.foregroundMs })} across ${used.size} apps\n" + lines.joinToString("\n") + more
    }

    private fun duration(ms: Long): String {
        val min = ms / 60_000
        return if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
    }
}

/** Whether Android granted this app usage-stats access. */
fun usageAccessGranted(context: Context): Boolean {
    val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
    return runCatching {
        ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)
}

class UsageStatsTool(private val context: Context) : SimpleTool(
    "usage_stats",
    "apps",
    Risk.READ,
    "Screen time per app: total and the apps used most, for today, yesterday or the last 7 days. Needs usage access; " +
        "without it the tool says how to turn it on.\nPolicy: read runs directly (turning usage access on asks).",
    {
        string("range", "today (default), yesterday or week", enum = UsageSummary.RANGES)
        integer("limit", "How many apps, 1-30 (default 10)")
    },
) {
    override suspend fun run(
        args: Args,
        ctx: ToolContext,
    ): ToolResult {
        val range = args.str("range")?.takeIf { it in UsageSummary.RANGES } ?: "today"
        val limit = (args.int("limit") ?: 10).coerceIn(1, 30)
        if (!usageAccessGranted(context) && !grantWithShizuku(ctx)) {
            return ToolResult(
                "NO_PERMISSION: usage access is off. Ask the user to turn on Clavent in Settings › Usage access " +
                    "(Shizuku was not available or the user declined).",
                Effect.NEEDS_USER,
            )
        }
        val zone = ZoneId.systemDefault()
        val (start, end) = UsageSummary.range(range, ZonedDateTime.now(zone))
        val usm = context.getSystemService(UsageStatsManager::class.java)
        val pm = context.packageManager
        val events = ArrayList<UsageSummary.Ev>()
        val stream = usm.queryEvents(start, end)
        val e = android.app.usage.UsageEvents.Event()
        while (stream.hasNextEvent()) {
            stream.getNextEvent(e)
            if (e.eventType == UsageSummary.RESUMED || e.eventType == UsageSummary.PAUSED) events += UsageSummary.Ev(e.packageName, e.eventType, e.timeStamp)
        }
        val rows =
            UsageSummary.foreground(events, start, end).map { (pkg, v) ->
                val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
                UsageSummary.Row(pkg, label, v.first, v.second)
            }
        return ToolResult(untrusted("usage", UsageSummary.render(rows, range, limit, zone)), Effect.NO_CHANGE)
    }

    /** Only with Shizuku and the user's yes; never silently (ADR-0048). */
    private suspend fun grantWithShizuku(ctx: ToolContext): Boolean {
        if (ShizukuShell.refresh() != ShizukuState.READY) return false
        if (!ctx.requestApproval(context.getString(R.string.usage_access_title), context.getString(R.string.usage_access_detail))) return false
        runCatching { ShizukuShell.exec("cmd appops set ${context.packageName} GET_USAGE_STATS allow", 10_000) }
        return usageAccessGranted(context)
    }
}
