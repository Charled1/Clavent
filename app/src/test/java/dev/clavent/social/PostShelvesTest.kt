package dev.clavent.social

import org.junit.Assert.assertEquals
import org.junit.Test

class PostShelvesTest {
    private fun post(
        id: String,
        state: PostState,
        at: Long,
        done: Long? = null,
    ) = Post(id, Network.X, "text", subject = "s", at = at, state = state, done = done)

    @Test fun whatNeedsTheUserStandsApartFromWhatGoesByItself() {
        val s =
            postShelves(
                listOf(
                    post("sent", PostState.SENT, 1, done = 5),
                    post("later", PostState.WAITING, 30),
                    post("soon", PostState.TOLD, 20),
                    post("unsure", PostState.UNSURE, 9),
                    post("ready", PostState.READY, 3),
                    post("stopped", PostState.STOPPED, 2, done = 8),
                ),
            )
        assertEquals(listOf("ready", "unsure"), s.yours.map { it.id })
        assertEquals(listOf("soon", "later"), s.planned.map { it.id })
        assertEquals(listOf("stopped", "sent"), s.past.map { it.id })
    }
}
