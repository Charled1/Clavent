package dev.clavent.quick

import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.chat.JobInfo
import dev.clavent.ui.chat.WorkHead
import dev.clavent.ui.chat.displayText
import dev.clavent.ui.chat.messageFiles
import org.junit.Assert.assertEquals
import org.junit.Test

/** The sheet over other apps, after the screenshot of 2026-12-25: thoughts, a raw file path and a double "stopped". */
class QuickSheetTest {
    private val note = "\n\n[Ek: /data/user/0/dev.clavent/files/home/uploads/1000363310.jpg]"
    private val user = ChatItem.User("u", "Bak$note", listOf("1000363310.jpg"))
    private val reply = ChatItem.Assistant("a", "Tamam")
    private val stopNote = ChatItem.Notice("n", "Durduruldu.")

    private fun tool(
        key: String,
        result: String? = null,
    ) = ChatItem.Tool(key, "browser_open", "", result)

    private fun summary(done: Int) = ChatItem.TaskSummary("s", emptyList(), done, 4, stopped = true, elapsedMs = 51_000)

    private fun rows(vararg items: ChatItem) = quickRows(items.toList(), "Durduruldu.", 8).map { it.key }

    @Test fun `only what was said is shown`() =
        assertEquals(
            listOf("u", "a"),
            rows(user, ChatItem.Reasoning("r", "x"), tool("t", "ok"), ChatItem.Assistant("i", "Bakıyorum", interim = true), reply),
        )

    private fun job(
        key: String,
        status: String,
    ) = ChatItem.Job(key, JobInfo(key, "bash", "ffmpeg -i a b", 0, status, null, null))

    @Test fun `commands do not pile up as rows, the one still running is what happens now`() {
        assertEquals(listOf("u"), rows(user, tool("t", "ok"), job("1", "completed"), job("2", "failed"), job("3", JobInfo.RUNNING)))
        assertEquals(R.string.say_cmd_media_now, runningCommand(listOf(user, job("1", "completed"), job("3", JobInfo.RUNNING)))?.now)
        assertEquals(null, runningCommand(listOf(user, job("3", JobInfo.RUNNING), user.copy(key = "u2"))))
    }

    @Test fun `a stopped job says so once`() {
        assertEquals(listOf("u", "n"), rows(user, summary(0), stopNote))
        assertEquals(listOf("u", "s"), rows(user, summary(2), stopNote))
        assertEquals(listOf("u", "s"), rows(user, summary(0)))
        assertEquals(listOf("u", "n"), rows(user, stopNote))
    }

    @Test fun `the small sheet keeps the newest rows`() = assertEquals(listOf("8", "9"), quickRows((0..9).map { ChatItem.Assistant("$it", "x") }, "", 2).map { it.key })

    @Test fun `a locked phone shows only the last question and its answer`() {
        val next = user.copy(key = "u2")
        assertEquals(listOf("u2", "a2"), lockedRows(listOf(user, reply, next, reply.copy(key = "a2"))).map { it.key })
        assertEquals(listOf("a"), lockedRows(listOf(reply)).map { it.key })
        assertEquals(emptyList<String>(), lockedRows(emptyList()).map { it.key })
    }

    @Test fun `the head follows the steps of this turn only`() {
        val items = listOf(user, tool("old", "ok"), reply, user.copy(key = "u2"), tool("new"), user.copy(key = "q", queued = true))
        assertEquals(listOf("new"), turnTools(items).map { it.key })
    }

    @Test fun `the face matches the sentence`() {
        assertEquals(BubbleMood.IDLE, quickMood(busy = false, WorkHead.Waiting))
        assertEquals(BubbleMood.WAITING, quickMood(busy = true, WorkHead.Waiting))
        assertEquals(BubbleMood.THINKING, quickMood(busy = true, WorkHead.Thinking))
    }

    @Test fun `a file is shown by itself, never as its path`() {
        assertEquals("Bak", displayText(user.text) { it })
        assertEquals("", displayText(note) { it })
        assertEquals(listOf("1000363310.jpg"), messageFiles(emptyList(), user.text))
        assertEquals(listOf("a.pdf"), messageFiles(listOf("a.pdf"), user.text))
    }

    @Test fun `what the user typed in square brackets stays`() = assertEquals("[Ek: fatura] ne demek?", displayText("[Ek: fatura] ne demek?") { it })
}
