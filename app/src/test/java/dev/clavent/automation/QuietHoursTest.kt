package dev.clavent.automation

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class QuietHoursTest {
    private fun at(
        h: Int,
        m: Int = 0,
    ) = LocalDateTime.of(2026, 11, 18, h, m)

    @Test fun inside_window_end_exclusive() {
        assertTrue(AgentTask.inQuietHours(at(22, 0), "22:00", "23:00"))
        assertTrue(AgentTask.inQuietHours(at(22, 30), "22:00", "23:00"))
        assertFalse(AgentTask.inQuietHours(at(23, 0), "22:00", "23:00"))
        assertFalse(AgentTask.inQuietHours(at(21, 59), "22:00", "23:00"))
    }

    @Test fun outside_window() = assertFalse(AgentTask.inQuietHours(at(12, 0), "22:00", "23:00"))

    @Test fun window_crossing_midnight() {
        assertTrue(AgentTask.inQuietHours(at(22, 0), "22:00", "08:00"))
        assertTrue(AgentTask.inQuietHours(at(23, 59), "22:00", "08:00"))
        assertTrue(AgentTask.inQuietHours(at(0, 0), "22:00", "08:00"))
        assertTrue(AgentTask.inQuietHours(at(7, 59), "22:00", "08:00"))
        assertFalse(AgentTask.inQuietHours(at(8, 0), "22:00", "08:00"))
        assertFalse(AgentTask.inQuietHours(at(21, 59), "22:00", "08:00"))
    }

    @Test fun blank_equal_and_malformed_disable() {
        assertFalse(AgentTask.inQuietHours(at(22, 30), null, "23:00"))
        assertFalse(AgentTask.inQuietHours(at(22, 30), "22:00", null))
        assertFalse(AgentTask.inQuietHours(at(22, 30), "", ""))
        assertFalse(AgentTask.inQuietHours(at(22, 30), "22:00", "22:00"))
        assertFalse(AgentTask.inQuietHours(at(22, 30), "+%15:00", "23:00"))
        assertFalse(AgentTask.inQuietHours(at(22, 30), "25:00", "23:00"))
        assertFalse(AgentTask.inQuietHours(at(22, 30), "22:60", "23:00"))
        assertFalse(AgentTask.inQuietHours(at(22, 30), "22:00", "not-a-time"))
    }

    @Test fun old_json_without_condition_decodes_null() {
        val t =
            Json { ignoreUnknownKeys = true }.decodeFromString<AgentTask>(
                """{"name":"a","prompt":"b","trigger":{"type":"daily","time":"08:00"}}""",
            )
        assertNull(t.condition)
    }

    @Test fun condition_survives_serialization() {
        val json = Json { ignoreUnknownKeys = true }
        val t =
            json.decodeFromString<AgentTask>(
                """{"name":"a","prompt":"b","trigger":{"type":"manual"},"condition":"fiyat 50 düşerse haber ver"}""",
            )
        assertEquals("fiyat 50 düşerse haber ver", t.condition)
        assertEquals(t.condition, json.decodeFromString<AgentTask>(json.encodeToString(AgentTask.serializer(), t)).condition)
    }
}
