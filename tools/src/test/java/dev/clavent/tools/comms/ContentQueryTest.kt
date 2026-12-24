package dev.clavent.tools.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ContentQueryTest {
    @Test
    fun `sms query sorts newest first without LIMIT in the sort order and carries its scan limit separately`() {
        val q = newestContentQuery("date", "date >= ?", listOf("1234"), SMS_SCAN_LIMIT)
        assertEquals("date DESC", q.sortOrder)
        assertFalse(q.sortOrder.contains("LIMIT", ignoreCase = true))
        assertEquals("date >= ?", q.selection)
        assertEquals(listOf("1234"), q.selectionArgs)
        assertEquals(500, q.limit)
    }

    @Test
    fun `call log query sorts newest first without LIMIT, for the missed-call read too`() {
        val q = newestContentQuery("date", null, emptyList(), CALL_LOG_SCAN_LIMIT)
        assertEquals("date DESC", q.sortOrder)
        assertFalse(q.sortOrder.contains("LIMIT", ignoreCase = true))
        assertNull(q.selection)
        assertEquals(500, q.limit)
    }

    @Test
    fun `scan limits are positive`() {
        assertEquals(500, SMS_SCAN_LIMIT)
        assertEquals(500, CALL_LOG_SCAN_LIMIT)
    }
}
