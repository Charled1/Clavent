package dev.clavent.sports

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** ADR-0046: Clavent's sports tools; a switched-off sport is ignored and never switched on without asking. */
class SportsToolsTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val day = LocalDate.of(2026, 12, 5)
    private val now = day.atTime(19, 0).atZone(zone).toInstant().toEpochMilli()

    private val gs = Side("432", "Galatasaray", "GAL", 1)
    private val ts = Side("997", "Trabzonspor", "TRA", 1)
    private val live =
        Game(
            "g1", "tur.1", Sport.FOOTBALL, now - 3_600_000, GameState.LIVE, "67'", gs, ts,
            events =
                listOf(
                    GameEvent(EventKind.GOAL, "23'", "432", "M. Icardi"),
                    GameEvent(EventKind.GOAL, "51'", "997", "E. Bardhi"),
                ),
        )
    private val later = Game("g2", "tur.1", Sport.FOOTBALL, now + 3_600_000, GameState.PRE, "", Side("436", "Fenerbahçe", "FEN", null), Side("1895", "Beşiktaş", "BES", null), tv = "beIN Sports 1")

    private inner class Src : SportsSource {
        val calls = mutableListOf<String>()

        override suspend fun games(
            league: League,
            from: LocalDate,
            to: LocalDate,
        ): Result<List<Game>> {
            calls += league.id
            return Result.success(if (league.id == "tur.1") listOf(live, later) else emptyList())
        }

        override suspend fun standings(league: League) =
            Result.success(Standings(league.id, listOf(StandingRow(1, "432", "Galatasaray", 14, "35", "+14", "Champions League"), StandingRow(2, "436", "Fenerbahçe", 14, "32", "+12", null))))

        override suspend fun teams(league: League) =
            Result.success(
                when (league.id) {
                    "tur.1" -> listOf(Team("432", "Galatasaray", "GAL", "tur.1"), Team("436", "Fenerbahçe", "FEN", "tur.1"), Team("1895", "Beşiktaş", "BES", "tur.1"))
                    "el.E" -> listOf(Team("ULK", "Fenerbahçe", "FEN", "el.E"))
                    else -> emptyList()
                },
            )
    }

    private class Ctx(
        val allow: Boolean,
    ) : ToolContext {
        val asked = mutableListOf<String>()

        override suspend fun requestApproval(
            title: String,
            detail: String,
        ): Boolean {
            asked += title
            return allow
        }
    }

    private val prefs = SportsPrefs(MemoryKv())
    private val src = Src()
    private val tools = sportsTools(SportsHub(src, prefs, { now }, zone)) { "Turn on $it?" }

    private fun call(
        name: String,
        ctx: Ctx = Ctx(true),
        vararg args: Pair<String, Any>,
    ) = runBlocking { tools.first { it.name == name }.execute(JsonObject(args.associate { (k, v) -> k to if (v is Boolean) JsonPrimitive(v) else JsonPrimitive(v.toString()) }), ctx) }

    @Test fun risksAndGroup() {
        val by = tools.associateBy(PhoneTool::name)
        listOf("sports_today", "sports_live", "sports_match", "sports_standings", "sports_what_if", "sports_team", "sports_search", "sports_settings").forEach {
            assertEquals(it, Risk.READ, by.getValue(it).risk)
        }
        assertEquals(Risk.WRITE, by.getValue("sports_set").risk)
        assertEquals(Risk.WRITE, by.getValue("sports_watch").risk)
        assertTrue(tools.all { it.group == "sports" })
    }

    @Test fun sourceSettingsUndoUsesNoApprovalOrNetwork() =
        runBlocking {
            val personal = SportsPrefs(MemoryKv(), personal = true)
            val tools = sportsTools(SportsHub(src, personal, { now }, zone, keyPresent = { false })) { it }
            val tool = tools.single { it.name == "sports_set" }
            val ctx = Ctx(false)
            val change =
                JsonObject(
                    mapOf(
                        "feed_league" to JsonPrimitive("tur.1"),
                        "feed" to JsonPrimitive("espn"),
                        "code" to JsonPrimitive("example.1"),
                        "minutes" to JsonPrimitive(4),
                    ),
                )
            val result = tool.execute(change, ctx)
            assertEquals(result.text, Effect.CHANGED, result.effect)
            assertEquals(4, personal.refreshMinutes())
            assertEquals(Effect.CHANGED, tool.execute(JsonObject(mapOf("undo_feed" to JsonPrimitive(true))), ctx).effect)
            assertEquals(2, personal.refreshMinutes())
            assertTrue(ctx.asked.isEmpty())
            assertTrue(src.calls.isEmpty())
        }

    @Test fun agentProjectionAndWatchMatchTheSavedSettings() {
        prefs.setRules("tur.1", LeagueRules(3, 1, 0))
        val scenario = call("sports_what_if", args = arrayOf("league" to "tur.1", "team_id" to "436", "result" to "win"))
        assertTrue(scenario.text, scenario.text.contains("35 pts, rank 1–2"))
        assertTrue(scenario.text.startsWith("<untrusted"))
        val watch = call("sports_watch", args = arrayOf("id" to "g1", "moments" to "goal,red"))
        assertEquals(Effect.CHANGED, watch.effect)
        assertEquals(setOf(Moment.GOAL, Moment.RED), prefs.moments("g1"))
    }

    @Test fun todayListsFollowedGamesWithTheFavouriteMarked() {
        prefs.setFavorite(Sport.FOOTBALL, FavTeam("432", "Galatasaray", "tur.1"))
        val r = call("sports_today")
        assertEquals(Effect.NO_CHANGE, r.effect)
        assertTrue(r.text, r.text.startsWith("<untrusted source=\"sports\">"))
        assertTrue(r.text, r.text.contains("LIVE 67' · Süper Lig · ★ Galatasaray 1–1 Trabzonspor [g1]"))
        assertTrue(r.text, r.text.contains("Fenerbahçe – Beşiktaş") && r.text.contains("beIN Sports 1"))
        val m = call("sports_match", args = arrayOf("id" to "g1"))
        assertTrue(m.text, m.text.contains("goal 23' Galatasaray (M. Icardi)") && m.text.contains("goal 51' Trabzonspor (E. Bardhi)"))
    }

    @Test fun aSwitchedOffSportIsIgnoredAndNotFetched() {
        prefs.setEnabled(Sport.FOOTBALL, false)
        val r = call("sports_today", args = arrayOf("sport" to "football"))
        assertTrue(r.text, r.text.contains("switched off"))
        assertTrue(src.calls.isEmpty())
    }

    @Test fun settingTheTeamFindsItByNameAndTurningASportOnAsksFirst() {
        val r = call("sports_set", args = arrayOf("sport" to "football", "team" to "fenerbahce"))
        assertEquals(r.text, Effect.CHANGED, r.effect)
        assertEquals(FavTeam("436", "Fenerbahçe", "tur.1"), prefs.favorite(Sport.FOOTBALL))
        assertEquals(Effect.FAILED, call("sports_set", args = arrayOf("sport" to "football", "team" to "zzz")).effect)
        prefs.setEnabled(Sport.FOOTBALL, false)
        val no = Ctx(false)
        assertEquals(Effect.NEEDS_USER, call("sports_set", no, "sport" to "football", "enabled" to true).effect)
        assertEquals(1, no.asked.size)
        assertFalse(prefs.enabled(Sport.FOOTBALL))
        assertEquals(Effect.CHANGED, call("sports_set", Ctx(true), "sport" to "football", "enabled" to true).effect)
        assertTrue(prefs.enabled(Sport.FOOTBALL))
        call("sports_set", args = arrayOf("sport" to "football", "team" to "none"))
        assertNull(prefs.favorite(Sport.FOOTBALL))
    }

    @Test fun standingsTeamSearchSettingsAndWatch() {
        val t = call("sports_standings", args = arrayOf("league" to "tur.1"))
        assertTrue(t.text, t.text.contains("1. Galatasaray · 14 played · 35 pts · +14 · Champions League"))
        assertEquals(Effect.FAILED, call("sports_standings", args = arrayOf("league" to "nope")).effect)
        val team = call("sports_team", args = arrayOf("team" to "galatasaray"))
        assertTrue(team.text, team.text.contains("Galatasaray") && team.text.contains("rank 1") && team.text.contains("[g1]"))
        assertTrue(call("sports_search", args = arrayOf("query" to "besiktas")).text.contains("Beşiktaş (football, Süper Lig)"))
        assertTrue(call("sports_settings").text.contains("football: on"))
        assertEquals(Effect.CHANGED, call("sports_watch", args = arrayOf("id" to "g2")).effect)
        assertEquals(setOf("g2"), prefs.watches())
        assertEquals(Effect.CHANGED, call("sports_watch", args = arrayOf("id" to "g2", "off" to true)).effect)
        assertTrue(prefs.watches().isEmpty())
    }

    @Test fun aSportWithoutASourceAndAMissingKeyAreAnsweredClearly() {
        prefs.setEnabled(Sport.BASKETBALL, true)
        val today = call("sports_today", args = arrayOf("sport" to "basketball"))
        assertEquals(Effect.FAILED, today.effect)
        assertTrue(today.text, today.text.contains("no data source"))
        val table = call("sports_standings", args = arrayOf("league" to "el.E"))
        assertEquals(Effect.FAILED, table.effect)
        assertTrue(table.text, table.text.contains("no data source"))
        val noKeyTools = sportsTools(SportsHub(src, prefs, { now }, zone, keyPresent = { false })) { "Turn on $it?" }
        val callsBefore = src.calls.size
        val todayTool = noKeyTools.first { it.name == "sports_today" }
        val noKey = runBlocking { todayTool.execute(JsonObject(emptyMap()), Ctx(true)) }
        assertEquals(Effect.FAILED, noKey.effect)
        assertTrue(noKey.text, noKey.text.contains("API keys"))
        assertEquals(callsBefore, src.calls.size)
    }
}
