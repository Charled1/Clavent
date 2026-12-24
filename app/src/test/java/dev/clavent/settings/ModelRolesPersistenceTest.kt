package dev.clavent.settings

import dev.clavent.engine.DshRoute
import dev.clavent.futures.FuturesSettingsTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ROADMAP 3b-2: the Hafif and Görme role routes are Settings choices like the main route — prefs, cleaned. */
class ModelRolesPersistenceTest {
    private val light = DshRoute("prov-b", "model-b")
    private val vision = DshRoute("prov-c", "model-c", "low")

    @Test fun `no role routes until the user picks some`() {
        val fresh = AppSettings(FuturesSettingsTest.FakePrefs())
        assertNull(fresh.lightRoute.value)
        assertNull(fresh.visionRoute.value)
    }

    @Test fun `saved role routes are still selected after the app restarts`() {
        val prefs = FuturesSettingsTest.FakePrefs()
        val settings = AppSettings(prefs)
        settings.setLightRoute(light)
        settings.setVisionRoute(vision)
        val restarted = AppSettings(prefs)
        assertEquals(light, restarted.lightRoute.value)
        assertEquals(vision, restarted.visionRoute.value)
    }

    @Test fun `clearing a role route falls back to unset`() {
        val prefs = FuturesSettingsTest.FakePrefs()
        val settings = AppSettings(prefs)
        settings.setLightRoute(light)
        settings.setVisionRoute(vision)
        settings.setLightRoute(null)
        settings.setVisionRoute(null)
        assertNull(AppSettings(prefs).lightRoute.value)
        assertNull(AppSettings(prefs).visionRoute.value)
    }

    @Test fun `a blank role route is cleaned to unset on save`() {
        val settings = AppSettings(FuturesSettingsTest.FakePrefs())
        settings.setLightRoute(DshRoute(" ", "model-x"))
        settings.setVisionRoute(DshRoute("prov-x", ""))
        assertNull(settings.lightRoute.value)
        assertNull(settings.visionRoute.value)
    }

    @Test fun `an unreadable saved role route falls back to unset`() {
        val prefs =
            FuturesSettingsTest.FakePrefs().apply {
                values["dshLightRoute"] = "carrier-pigeon"
                values["dshVisionRoute"] = "only-one-field"
            }
        val settings = AppSettings(prefs)
        assertNull(settings.lightRoute.value)
        assertNull(settings.visionRoute.value)
    }
}
