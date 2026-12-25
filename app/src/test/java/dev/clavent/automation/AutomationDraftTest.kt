package dev.clavent.automation

import dev.clavent.sourceText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutomationDraftTest {
    @Test fun draft_taken_once() {
        val d = AutomationDraft()
        val t = AgentTask(name = "Sabah brifingi", prompt = "p", trigger = Trigger("daily", time = "08:00"))
        assertNull(d.take())
        d.offer(t)
        assertEquals(t, d.take())
        assertNull(d.take())
    }

    // OpenCode audit P0.2: "Save as task" opens the editor with this draft; nothing is stored until the user saves.
    @Test fun message_draft_is_a_manual_task_named_after_the_message() {
        val t = AgentTask.fromMessage("Her sabah hava durumunu ve takvimimi özetle, sonra bana yaz", fallbackName = "Görev")
        assertEquals("manual", t.trigger.type)
        assertEquals("Her sabah hava durumunu ve takvimimi öze", t.name)
        assertEquals("Her sabah hava durumunu ve takvimimi özetle, sonra bana yaz", t.prompt)
    }

    @Test fun blank_message_gets_the_fallback_name() {
        assertEquals("Görev", AgentTask.fromMessage("   ", fallbackName = "Görev").name)
    }

    @Test fun chat_no_longer_stores_a_task_from_the_message_menu() {
        val chat = sourceText("src/main/java/dev/clavent/ui/ChatScreen.kt")
        assertEquals(false, chat.contains("tasks?.upsert"))
    }

    @Test fun a_task_saved_from_a_message_remembers_its_chat() {
        assertEquals("s1", AgentTask.fromMessage("x", fallbackName = "Görev", origin = "s1").originSession)
        assertEquals(null, AgentTask.fromMessage("x", fallbackName = "Görev").originSession)
    }
}
