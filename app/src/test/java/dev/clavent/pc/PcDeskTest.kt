package dev.clavent.pc

import dev.clavent.settings.ProviderSecrets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PcDeskTest {
    private val link = "clavent://pc?k=${"ab".repeat(32)}&p=8791&a=192.168.1.5&n=MASA"

    private class Kept : ProviderSecrets {
        val all = mutableMapOf<String, String>()

        override fun get(name: String) = all[name]

        override fun put(
            name: String,
            value: String?,
        ) {
            if (value == null) all.remove(name) else all[name] = value
        }

        override fun putSync(
            name: String,
            value: String?,
        ) = put(name, value)

        override fun has(name: String) = name in all

        override fun names(prefix: String) = all.keys.filter { it.startsWith(prefix) }
    }

    /** A computer that does every number once, as the real one does, and can lose its answer. */
    private class Computer : PcLine {
        val heard = mutableListOf<JsonObject>()
        val acted = mutableListOf<String>()
        var lose = 0
        var off = false
        private var n = 0L

        override fun ask(
            pair: PcPair,
            words: String,
        ): String {
            if (off) throw IOException("off")
            val said = Json.parseToJsonElement(words).jsonObject
            heard += said
            val what = said.getValue("do").jsonPrimitive.content
            val number = said["n"]?.jsonPrimitive?.content?.toLong()
            if (number != null && number > n) {
                n = number
                acted += what
            }
            if (lose > 0 && (number != null || what == "pair")) {
                lose--
                throw IOException("cut")
            }
            return if (what == "look" || what == "open") """{"ok":"done","name":"MASA","works":[{"id":5,"title":"İş","state":"asks"}],"yeni":1}""" else """{"ok":"done","name":"MASA"}"""
        }
    }

    private val secrets = Kept()
    private val computer = Computer()

    private fun desk() = PcDesk(secrets, "Telefonum", computer, Dispatchers.Unconfined)

    private suspend fun paired() =
        desk().also {
            it.offer(link)
            it.accept()
        }

    @Test
    fun `nothing is sent before the user says yes, and a lost first answer pairs the same phone again`() =
        runTest {
            val desk = desk()
            assertFalse(desk.offer("https://example.com"))
            assertTrue(desk.offer(link))
            assertTrue(computer.heard.isEmpty())
            computer.lose = 1
            desk.accept()
            assertTrue(desk.state.value.noPair)
            val first = secrets.all.size
            desk.accept()
            assertEquals(0, first)
            assertEquals("MASA", desk.state.value.pair?.name)
            assertNull(desk.state.value.offer)
            assertEquals(1, desk.state.value.view?.works?.size)
            // A new start of the app finds it again.
            assertEquals(desk.state.value.pair, desk().state.value.pair)
        }

    @Test
    fun `a yes whose receipt was lost is asked again with the same number and done once`() =
        runTest {
            val desk = paired()
            computer.lose = 2
            assertEquals(PcWord.DONE, desk.answer(PcAsk("card", "3-9", "?"), true, 5))
            assertEquals(listOf("card"), computer.acted)
            assertEquals(1, computer.heard.filter { "n" in it }.map { it["n"] }.toSet().size)
            assertEquals(3, computer.heard.count { "n" in it })
        }

    @Test
    fun `two taps on one question are one answer, and a cut line lets the user say it again`() =
        runTest {
            val desk = paired()
            val first = PcAsk("card", "3-9", "?")
            assertEquals(PcWord.DONE, desk.answer(first, true, 5))
            assertNull(desk.answer(first, true, 5))
            assertEquals(PcWord.DONE, desk.answer(first.copy(id = "3-10"), false, 5))
            computer.off = true
            val next = first.copy(id = "4-1")
            assertEquals(PcWord.UNSURE, desk.answer(next, true, 5))
            computer.off = false
            assertEquals(PcWord.DONE, desk.answer(next, true, 5))
            assertEquals(listOf("card", "card", "card"), computer.acted)
        }

    @Test
    fun `a line that stays cut says so, and the old order is not sent later`() =
        runTest {
            val desk = paired()
            computer.off = true
            assertEquals(PcWord.UNSURE, desk.stop(5))
            assertTrue(desk.state.value.away)
            computer.off = false
            assertEquals(PcWord.DONE, desk.say(5, "devam"))
            assertEquals(listOf("say"), computer.acted)
            // The number went to the disk before the order left.
            assertEquals(2L, desk().state.value.pair?.n)
        }

    @Test
    fun `a forgotten computer leaves no key`() =
        runTest {
            val desk = paired()
            desk.forget()
            assertTrue(secrets.all.isEmpty())
            val before = computer.heard.size
            desk.look()
            assertEquals(PcWord.GONE, desk.stop(0))
            assertEquals(before, computer.heard.size)
        }

    @Test
    fun `a question is told once, a finished job when it was seen at work`() {
        val watch = PcWatch()
        val ask = PcAsk("card", "1-1", "?")
        val done = PcWork(1, "Eski", state = "done")
        assertEquals(PcNews(1, emptyList()), watch.see(PcView(works = listOf(done, PcWork(2, "Yeni", state = "asks", asks = listOf(ask))))))
        assertEquals(PcNews(0, emptyList()), watch.see(PcView(works = listOf(done, PcWork(2, "Yeni", state = "asks", asks = listOf(ask))))))
        assertEquals(PcNews(0, listOf("Yeni")), watch.see(PcView(works = listOf(done, PcWork(2, "Yeni", state = "done")))))
        assertEquals(PcNews(0, emptyList()), watch.see(PcView(works = listOf(done, PcWork(2, "Yeni", state = "done")))))
    }
}
