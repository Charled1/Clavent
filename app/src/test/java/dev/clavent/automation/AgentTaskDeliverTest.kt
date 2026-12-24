package dev.clavent.automation

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentTaskDeliverTest {
    @Test fun old_task_json_without_deliver_notifies() {
        val t = Json { ignoreUnknownKeys = true }.decodeFromString(AgentTask.serializer(), """{"name":"a","prompt":"b","trigger":{"type":"manual"}}""")
        assertEquals(AgentTask.DELIVER_NOTIFY, t.deliver)
    }

    @Test fun condition_unmet_line_is_recognized() {
        assertTrue(AgentTask.conditionUnmet("koşul sağlanmadı"))
        assertTrue(AgentTask.conditionUnmet(" Koşul sağlanmadı. "))
        assertFalse(AgentTask.conditionUnmet("Fiyat 50 düştü, koşul sağlandı"))
    }
}
