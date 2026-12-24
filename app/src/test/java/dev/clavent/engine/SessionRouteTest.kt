package dev.clavent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** D.13: a chat's own model route, falling back to the Settings default. */
class SessionRouteTest {
    private val default = DshRoute("deepseek-official", "deepseek-flash")
    private val other = DshRoute("openrouter", "m1", "high")

    @Test
    fun `no saved route uses default`() {
        val r = effectiveRoute(null, default) { true }
        assertEquals(default, r.route)
        assertFalse(r.custom)
        assertFalse(r.fellBack)
    }

    @Test
    fun `saved usable custom route`() {
        val r = effectiveRoute(other, default) { true }
        assertEquals(other, r.route)
        assertTrue(r.custom)
        assertFalse(r.fellBack)
    }

    @Test
    fun `saved route equal to default is not custom`() {
        assertFalse(effectiveRoute(default, default) { true }.custom)
    }

    @Test
    fun `unusable saved route falls back`() {
        val r = effectiveRoute(other, default) { it != other }
        assertEquals(default, r.route)
        assertFalse(r.custom)
        assertTrue(r.fellBack)
    }

    @Test
    fun `codec round trip with and without effort`() {
        assertEquals(other, SessionRouteCodec.decode(SessionRouteCodec.encode(other)))
        assertEquals(default, SessionRouteCodec.decode(SessionRouteCodec.encode(default)))
    }

    @Test
    fun `codec rejects broken values`() {
        for (s in listOf(null, "", "a\tb", "\tm\t", "p\t\t")) assertNull(s, SessionRouteCodec.decode(s))
    }
}
