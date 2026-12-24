package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/** E13: one card per background job, updated in place. */
class ChatJobItemsTest {
    private val running = JobInfo("j1", "bash", "npm test", 1000, JobInfo.RUNNING, null, null)
    private var n = 0

    private fun key() = "k${n++}"

    @Test
    fun `a settled job updates its card in place`() {
        val a = upsertJob(listOf(ChatItem.Assistant("a", "hi")), running, ::key)
        val b = upsertJob(a + ChatItem.Assistant("b", "more"), running.copy(status = "completed", finishedAt = 3000), ::key)
        assertEquals(3, b.size)
        val card = b[1] as ChatItem.Job
        assertEquals("completed", card.info.status)
        assertEquals((a[1] as ChatItem.Job).key, card.key)
    }

    @Test
    fun `a settled job never seen running still gets one card`() {
        val out = upsertJob(emptyList(), running.copy(status = "killed", finishedAt = 2000), ::key)
        assertEquals(listOf("killed"), out.filterIsInstance<ChatItem.Job>().map { it.info.status })
    }

    @Test
    fun `running jobs are counted per chat`() {
        val items = upsertJob(upsertJob(emptyList(), running, ::key), running.copy(id = "j2", status = "completed"), ::key)
        assertEquals(1, runningJobs(items).size)
    }
}
