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

    @Test fun atMostTwentyFour() {
        val apps = (1..40).map { app("p$it", "App %02d".format(it)) }
        val out = AppAtlas.pick(apps, emptyMap(), blocked = { false }, self = "me")
        assertEquals(24, out.size)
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

    // 2026-12-06 (user): Clavent throws stars at the app it picks; three stars leave one after another and land on it.
    
    // 2026-12-06 (user): the band under the map shows only the picked app's ideas, e.g. YouTube → "YouTube'dan x izle".
    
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

    }
