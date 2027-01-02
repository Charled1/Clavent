package dev.clavent.engine

import dev.clavent.ui.thinkWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** What each model can be told about thinking is kept for when the engine is stopped. */
class ThinkLevelBookTest {
    @Test fun defaultLevelsOfferOnlySupportedChoices() {
        assertEquals(listOf("low", "medium", "high"), ThinkLevels.UNKNOWN.ids)
        assertEquals("low", ThinkLevels.UNKNOWN.brief("high"))
    }

    @Test fun `a talk thinks briefly but never longer than the chat was told to`() {
        val levels = ThinkLevels(listOf("minimal", "low", "medium", "high"))
        assertEquals("low", levels.brief("high"))
        assertEquals("low", levels.brief(null))
        assertEquals("minimal", levels.brief("minimal"))
        assertEquals("max", ThinkLevels(listOf("max")).brief("max"))
    }

    @Test fun `a level the model lacks counts as none chosen`() {
        val levels = ThinkLevels(listOf("low", "high"))
        assertEquals("high", levels.fitting("high"))
        assertEquals("", levels.fitting("medium"))
        assertEquals("", levels.fitting(null))
    }

    @Test fun `every level the engine names has words`() {
        val engine = listOf("minimal", "low", "medium", "high", "xhigh", "max", "ultra", "adaptive", "enabled", "disabled", "none", "")
        engine.forEach { assertNotNull(it, thinkWord(it)) }
    }
}
