package dev.clavent.chat

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Perf item 6: transcript pages walk the log backwards without gaps or duplicates. */
class DshHistoryPagingTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun dir() = File(tmp.root, "dsh-log")

    private fun userEvent(
        seq: Long,
        text: String,
    ) = buildJsonObject {
        put("type", "user/message")
        put("seq", seq)
        putJsonObject("data") {
            putJsonObject("source") { put("kind", "user") }
            put(
                "content",
                kotlinx.serialization.json.buildJsonArray {
                    add(
                        buildJsonObject {
                            put("type", "text")
                            put("text", text)
                        },
                    )
                },
            )
        }
    }

    private fun historyWithMessages(count: Int): DshHistory {
        val h = DshHistory(dir())
        (0 until count).forEach { i -> h.append("s", userEvent(i.toLong(), "msg-$i")) }
        return DshHistory(dir())
    }

    private fun texts(e: List<StreamEvent>): List<String> = e.mapNotNull { (it as? StreamEvent.UserText)?.text }

    @Test fun `tail page is the last events of the full transcript`() {
        val h = historyWithMessages(25)
        val full = texts(h.transcript("s"))
        val (page, cursor) = h.transcriptPage("s", -1L, 10)
        assertEquals(full.takeLast(10), texts(page))
        assertTrue(cursor != null)
    }

    @Test fun `walking older pages reassembles the full transcript in order`() {
        val h = historyWithMessages(25)
        val full = texts(h.transcript("s"))
        val pages = mutableListOf<List<String>>()
        var cursor: Long? = -1L
        var guard = 0
        while (cursor != null && guard++ < 20) {
            val (page, next) = h.transcriptPage("s", cursor, 10)
            pages += texts(page)
            cursor = next
        }
        assertEquals(full, pages.asReversed().flatten())
        assertEquals(full.distinct(), pages.asReversed().flatten())
        assertNull(cursor)
    }

    @Test fun `page of one walks to the start`() {
        val h = historyWithMessages(3)
        val first = h.transcriptPage("s", -1L, 1)
        assertEquals(listOf("msg-2"), texts(first.first))
        val second = h.transcriptPage("s", first.second!!, 1)
        assertEquals(listOf("msg-1"), texts(second.first))
        val third = h.transcriptPage("s", second.second!!, 1)
        assertEquals(listOf("msg-0"), texts(third.first))
        assertNull(third.second)
    }

    @Test fun `oversized page returns everything with no cursor`() {
        val h = historyWithMessages(4)
        val (page, cursor) = h.transcriptPage("s", -1L, 100)
        assertEquals(listOf("msg-0", "msg-1", "msg-2", "msg-3"), texts(page))
        assertNull(cursor)
    }

    @Test fun `missing and empty logs page to nothing`() {
        val h = historyWithMessages(0)
        val (missing, missingCursor) = h.transcriptPage("gone", -1L, 10)
        assertTrue(missing.isEmpty())
        assertNull(missingCursor)
        File(dir(), "empty.jsonl").apply { parentFile?.mkdirs() }.writeText("")
        val (empty, emptyCursor) = h.transcriptPage("empty", -1L, 10)
        assertTrue(empty.isEmpty())
        assertNull(emptyCursor)
    }

    @Test fun `cursor past the end clamps to the tail`() {
        val h = historyWithMessages(5)
        val (page, _) = h.transcriptPage("s", Long.MAX_VALUE, 2)
        assertEquals(listOf("msg-3", "msg-4"), texts(page))
    }
}
