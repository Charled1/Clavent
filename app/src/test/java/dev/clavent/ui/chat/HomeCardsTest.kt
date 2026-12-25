package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Tasarım 5 · ana sayfa: the chosen default cards,
 * toggled on/off (at most 12), the order never changes.
 */
class HomeCardsTest {
    @Test fun theDefaultIsTheNineChosenAreasPlusTheMiniApps() {
        assertEquals(
            listOf(
                "budget", "futures", "health", "sports", "goals", "tasks", "lists", "memory", "invest",
                "miniapps",
            ),
            HomeCards.visible(HomeCards.decode(null)),
        )
    }

    @Test fun turnedOnCardsKeepTheFixedOrder() {
        val on = HomeCards.toggle(HomeCards.toggle(setOf("memory", "budget"), "calendar"), "futures")
        assertEquals(listOf("budget", "futures", "memory", "calendar"), HomeCards.visible(on))
    }

    @Test fun aCardTurnsOffAndUnknownKeysAreDropped() {
        assertEquals(setOf("budget"), HomeCards.toggle(setOf("budget", "lists"), "lists"))
        assertEquals(setOf("budget", "health"), HomeCards.decode("budget,eski,health"))
        assertEquals(setOf("budget", "health"), HomeCards.decode(HomeCards.encode(setOf("health", "budget"))))
    }

    @Test fun aChoiceSavedWithTheOldTodayPageGetsHedeflerInItsPlace() {
        assertEquals(listOf("budget", "goals"), HomeCards.visible(HomeCards.decode("budget,today")))
        assertEquals("the two app pages are one", listOf("miniapps"), HomeCards.visible(HomeCards.decode("apps,miniapps")))
        assertEquals("a choice without it is left alone", listOf("budget"), HomeCards.visible(HomeCards.decode("budget")))
    }

    @Test fun anEmptySavedChoiceStaysEmpty() {
        assertEquals(emptySet<String>(), HomeCards.decode(""))
    }

    @Test fun noMoreThanTwelveCards() {
        val many = (HomeCards.ALL + (1..20).map { "x$it" }).toSet()
        val full = HomeCards.ALL.take(HomeCards.MAX).toSet()
        val extra = HomeCards.ALL.firstOrNull { it !in full }
        if (extra != null) assertEquals(full, HomeCards.toggle(full, extra))
        assertEquals(true, HomeCards.decode(many.joinToString(",")).size <= HomeCards.MAX)
    }
}
