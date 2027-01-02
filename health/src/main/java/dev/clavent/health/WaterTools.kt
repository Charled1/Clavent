package dev.clavent.health

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import java.time.Instant
import java.time.ZoneId

fun waterTools(
    repo: HealthRepo,
    prefs: HealthPrefs,
    clock: () -> Long = System::currentTimeMillis,
    zone: ZoneId = ZoneId.systemDefault(),
    modelMayRead: () -> Boolean,
): List<PhoneTool> = listOf(WaterAskTool(repo, prefs, clock, zone, modelMayRead))

private class WaterAskTool(
    private val repo: HealthRepo,
    private val prefs: HealthPrefs,
    private val clock: () -> Long,
    private val zone: ZoneId,
    private val modelMayRead: () -> Boolean,
) : SimpleTool(
        "health_water_ask",
        "health",
        Risk.WRITE,
        "The phone's own water questions: a notification at the times the user usually drinks and, on a day that looks short, " +
            "one in the evening. Without enabled it tells whether they are on and when they come; enabled turns them on or off. " +
            "The times are learned from the user's records and cannot be set. To write down water the user says they drank, use health_record.",
        { boolean("enabled", "true or false to switch the questions; leave out to only read") },
    ) {
    override suspend fun run(args: Args): ToolResult {
        if (!prefs.tracked(HealthMetric.WATER)) return ToolResult("NOT_TRACKED: the user does not track water.", Effect.FAILED)
        val want = args.bool("enabled")
        val changed = want != null && want != prefs.waterAsk()
        if (changed) prefs.setWaterAsk(want == true)
        val now = clock()
        val rows = repo.between(HealthMetric.WATER, now - (WaterPlan.LEARN_DAYS + 1) * DAY_MS, now)
        val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val times = WaterPlan.times(rows, day, zone).joinToString { "%02d:%02d".format(java.util.Locale.ROOT, it / 60, it % 60) }
        val usual = WaterPlan.usual(rows, day, zone)
        // The usual day is worked out from the user's records, so it follows the health switch.
        val amount = if (HealthShare.closed(modelMayRead)) "" else usual?.let { " Usual day: $it glasses of 250 ml." } ?: NOT_YET
        return ToolResult(
            (if (prefs.waterAsk()) "Water questions are on, today at $times." else "Water questions are off.") + amount,
            if (changed) Effect.CHANGED else Effect.NO_CHANGE,
        )
    }

    private companion object {
        const val DAY_MS = 86_400_000L
        const val NOT_YET = " Not enough written days for a usual amount yet."
    }
}
