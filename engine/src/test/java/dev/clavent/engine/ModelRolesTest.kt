package dev.clavent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ROADMAP 3b-2 (model role cards): the Hafif (light) and Görme (vision) routes are optional — unset or unusable
 * they fall back to the Ana (main) route — and the Hafif route is handed to the engine's session-title provider
 * through the app-layer patch.
 */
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

    @Test fun `the app layer names the light model as the session title model`() {
        val out = AppLayerPatch.render(emptyList(), null, lightRoute = light)
        assertTrue(out.contains("- id: android-session-title"))
        assertTrue(out.contains("\"provider\":\"prov-b\""))
        assertTrue(out.contains("\"model\":\"model-b\""))
        assertTrue(out.contains("\"reasoning\":\"lowest\""))
    }

    @Test fun `the app layer leaves the title row alone without a light route`() {
        val out = AppLayerPatch.render(emptyList(), null)
        assertFalse(out.contains("android-session-title"))
    }
}
