package dev.clavent.live

import dev.clavent.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveFaceTest {
    private val live = LiveView(LivePhase.LIVE)

    @Test fun `while it works the strip names the step and can stop it`() {
        val face = liveFace(live.copy(hands = LiveHandsState.WORKING, job = LiveJob("clavent", "Ayran ekliyor", 0)))
        assertEquals("Ayran ekliyor", face.step)
        assertEquals(listOf(LiveAct.STOP_WORK), face.acts)
        assertTrue(face.mic)
    }

    @Test fun `the enlarged picture offers to bring the app forward`() =
        assertEquals(listOf(LiveAct.TO_FRONT), liveFace(live.copy(hands = LiveHandsState.WORKING), wide = true).acts)

    @Test fun `with the phone in the user's hand it can be given back`() =
        assertEquals(LiveAct.GIVE_BACK, liveFace(live.copy(hands = LiveHandsState.USER_HAS_IT)).acts.first())

    @Test fun `every pause and every end says what happened and leaves a way on`() {
        LivePause.entries.forEach {
            val face = liveFace(LiveView(LivePhase.PAUSED, paused = it))
            assertTrue(face.big && face.sub != null)
            assertEquals(LiveAct.RESUME, face.acts.first())
        }
        LiveEnd.entries.forEach {
            val face = liveFace(LiveView(LivePhase.ENDED, summary = LiveSummary(it, 0, null, emptyList())))
            assertTrue(face.big && LiveAct.SUMMARY in face.acts)
        }
    }

    @Test fun `a closed microphone is said, not the last words`() {
        val face = liveFace(live.copy(muted = true, said = "Ekledim"))
        assertEquals(R.string.live_muted, face.sub)
        assertEquals("", face.words)
        assertFalse(face.yours)
    }
}
