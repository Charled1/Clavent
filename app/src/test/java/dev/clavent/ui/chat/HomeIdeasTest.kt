package dev.clavent.ui.chat

import dev.clavent.policy.Hardline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class HomeIdeasTest {
    private val yt = IdeaEntry("video", listOf("com.google.android.youtube"), "Open a lo-fi playlist on YouTube")
    private val x = IdeaEntry("news", listOf("com.twitter.android"), "Check today's trends on X")
    private val binance = IdeaEntry("finance", listOf("com.binance.dev"), "Check BTC price")

    private fun flat(
        entries: List<IdeaEntry>,
        installed: Set<String>,
        blocked: (String) -> Boolean = { Hardline.isFinancialApp(it, it) },
        seeds: List<Idea> = emptyList(),
    ) = HomeIdeas.arrange(entries, installed, blocked, seeds, Random(1), minLibrary = 0).flatten()

    @Test fun `only installed apps are shown`() {
        val ideas = flat(listOf(yt, x), setOf("com.google.android.youtube"))
        assertEquals(listOf(yt.text), ideas.map { it.text })
        assertEquals("com.google.android.youtube", ideas.single().packageName)
    }

    @Test fun `finance apps are filtered`() {
        assertTrue(flat(listOf(binance), setOf("com.binance.dev")).isEmpty())
    }

    @Test fun `exempt finance app is allowed`() {
        assertEquals(listOf(binance.text), flat(listOf(binance), setOf("com.binance.dev"), blocked = { false }).map { it.text })
    }

    @Test fun `no installed apps falls back to system seeds then empty`() {
        val seeds = listOf(Idea("Set an alarm for 7", null), Idea("Turn on Wi-Fi", null))
        val withSeeds = HomeIdeas.arrange(listOf(yt), emptySet(), { false }, seeds, Random(1))
        assertEquals(2, withSeeds.flatten().size)
        assertEquals(emptyList<List<Idea>>(), HomeIdeas.arrange(listOf(yt), emptySet(), { false }, emptyList(), Random(1)))
    }

    @Test fun `same scene never adjacent in a row`() {
        val entries =
            (1..4).map { IdeaEntry("video", listOf("com.google.android.youtube"), "yt $it") } +
                (1..4).map { IdeaEntry("news", listOf("com.twitter.android"), "x $it") }
        val sceneOf = entries.associate { it.text to it.scene }
        val rows =
            HomeIdeas.arrange(entries, setOf("com.google.android.youtube", "com.twitter.android"), { false }, emptyList(), Random(1), rows = 2)
        assertEquals(8, rows.flatten().size)
        rows.forEach { row -> row.zipWithNext().forEach { (a, b) -> assertTrue(sceneOf[a.text] != sceneOf[b.text]) } }
    }

    @Test fun `bundled tr and en lists parse and have at least 12 apps without finance packages`() {
        listOf("tr", "en").forEach { lang ->
            val entries = HomeIdeas.parse(File("src/main/assets/home_ideas/$lang.json").readText())
            val apps = entries.map { it.packages.first() }.toSet()
            assertTrue("$lang has ${apps.size} apps", apps.size >= 12)
            assertTrue(entries.flatMap { it.packages }.none { Hardline.isFinancialApp(it, it) })
            assertTrue(entries.all { it.text.isNotBlank() })
        }
    }

    @Test fun `broken json gives empty list`() {
        assertEquals(emptyList<IdeaEntry>(), HomeIdeas.parse("{not json"))
    }
}
