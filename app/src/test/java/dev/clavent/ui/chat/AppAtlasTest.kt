package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tasarım 5 · uygulama haritası: installed apps by use, 24 at most, no banks, one example request per turn. */
class AppAtlasTest {
    private fun app(p: String, l: String) = AppAtlas.App(p, l)

    @Test fun mostUsedFirstThenByNameWithoutBanksOrItself() {
        val apps = listOf(app("b.bank", "Banka"), app("z.zoo", "Zoo"), app("a.ali", "Ali"), app("y.tube", "YouTube"), app("me", "Orion"))
        val out = AppAtlas.pick(apps, mapOf("y.tube" to 50L, "z.zoo" to 5L, "b.bank" to 999L), blocked = { it == "b.bank" }, self = "me")
        assertEquals(listOf("y.tube", "z.zoo", "a.ali"), out.map { it.pkg })
    }

    @Test fun atMostTwentyFourSplitIntoTwoRings() {
        val apps = (1..40).map { app("p$it", "App %02d".format(it)) }
        val out = AppAtlas.pick(apps, emptyMap(), blocked = { false }, self = "me")
        assertEquals(24, out.size)
        assertEquals(8 to 16, AppAtlas.rings(24))
        assertEquals(5 to 0, AppAtlas.rings(5))
        assertEquals(8 to 2, AppAtlas.rings(10))
    }

    @Test fun eachTurnLightsTheNextNodeAndItsExampleRotates() {
        assertEquals(0, AppAtlas.lit(0, 24))
        assertEquals(1, AppAtlas.lit(25, 24))
        assertEquals(-1, AppAtlas.lit(3, 0))
        val ideas = listOf(IdeaEntry("video", listOf("y.tube"), "YouTube'da A"), IdeaEntry("video", listOf("y.tube"), "YouTube'da B"))
        assertEquals("YouTube'da A", AppAtlas.example(app("y.tube", "YouTube"), ideas, 0) { "$it aç" })
        assertEquals("YouTube'da B", AppAtlas.example(app("y.tube", "YouTube"), ideas, 1) { "$it aç" })
        assertEquals("Zoo aç", AppAtlas.example(app("z.zoo", "Zoo"), ideas, 0) { "$it aç" })
    }

    @Test fun typedTextLightsTheMatchingApp() {
        assertTrue(AppAtlas.matches("trendy", "Trendyol"))
        assertTrue(AppAtlas.matches("Trendyol'da kargom", "Trendyol"))
        assertFalse(AppAtlas.matches("t", "Trendyol"))
        assertFalse(AppAtlas.matches("hava", "Trendyol"))
    }

    // 2026-12-06 (user): Clavent throws stars at the app it picks; three stars leave one after another and land on it.
    @Test fun starsLeaveOrionOneAfterAnotherAndLandOnTheApp() {
        assertEquals(0f, AppAtlas.starProgress(0f, 0), 0.001f)
        assertEquals(1f, AppAtlas.starProgress(1f, 0), 0.001f)
        assertEquals(0f, AppAtlas.starProgress(0.1f, 2), 0.001f)
        assertEquals(1f, AppAtlas.starProgress(1f, AppAtlas.STARS - 1), 0.001f)
        assertTrue(AppAtlas.starProgress(0.4f, 0) > AppAtlas.starProgress(0.4f, 1))
    }

    @Test fun aStarStartsAtOrionAndEndsOnTheAppAlongACurve() {
        val (x0, y0) = AppAtlas.starAt(0f, 0, 100f, 0f)
        assertEquals(0f, x0, 0.01f)
        assertEquals(0f, y0, 0.01f)
        val (x1, y1) = AppAtlas.starAt(1f, 0, 100f, 0f)
        assertEquals(100f, x1, 0.01f)
        assertEquals(0f, y1, 0.01f)
        val (_, ym) = AppAtlas.starAt(0.5f, 0, 100f, 0f)
        assertTrue(kotlin.math.abs(ym) > 1f)
    }

    // 2026-12-06 (user): the band under the map shows only the picked app's ideas, e.g. YouTube → "YouTube'dan x izle".
    @Test fun theBandCarriesOnlyThePickedAppsIdeas() {
        val ideas = listOf(
            IdeaEntry("video", listOf("y.tube"), "YouTube'da A"),
            IdeaEntry("chat", listOf("w.app"), "WhatsApp'ta B"),
            IdeaEntry("video", listOf("y.tube"), "YouTube'da C"),
        )
        assertEquals(listOf(Idea("YouTube'da A", "y.tube"), Idea("YouTube'da C", "y.tube")), AppAtlas.band(app("y.tube", "YouTube"), ideas) { "$it aç" })
        assertEquals(listOf(Idea("Zoo aç", "z.zoo")), AppAtlas.band(app("z.zoo", "Zoo"), ideas) { "$it aç" })
    }

    @Test fun labelOnlyBanksAreExcludedEvenWhenPackageIsUnknown() {
        val apps = listOf(app("local.one", "My Bank"), app("local.two", "Takvim"))
        val picked = AppAtlas.pick(apps, mapOf("local.one" to 100L), blocked = { false }, self = "self")
        assertEquals(listOf("local.two"), picked.map { it.pkg })
    }

    @Test fun missingUsageUsesThePrototypeOrder() {
        val apps = listOf(app("a", "Ayarlar"), app("b", "Takvim"), app("c", "Mesajlar"))
        val picked = AppAtlas.pick(apps, emptyMap(), blocked = { false }, self = "self")
        assertEquals(listOf("c", "b", "a"), picked.map { it.pkg })
    }

    @Test fun firstTurnKeepsMapThroughToolsAndYieldsToTheAnswer() {
        val request = dev.clavent.chat.ChatItem.User("user", "Takvim")
        val tool = dev.clavent.chat.ChatItem.Tool("step", "app_open", "calendar")
        assertTrue(isAtlasTurn(listOf(request, tool)))
        val answer = dev.clavent.chat.ChatItem.Assistant("answer", "done")
        assertFalse(isAtlasTurn(listOf(request, tool, answer)))
        assertFalse(isAtlasTurn(listOf(request, request)))
    }
}
