package dev.clavent.ui.nebula

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ClaventNebulaWiringTest {
    private fun src(p: String) = File("src/main/java/dev/clavent/$p").readText()

    @Test fun `the map uses the Live companion as its flying centre`() {
        val atlas = src("ui/chat/AtlasView.kt") + src("ui/chat/AtlasFit.kt")
        val core = src("ui/chat/MikrokosmosCoreDraw.kt")
        assertTrue(atlas.contains("MikrokosmosMap("))
        assertFalse(atlas.contains("ClaventNebula."))
        val flight = src("ui/chat/ClaventFlight.kt")
        assertTrue(core.contains("drawWord(cache)"))
        assertTrue(flight.contains("drawCompanion("))
        assertTrue(src("ui/chat/MikrokosmosDraw.kt").contains("drawFlight("))
        assertFalse(atlas.contains("R.string.atlas_center"))
    }

    @Test fun `the map is the seeded night-sky mikrokosmos with intro bloom and cycle`() {
        val map = src("ui/chat/MikrokosmosMap.kt")
        val layout = src("ui/chat/MikrokosmosLayout.kt")
        val state = src("ui/chat/MikrokosmosState.kt")
        assertTrue(map.contains("0xFF0F0E16"))
        assertTrue(map.contains("withFrameNanos"))
        assertTrue(layout.contains("20261212"))
        assertTrue(state.contains("INTRO_MS = 1200L"))
        assertTrue(state.contains("CYCLE_MS = 3400L"))
    }
}
