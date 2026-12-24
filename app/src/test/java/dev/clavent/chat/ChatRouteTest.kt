package dev.clavent.chat

import dev.clavent.engine.DshRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** D.13: a route picked before a new chat has its session id is written once the id exists. */
class ChatRouteTest {
    private val r = DshRoute("openrouter", "m1")
    private val written = mutableListOf<Pair<String, DshRoute?>>()
    private val rec: (String, DshRoute?) -> Unit = { id, route -> written += id to route }

    @Test fun `route before session id is kept`() {
        val p = PendingRoute()
        p.set(null, r, rec)
        assertTrue(written.isEmpty())
        p.flush("s1", rec)
        assertEquals(listOf("s1" to r), written)
    }

    @Test fun `route with session id is written at once`() {
        PendingRoute().set("s1", r, rec)
        assertEquals(listOf("s1" to r), written)
    }

    @Test fun `reset clears`() {
        PendingRoute().set("s1", null, rec)
        assertEquals(listOf<Pair<String, DshRoute?>>("s1" to null), written)
    }

    @Test fun `flush without pending writes nothing`() {
        val p = PendingRoute()
        p.flush("s1", rec)
        p.set(null, r, rec)
        p.flush("s1", rec)
        p.flush("s1", rec)
        assertEquals(listOf("s1" to r), written)
    }
}
