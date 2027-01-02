package dev.clavent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Optional roles must not change the primary route. */
class ModelRolesTest {
    private val primary = DshRoute("prov-a", "model-a")
    private val light = DshRoute("prov-b", "model-b")
    private val vision = DshRoute("prov-c", "model-c", "low")

    @Test fun `an unset role falls back to the main route`() {
        assertEquals(primary, resolveRoleRoute(null, primary) { true })
    }

    @Test fun `a usable configured role route wins over the main route`() {
        assertEquals(light, resolveRoleRoute(light, primary) { true })
        assertEquals(vision, resolveRoleRoute(vision, primary) { true })
    }

    @Test fun `a role route that can no longer run falls back to the main route`() {
        assertEquals(primary, resolveRoleRoute(light, primary) { it != light })
    }

    @Test fun `a blank role route never resolves to itself`() {
        assertEquals(primary, resolveRoleRoute(DshRoute("", "model-x"), primary) { true })
        assertEquals(primary, resolveRoleRoute(DshRoute("prov-x", " "), primary) { true })
    }

    @Test fun `cleaning trims a role route and drops a blank effort`() {
        assertEquals(vision, cleanRoleRoute(DshRoute(" prov-c ", " model-c ", "low")))
        assertEquals(
            DshRoute("prov-c", "model-c"),
            cleanRoleRoute(DshRoute("prov-c", "model-c", " ")),
        )
        assertNull(cleanRoleRoute(null))
        assertNull(cleanRoleRoute(DshRoute(" ", "model-c")))
    }
}
