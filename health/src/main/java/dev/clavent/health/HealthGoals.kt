package dev.clavent.health

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import java.time.ZoneId

/** The metrics that take a lifestyle goal (ADR-0045 user decision): water, steps, sleep. Never a medical target. */
val GOAL_METRICS = listOf(HealthMetric.WATER, HealthMetric.STEPS, HealthMetric.SLEEP)

object GoalMath {
    const val WATER_ML_PER_KG = 35.0
    const val SLEEP_MIN = 420.0
    private const val DAY_MS = 86_400_000L

    /**
     * Water: latest weight × 35 ml, down to whole glasses (250 ml). Steps: the last 14 days' daily average (the day's
     * highest count, today left out because it is not over) plus 500, to the next 500; raised a step at a time, not jumped. Sleep: 7 hours. Null without data
     * or for other metrics.
     */
    suspend fun suggest(
        m: HealthMetric,
        repo: HealthRepo,
        now: Long,
        zone: ZoneId,
    ): Double? =
        when (m) {
            HealthMetric.WATER -> repo.latest(HealthMetric.WEIGHT)?.let { Math.floor(it.reading.v1 * WATER_ML_PER_KG / 250.0) * 250.0 }
            HealthMetric.STEPS -> {
                val days = (HealthDay.byDay(repo.between(HealthMetric.STEPS, now - 15 * DAY_MS, now), zone) - today(now, zone)).filterKeys { it >= today(now, zone).minusDays(14) }.values
                if (days.isEmpty()) null else Math.ceil((days.average() + 500.0) / 500.0) * 500.0
            }
            HealthMetric.SLEEP -> SLEEP_MIN
            else -> null
        }

    private fun today(
        now: Long,
        zone: ZoneId,
    ) = HealthDay.of(now, zone)
}

fun goalTools(
    repo: HealthRepo,
    prefs: HealthPrefs,
    clock: () -> Long = System::currentTimeMillis,
    zone: ZoneId = ZoneId.systemDefault(),
    modelMayRead: () -> Boolean,
): List<PhoneTool> = listOf(GoalProposeTool(repo, prefs, clock, zone, modelMayRead))

private class GoalProposeTool(
    private val repo: HealthRepo,
    private val prefs: HealthPrefs,
    private val clock: () -> Long,
    private val zone: ZoneId,
    private val modelMayRead: () -> Boolean,
) : SimpleTool(
        "health_goal_propose",
        "health",
        Risk.WRITE,
        "Suggest a daily lifestyle goal: water (ml), steps or sleep (minutes). It appears on Health › Today for the user " +
            "to accept or change; it never becomes the goal by itself. Without value the phone's rule is used: water = " +
            "weight × 35 ml, steps a little above the 14-day average, sleep 7 h. Lifestyle only, never a medical target.",
        {
            string("metric", "water, steps or sleep", required = true, enum = GOAL_METRICS.map { it.key })
            integer("value", "Optional: your own suggestion in ml, steps or minutes")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val m = HealthMetric.byKey(args.reqStr("metric"))?.takeIf { it in GOAL_METRICS } ?: return ToolResult("metric must be water, steps or sleep", Effect.FAILED)
        if (!prefs.tracked(m)) return ToolResult("NOT_TRACKED: the user does not track ${m.key}.", Effect.FAILED)
        val own = args.int("value")?.takeIf { it > 0 }?.toDouble()
        val value =
            own ?: GoalMath.suggest(m, repo, clock(), zone)
                ?: return ToolResult("No data to base a ${m.key} goal on yet (water needs a weight, steps a few days of counts).", Effect.FAILED)
        prefs.setProposal(m, value)
        // The phone's own suggestion says the weight or the steps it was made of.
        val shown = if (own == null && HealthShare.closed(modelMayRead)) "" else " ${value.toLong()} ${m.unit}"
        return ToolResult("Suggested ${m.key} goal$shown; it waits on Health › Today for the user to accept or change.", Effect.CHANGED)
    }
}
