package dev.clavent.chat

import dev.clavent.engine.DshRoute
import dev.clavent.engine.EffectiveRoute
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * ROADMAP 3b-2: a turn that carries images (an attachment, a screenshot look) runs on the Görme role route —
 * unless the user picked this chat's own model, which always wins; without images nothing changes. An unset or
 * unusable Görme route leaves the turn on the chat's route.
 */
class VisionTurnRouteTest {
    private val primary = DshRoute("prov-a", "model-a")
    private val vision = DshRoute("prov-c", "model-c")
    private val custom = DshRoute("prov-d", "model-d")

    @Test fun `an image turn on the default route uses the vision role`() {
        val eff = EffectiveRoute(primary, custom = false, fellBack = false)
        assertEquals(vision, eff.withVisionRoute(hasImages = true, vision) { true }.route)
    }

    @Test fun `a text turn keeps its route even with a vision role set`() {
        val eff = EffectiveRoute(primary, custom = false, fellBack = false)
        assertEquals(primary, eff.withVisionRoute(hasImages = false, vision) { true }.route)
    }

    @Test fun `the chat own model choice wins over the vision role`() {
        val eff = EffectiveRoute(custom, custom = true, fellBack = false)
        assertEquals(custom, eff.withVisionRoute(hasImages = true, vision) { true }.route)
    }

    @Test fun `an unset vision role leaves the image turn on the main route`() {
        val eff = EffectiveRoute(primary, custom = false, fellBack = false)
        assertEquals(primary, eff.withVisionRoute(hasImages = true, null) { true }.route)
    }

    @Test fun `an unusable vision role leaves the image turn on the main route`() {
        val eff = EffectiveRoute(primary, custom = false, fellBack = false)
        assertEquals(primary, eff.withVisionRoute(hasImages = true, vision) { false }.route)
    }
}
