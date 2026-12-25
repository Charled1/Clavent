package dev.clavent.sports

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import kotlinx.serialization.Serializable

@Serializable
data class LeagueRules(
    val win: Int,
    val draw: Int,
    val loss: Int,
    val qualify: Int? = null,
    val relegate: Int? = null,
) {
    fun valid() =
        win in 1..10 && draw in 0..win && loss in 0..draw &&
            (qualify == null || qualify in 1..99) && (relegate == null || relegate in 1..99) &&
            (qualify == null || relegate == null || qualify < relegate)
}

data class Projection(val name: String, val points: Int, val rank: String)

/** Only the selected club changes. Without a verified tie-break, show the entire rank range. */
fun Standings.project(
    teamId: String,
    rules: LeagueRules?,
    result: Int,
): Projection? {
    if (rules == null || !rules.valid()) return null
    val team = rows.singleOrNull { it.teamId == teamId } ?: return null
    val delta = listOf(rules.win, rules.draw, rules.loss).getOrNull(result - 1) ?: return null
    val points = team.points.toIntOrNull()?.takeIf { it <= Int.MAX_VALUE - delta }?.plus(delta) ?: return null
    val rest = rows.filter { it.group == team.group && it.teamId != teamId }.map { it.points.toIntOrNull() ?: return null }
    val first = 1 + rest.count { it > points }
    val last = first + rest.count { it == points }
    return Projection(team.name, points, if (first == last) first.toString() else "$first–$last")
}

internal class WhatIfTool(
    private val hub: SportsHub,
) : SimpleTool(
        "sports_what_if",
        "sports",
        Risk.READ,
        "Project one club's points and rank, other clubs unchanged. Uses saved league rules. Ties yield a range.",
        {
            string("league", "League id", required = true)
            string("team_id", "Team id from sports_standings", required = true)
            string("result", "Scenario", enum = listOf("win", "draw", "loss"), required = true)
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val league =
            hub.visibleLeagues().find { it.id == args.reqStr("league") }
                ?: return ToolResult("League unavailable.", Effect.FAILED)
        val rules = hub.prefs.rules(league.id) ?: return ToolResult("League rules unavailable.", Effect.NO_CHANGE)
        val result = listOf("win", "draw", "loss").indexOf(args.reqStr("result")) + 1
        val projection =
            hub.standings(league).getOrNull()?.project(args.reqStr("team_id"), rules, result)
                ?: return ToolResult("Table or points unavailable.", Effect.FAILED)
        return ToolResult(untrusted("sports", "${projection.name}: ${projection.points} pts, rank ${projection.rank}, other teams unchanged."), Effect.NO_CHANGE)
    }
}
