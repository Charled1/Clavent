package dev.clavent.ui.settings

import dev.clavent.engine.Readiness
import org.junit.Assert.assertEquals
import org.junit.Test

/** ROADMAP 3b-1: "engine ready" and "model callable" are separate claims; the pill must not merge them. */
class ModelPillTest {
    @Test fun `an up engine with an untried model is not reported ready`() {
        assertEquals(ModelPill.UNTRIED, modelPill(engineAlive = true, readiness = Readiness.UNTRIED))
    }

    @Test fun `ready only when the engine is up and this route answered`() {
        assertEquals(ModelPill.READY, modelPill(engineAlive = true, readiness = Readiness.READY))
        assertEquals(ModelPill.UNAVAILABLE, modelPill(engineAlive = false, readiness = Readiness.READY))
    }

    @Test fun `a failed, keyless or signed-out route is unavailable, never untried`() {
        assertEquals(ModelPill.UNAVAILABLE, modelPill(engineAlive = true, readiness = Readiness.LAST_FAILED))
        assertEquals(ModelPill.UNAVAILABLE, modelPill(engineAlive = true, readiness = Readiness.KEY_NEEDED))
        assertEquals(ModelPill.UNAVAILABLE, modelPill(engineAlive = true, readiness = Readiness.SIGN_IN_NEEDED))
        assertEquals(ModelPill.UNAVAILABLE, modelPill(engineAlive = true, readiness = Readiness.ENGINE_FAILED))
    }
}
