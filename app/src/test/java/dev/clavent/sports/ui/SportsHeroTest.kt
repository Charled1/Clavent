package dev.clavent.sports.ui

import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.Side
import dev.clavent.sports.Sport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 2.0 Spor (Stitch 16): live heroes, team initials and the screen wiring over them. */
class SportsHeroTest {
    private fun game(
        id: String,
        state: GameState,
        homeAbbr: String = "HOM",
        homeName: String = "Home",
    ) = Game(
        id,
        "tur.1",
        Sport.FOOTBALL,
        0L,
        state,
        "",
        Side("h", homeName, homeAbbr, null),
        Side("a", "Away", "AWY", null),
    )

    @Test
    fun `live heroes are the live games in board order`() {
        val games =
            listOf(
                game("g1", GameState.POST),
                game("g2", GameState.LIVE),
                game("g3", GameState.PRE),
                game("g4", GameState.LIVE),
            )
        assertEquals(listOf("g2", "g4"), liveHeroIds(games))
        assertEquals(emptyList<String>(), liveHeroIds(games.filter { it.state != GameState.LIVE }))
    }

    @Test
    fun `team initials come from the first two words`() {
        assertEquals("G", teamInitials("Galatasaray"))
        assertEquals("RM", teamInitials("Real Madrid"))
        assertEquals("AE", teamInitials("Anadolu Efes"))
        assertEquals("F", teamInitials("  Fenerbahçe  "))
        assertEquals("", teamInitials(""))
    }

    @Test
    fun `side circle prefers the source abbreviation`() {
        assertEquals("GS", sideAbbr(Side("h", "Galatasaray", "GS", null)))
        assertEquals("G", sideAbbr(Side("h", "Galatasaray", "", null)))
    }

    @Test
    fun `sports keeps its tabs, sport toggles and game sheet`() {
        val src = File("src/main/java/dev/clavent/sports/ui/SportsScreen.kt").readText()
        listOf(
            "segmentedTabs(",
            "sportPills(",
            "liveHeroCard(",
            "liveHero(",
            "comingRows(",
            "comingRow(",
            "followedTeamsRow(",
            "R.string.sports_watch",
            "R.string.sports_unwatch",
            "GameSheet(",
            "TableTab(",
            "AllTab(",
            "sportName(",
            "visible",
        ).forEach { needle -> assertTrue(needle, src.contains(needle)) }
    }

    @Test
    fun `new sports strings exist in both languages`() {
        fun keys(dir: String) =
            Regex("""name="(sports_[a-z_]+)"""")
                .findAll(File("src/main/res/$dir/strings_sports.xml").readText())
                .map { it.groupValues[1] }
                .toSet()
        val en = keys("values")
        val tr = keys("values-tr")
        listOf("sports_tomorrow", "sports_followed_section", "sports_vs").forEach {
            assertTrue(it, it in en && it in tr)
        }
    }
}
