package dev.clavent.chat

import dev.clavent.engine.CrewAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentControlsTest {
    @Test fun onlyExplicitCommandsForKnownAgents() {
        assertEquals("risk" to CrewAction.WHY, agentRequest("/agent risk Neden böyle ayarladın?"))
        assertEquals("spiker" to CrewAction.LOCK, agentRequest("/agent spiker Bunu değiştirme"))
        assertEquals("fon" to CrewAction.RESTORE, agentRequest("/agent fon Eski haline dön"))
        assertEquals("fon" to CrewAction.PAUSE, agentRequest("/agent fon Bu işi duraklat"))
        assertNull(agentRequest("/agent unknown pause"))
        assertNull(agentRequest("/agent fon pause\nsend"))
        assertNull(agentRequest("please /agent fon pause"))
    }
}
