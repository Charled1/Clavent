package dev.clavent.decision

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Design plan Faz 2: the chat shows under your message what the decision model made of it. */
class TurnNoteTest {
    private val on = DecisionConfig(enabled = true, filter = true, screenState = true, describedTap = true, intent = true, routes = true)

    @Test fun `the last turn's reading is kept for the chat chip`() =
        runBlocking {
            val hub = DecisionHub({ on }, { Decider { _, qs -> qs.filterIsInstance<Noul>().associate { it.id to NoulAnswer(0.9) } } })
            hub.beforeTurn("YouTube Music'i aç", null, emptyList())
            val note = hub.lastTurn.value!!
            assertEquals("YouTube Music'i aç", note.message)
            assertEquals(0.9, note.pAction!!, 1e-9)
            assertEquals(false, note.chatOnly)
            assertNull(note.route)
        }

    @Test fun `no reading when the model is off`() =
        runBlocking {
            val hub = DecisionHub({ DecisionConfig() }, { Decider { _, _ -> emptyMap() } })
            hub.beforeTurn("x", null, emptyList())
            assertNull(hub.lastTurn.value)
        }

    @Test fun `typing previews are counted apart from tries`() =
        runBlocking {
            val hub = DecisionHub({ on }, { Decider { _, qs -> qs.filterIsInstance<Noul>().associate { it.id to NoulAnswer(0.2) } } })
            hub.probe("selam", DecisionStats.Kind.PREVIEW)
            assertEquals(DecisionStats.Kind.PREVIEW, hub.stats.state.value.last.single().kind)
        }
}
