package dev.clavent.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** D.13: which branch actions a user message offers, the branch's name, and its copied log. */
class BranchingTest {
    @get:Rule val tmp = TemporaryFolder()

    private val withId = ChatItem.User("k", "t", messageId = "m1")
    private val noId = ChatItem.User("k", "t")

    @Test fun `dsh message with id can edit and last can retry`() {
        assertEquals(BranchActions(edit = true, retry = true, enabled = true), branchActions(withId, isLastUser = true, busy = false, dsh = true))
    }

    @Test fun `not last cannot retry`() {
        val a = branchActions(withId, isLastUser = false, busy = false, dsh = true)
        assertTrue(a.edit)
        assertFalse(a.retry)
    }

    @Test fun `no id cannot branch`() {
        val a = branchActions(noId, isLastUser = true, busy = false, dsh = true)
        assertFalse(a.edit)
        assertFalse(a.retry)
    }

    @Test fun `legacy engine cannot branch`() {
        assertFalse(branchActions(withId, isLastUser = true, busy = false, dsh = false).edit)
    }

    @Test fun `busy disables`() {
        assertFalse(branchActions(withId, isLastUser = true, busy = true, dsh = true).enabled)
    }

    @Test fun `first message branch starts empty`() {
        // The engine answers inherited = 0 for the first message; the app still offers the edit and opens an empty branch.
        assertTrue(branchActions(withId, isLastUser = false, busy = false, dsh = true).edit)
    }

    @Test fun `branch title uses source name`() {
        assertEquals("Plan (dal)", branchTitle("Plan", "ilk soru") { "$it (dal)" })
    }

    @Test fun `branch title falls back`() {
        assertEquals("ilk soru (dal)", branchTitle(null, "ilk soru") { "$it (dal)" })
        assertEquals("ilk soru (dal)", branchTitle(" ", "ilk soru") { "$it (dal)" })
    }

    private fun ev(
        type: String,
        seq: Long,
    ) = buildJsonObject {
        put("type", type)
        put("seq", seq)
    }

    @Test fun `copyPrefix keeps inherited events then closers`() {
        val dir = File(tmp.root, "log")
        val h = DshHistory(dir)
        (0L..5L).forEach { h.append("s", ev("x", it)) }
        h.copyPrefix("s", "c", inherited = 3, closers = listOf(ev("turn/end", 4)))
        val seqs = File(dir, "c.jsonl").readLines().map { Json.parseToJsonElement(it).jsonObject["seq"]!!.jsonPrimitive.content.toLong() }
        assertEquals(listOf(0L, 1L, 2L, 4L), seqs)
        assertTrue(h.has("c"))
    }

    @Test fun `copyPrefix of nothing writes no log`() {
        val h = DshHistory(File(tmp.root, "log"))
        h.append("s", ev("x", 0))
        h.copyPrefix("s", "c", inherited = 0, closers = emptyList())
        assertFalse(h.has("c"))
    }

    @Test
    fun `an edit belongs to the chat it started in`() {
        assertEquals("m1", editTarget("m1", editingSession = "s1", openSession = "s1"))
        assertEquals(null, editTarget("m1", editingSession = "s1", openSession = "s2"))
        assertEquals(null, editTarget("m1", editingSession = null, openSession = null))
        assertEquals(null, editTarget(null, editingSession = "s1", openSession = "s1"))
    }
}
