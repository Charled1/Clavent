package dev.clavent.chat

import dev.clavent.engine.FailoverReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Stitch 32: the failover history store — labels/reason kinds in JSON (UsageStore pattern), kept seven days. */
class FailoverHistoryStoreTest {
    private val dir = Files.createTempDirectory("failover-history").toFile()
    private var clock = T0

    private fun store(name: String) = FailoverHistoryStore(File(dir, name)) { clock }

    private fun event(
        at: Long,
        from: String = "prov-a/model-a",
        to: String = "prov-b/model-b",
        reason: FailoverReason = FailoverReason.RATE_LIMIT,
    ) = FailoverHistoryStore.Event(at, from, to, reason)

    @Test fun `record then recent returns newest first and respects the limit`() {
        val s = store("h1.json")
        s.record(event(T0))
        s.record(event(T0 + 1_000, to = "prov-c/model-c", reason = FailoverReason.AUTH))
        s.record(event(T0 + 2_000))
        val recent = s.recent(3)
        assertEquals(listOf(T0 + 2_000, T0 + 1_000, T0), recent.map { it.at })
        assertEquals("prov-c/model-c", recent[1].toLabel)
        assertEquals(FailoverReason.AUTH, recent[1].reason)
        assertEquals(listOf(T0 + 2_000), s.recent(1).map { it.at })
    }

    @Test fun `events survive a new store instance as labels and a reason kind`() {
        val f = File(dir, "h2.json")
        store("h2.json").record(event(T0))
        val reopened = FailoverHistoryStore(f) { clock }
        assertEquals(listOf(event(T0)), reopened.recent(3))
        val text = f.readText()
        assertTrue(text.contains("prov-a/model-a"))
        assertTrue(text.contains("RATE_LIMIT"))
        assertFalse("never error text or content", text.contains("error"))
    }

    @Test fun `only the newest twenty events are kept`() {
        val s = store("h3.json")
        (0 until 25).forEach { i -> s.record(event(T0 + i * 1_000L)) }
        val recent = s.recent(30)
        assertEquals(20, recent.size)
        assertEquals(T0 + 24_000, recent.first().at)
        assertEquals(T0 + 5_000, recent.last().at)
    }

    @Test fun `events older than seven days are pruned on record and on read`() {
        val s = store("h4.json")
        s.record(event(T0))
        clock = T0 + 8 * DAY_MS
        assertTrue("aged out even before the next record", s.recent(3).isEmpty())
        s.record(event(clock, to = "prov-c/model-c"))
        assertEquals(listOf(clock), s.recent(3).map { it.at })
    }

    @Test fun `record writes atomically and leaves no tmp behind`() {
        val f = File(dir, "h5.json")
        store("h5.json").record(event(T0))
        assertTrue(f.exists())
        assertFalse(File(dir, "h5.json.tmp").exists())
        assertEquals(1, FailoverHistoryStore(f) { clock }.recent(3).size)
    }

    @Test fun `broken file is moved aside as bak and reads empty`() {
        val f = File(dir, "h6.json")
        f.writeText("not json")
        val s = FailoverHistoryStore(f) { clock }
        assertTrue(s.recent(3).isEmpty())
        assertFalse(f.exists())
        assertTrue(File(dir, "h6.json.bak").exists())
        // The next record starts a fresh file.
        s.record(event(T0))
        assertEquals(1, s.recent(3).size)
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val DAY_MS = 86_400_000L
    }
}
