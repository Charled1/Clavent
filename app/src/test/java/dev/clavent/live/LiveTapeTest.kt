package dev.clavent.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTapeTest {
    private val tape = LiveTape()

    @Test fun `speech and hands are written side by side`() {
        tape.mark(0, LiveVoice.LISTENING, LiveHandsState.FREE, "")
        tape.mark(100, LiveVoice.QUIET, LiveHandsState.WORKING, "")
        tape.mark(150, LiveVoice.SPEAKING, LiveHandsState.WORKING, "menü")
        tape.mark(300, LiveVoice.QUIET, LiveHandsState.USER_HAS_IT, "menü")
        assertEquals(
            listOf(
                LiveSpan(LiveLane.YOU, 0, 100),
                LiveSpan(LiveLane.HANDS, 100, 300, "menü"),
                LiveSpan(LiveLane.CLAVENT, 150, 300),
                LiveSpan(LiveLane.TAKEN, 300, null),
            ),
            tape.all(),
        )
    }

    @Test fun `every new step is a stretch of its own`() {
        tape.mark(0, LiveVoice.QUIET, LiveHandsState.WORKING, "bir")
        tape.mark(50, LiveVoice.QUIET, LiveHandsState.WORKING, "iki")
        assertEquals(listOf("bir", "iki"), tape.all().map { it.label })
    }

    @Test fun `waiting for the user is not work`() {
        tape.mark(0, LiveVoice.QUIET, LiveHandsState.WORKING, "bir")
        tape.mark(50, LiveVoice.QUIET, LiveHandsState.NEEDS_YOU, "bir")
        assertEquals(50L, tape.all().single().to)
    }

    @Test fun `only the last stretch is shown and the tape does not grow without end`() {
        repeat(1_000) { tape.mark(it * 10L, if (it % 2 == 0) LiveVoice.LISTENING else LiveVoice.QUIET, LiveHandsState.FREE, "") }
        assertTrue(tape.all().size <= 401)
        assertEquals(listOf(9_960L, 9_980L), tape.recent(9_965).map { it.from })
    }
}
