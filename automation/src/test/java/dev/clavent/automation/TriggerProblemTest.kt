package dev.clavent.automation

import dev.clavent.automation.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

/** OpenCode audit P0.4: the task editor showed trigger errors in Turkish on an English UI; they are string resources now. */
class TriggerProblemTest {
    private val now = LocalDateTime.of(2026, 11, 20, 8, 0)

    @Test
    fun `each bad trigger names its own string`() {
        assertEquals(R.string.trigger_bad_time, Trigger("daily", time = "24:00").problem(now))
        assertEquals(R.string.trigger_bad_interval, Trigger("interval", minutes = 2).problem(now))
        assertEquals(R.string.trigger_bad_notification, Trigger("notification").problem(now))
        assertEquals(R.string.trigger_bad_at, Trigger("once", at = "20-11 9").problem(now))
        assertEquals(R.string.trigger_past, Trigger("once", at = "2026-11-19 09:00").problem(now))
        assertEquals(R.string.trigger_bad_type, Trigger("yearly").problem(now))
        assertNull(Trigger("manual").problem(now))
        assertNull(Trigger("daily", time = "08:30").problem(now))
    }

    @Test
    fun `the tool keeps getting a sentence for every problem`() {
        assertTrue(Trigger("yearly").validate(now)!!.isNotBlank())
        assertNull(Trigger("manual").validate(now))
    }

    @Test
    fun `trigger error strings exist in English and Turkish`() {
        val names = listOf("trigger_bad_time", "trigger_bad_interval", "trigger_bad_notification", "trigger_bad_at", "trigger_past", "trigger_bad_type")
        val en = File("src/main/res/values/strings_auto.xml").readText()
        val tr = File("src/main/res/values-tr/strings_auto.xml").readText()
        names.forEach {
            assertTrue("en $it", en.contains("name=\"$it\""))
            assertTrue("tr $it", tr.contains("name=\"$it\""))
        }
        assertFalse(en.lines().first { it.contains("name=\"trigger_past\"") }.contains("geçmiş"))
    }
}
