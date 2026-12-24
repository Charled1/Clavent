package dev.clavent.usage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

/** Q-5: the usage meter's storage seam — add, the two-week prune, and the broken-file .bak recovery. */
class UsageStoreTest {
    private val dir = Files.createTempDirectory("usage").toFile()

    @Test fun `add then day counts turns and tokens`() {
        val s = UsageStore(File(dir, "u1.json"))
        val now = System.currentTimeMillis()
        s.add(UsageStore.Entry(now, "opencode", "glm", 0.0, 500))
        s.add(UsageStore.Entry(now, "claude", "haiku", null, 300))
        val (turns, tokens) = s.day(LocalDate.now())
        assertEquals(2, turns)
        assertEquals(800L, tokens)
    }

    @Test fun `entries older than two weeks are pruned on add`() {
        val s = UsageStore(File(dir, "u2.json"))
        val stale = System.currentTimeMillis() - 15L * 24 * 3_600_000
        s.add(UsageStore.Entry(stale, "opencode", "glm", null, 100))
        assertEquals(0, s.day(LocalDate.now()).first)
    }

    /** G1/D9: writes land atomically (tmp + move); a torn tmp never touches the live file. */
    @Test fun `add writes atomically and leaves no tmp behind`() {
        val f = File(dir, "u4.json")
        val s = UsageStore(f)
        val now = System.currentTimeMillis()
        s.add(UsageStore.Entry(now, "opencode", "glm", null, 500))
        assertTrue(f.exists())
        assertFalse(File(dir, "u4.json.tmp").exists())
        assertEquals(1, s.day(LocalDate.now()).first)
        // A torn tmp from a crashed write must not affect reads of the live file.
        File(dir, "u4.json.tmp").writeText("{\"partial\":")
        assertEquals(500L, UsageStore(f).day(LocalDate.now()).second)
    }

    @Test fun `broken file is moved aside as bak`() {
        val f = File(dir, "u3.json")
        f.writeText("not json")
        val s = UsageStore(f)
        assertEquals(0, s.day(LocalDate.now()).first)
        assertFalse(f.exists())
        assertTrue(File(dir, "u3.json.bak").exists())
    }

    @Test fun `dayProvider counts only that provider`() {
        val s = UsageStore(File(dir, "prov1.json"))
        val now = System.currentTimeMillis()
        s.add(UsageStore.Entry(now, "dsh", "m1", null, 500, "p-a"))
        s.add(UsageStore.Entry(now, "dsh", "m2", null, 300, "p-b"))
        s.add(UsageStore.Entry(now, "dsh", "m1", null, 200, "p-a"))
        val (reqA, tokA) = s.dayProvider(LocalDate.now(), "p-a")
        val (reqB, tokB) = s.dayProvider(LocalDate.now(), "p-b")
        val (reqNone, tokNone) = s.dayProvider(LocalDate.now(), "p-missing")
        assertEquals(2, reqA)
        assertEquals(700L, tokA)
        assertEquals(1, reqB)
        assertEquals(300L, tokB)
        assertEquals(0, reqNone)
        assertEquals(0L, tokNone)
    }

    @Test fun `models adds a model up over its days and leaves older ones out`() {
        val s = UsageStore(File(dir, "models.json"))
        val now = System.currentTimeMillis()
        val day = 24 * 3_600_000L
        s.add(UsageStore.Entry(now - 9 * day, "dsh", "old", null, 9_000, "p-a"))
        s.add(UsageStore.Entry(now - 2 * day, "dsh", "small", null, 300, "p-a"))
        s.add(UsageStore.Entry(now - day, "dsh", "big", null, 500, "p-a"))
        s.add(UsageStore.Entry(now, "dsh", "big", null, 100, "p-b"))
        assertEquals(listOf(ModelUse("big", 2, 600), ModelUse("small", 1, 300)), s.models(7))
        assertEquals("old", s.models(UsageStore.KEEP_DAYS).first().model)
    }

    @Test fun `old entries without provider field still load`() {
        val f = File(dir, "old.json")
        f.writeText("""[{"at":${System.currentTimeMillis()},"engine":"dsh","model":"m1","cost":null,"tokens":42}]""")
        val s = UsageStore(f)
        assertEquals(1, s.day(LocalDate.now()).first)
        assertEquals(42L, s.day(LocalDate.now()).second)
        assertEquals(0, s.dayProvider(LocalDate.now(), "any").first)
    }
}
