package dev.clavent.engine

import dev.clavent.futures.FuturesSettingsTest
import dev.clavent.ui.thinkWord
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** What each model can be told about thinking is kept for when the engine is stopped. */
class ThinkLevelBookTest {
    private val prefs = FuturesSettingsTest.FakePrefs()
    private val route = DshRoute("a", "m1", "medium")

    @Test fun `the engine's word stays after a restart and a silent model keeps the old one`() {
        val book = ThinkLevelBook(prefs)
        runBlocking {
            book.learn(listOf(route)) { mapOf("a/m1" to ThinkLevels(listOf("low", "max"), "max")) }
            book.learn(listOf(route)) { emptyMap() }
        }
        assertEquals(listOf("low", "max"), ThinkLevelBook(prefs).all.value.of(route).ids)
        assertEquals(ThinkLevels.UNKNOWN, book.all.value.of(DshRoute("a", "other")))
    }

    @Test fun `a talk thinks briefly but never longer than the chat was told to`() {
        val levels = ThinkLevels(listOf("minimal", "low", "medium", "high"))
        assertEquals("low", levels.brief("high"))
        assertEquals("low", levels.brief(null))
        assertEquals("minimal", levels.brief("minimal"))
        assertEquals("max", ThinkLevels(listOf("max")).brief("max"))
    }

    @Test fun `many models are asked in parts and each once`() {
        val asked = mutableListOf<Int>()
        val routes = (1..150).map { DshRoute("a", "m$it") }
        runBlocking {
            ThinkLevelBook(prefs).learn(routes + routes) {
                asked += it.size
                emptyMap()
            }
        }
        assertEquals(listOf(100, 50), asked)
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
