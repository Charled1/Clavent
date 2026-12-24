package dev.clavent.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0046 / maket 3: Takip groups the favourite team's games first, then live, coming and finished. */
class SportsViewTest {
    private fun g(
        id: String,
        state: GameState,
        start: Long,
        home: String = "h$id",
    ) = Game(id, "tur.1", Sport.FOOTBALL, start, state, "", Side(home, home, home, null), Side("a$id", "a$id", "a$id", null))

    @Test
    fun `sections are favourite, live, coming, finished, empty ones left out`() {
        val games = listOf(g("1", GameState.POST, 1), g("2", GameState.LIVE, 2), g("3", GameState.PRE, 4), g("4", GameState.PRE, 3, home = "432"))
        val s = SportsView.sections(games) { it.has("432") }
        assertEquals(listOf(SportsView.Section.FAVORITE, SportsView.Section.LIVE, SportsView.Section.COMING, SportsView.Section.DONE), s.map { it.first })
        assertEquals(listOf("4"), s[0].second.map { it.id })
        assertEquals(listOf("3"), s[2].second.map { it.id })
        assertTrue(SportsView.sections(listOf(g("1", GameState.PRE, 1))) { false }.map { it.first } == listOf(SportsView.Section.COMING))
    }

    @Test
    fun `the sport picker shows only with more than one sport on`() {
        assertFalse(SportsView.showPicker(listOf(Sport.FOOTBALL)))
        assertTrue(SportsView.showPicker(listOf(Sport.FOOTBALL, Sport.BASKETBALL)))
    }
}
