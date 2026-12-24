package dev.clavent.ui.futures

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** B.11c (emulator images 17-18): Journal was blank and Lessons only zero counters; an empty tab says why. */
class FuturesEmptyStateTest {
    @Test
    fun `nothing traded yet is an empty journal and empty lessons`() {
        assertTrue(journalEmpty(emptyList(), emptyList(), emptyList()))
        assertTrue(lessonsEmpty(emptyList(), emptyList(), emptyList()))
    }

    @Test
    fun `a progress line needs two points`() {
        assertFalse(showsProgress(listOf(0.0)))
        assertTrue(showsProgress(listOf(0.0, 1.5)))
    }

    @Test
    fun `the empty texts exist in both languages`() {
        listOf("values", "values-tr").forEach { dir ->
            val xml = File("src/main/res/$dir/strings.xml").readText()
            listOf("futures_journal_empty", "futures_lessons_empty").forEach { assertTrue("$dir $it", xml.contains("name=\"$it\"")) }
        }
    }
}
