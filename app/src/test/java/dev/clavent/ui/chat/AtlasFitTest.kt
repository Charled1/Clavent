package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The map fits the box it is given (2026-12-13 device bug): header and slot keep their heights, the map
 * takes what is left of the available height, and a screen too short for even the smallest map scrolls
 * instead of pushing the slot below the composer.
 */
class AtlasFitTest {
    @Test fun mapHeightComesFromTheAvailableHeight() {
        val reserved = AtlasFit.reservedDp(MikrokosmosMode.IDLE)
        assertEquals(557f, AtlasFit.mapHeightDp(availableDp = 667f, reservedDp = reserved), 0.01f)
        assertTrue(AtlasFit.fits(availableDp = 667f, reservedDp = reserved))
    }

    @Test fun aSmallerScreenShrinksTheMapAboveTheFloor() {
        val reserved = AtlasFit.reservedDp(MikrokosmosMode.IDLE)
        val shrunk = AtlasFit.mapHeightDp(availableDp = 400f, reservedDp = reserved)
        assertEquals(290f, shrunk, 0.01f)
        assertTrue(shrunk >= AtlasFit.MIN_MAP_DP)
        assertTrue(AtlasFit.fits(availableDp = 400f, reservedDp = reserved))
    }

    @Test fun aScreenTooShortForTheSmallestMapDoesNotFit() {
        val reserved = AtlasFit.reservedDp(MikrokosmosMode.IDLE)
        assertEquals(AtlasFit.MIN_MAP_DP, AtlasFit.mapHeightDp(availableDp = 200f, reservedDp = reserved), 0.01f)
        assertFalse(AtlasFit.fits(availableDp = 200f, reservedDp = reserved))
    }

    @Test fun waitingUsesTheExistingApprovalTray() {
        val idle = AtlasFit.reservedDp(MikrokosmosMode.IDLE)
        assertEquals(idle, AtlasFit.reservedDp(MikrokosmosMode.TYPING), 0.01f)
        assertTrue(AtlasFit.reservedDp(MikrokosmosMode.WORKING) > idle)
        assertEquals(0f, AtlasFit.slotDp(MikrokosmosMode.WAITING), 0f)
        val atlas = File("src/main/java/dev/clavent/ui/chat/AtlasView.kt").readText()
        assertTrue("ApprovalCard(" !in atlas)
    }

    @Test fun fittedMapKeepsEveryNodeInsideItsBox() {
        val width = 380f
        val height = AtlasFit.mapHeightDp(availableDp = 400f, reservedDp = AtlasFit.reservedDp(MikrokosmosMode.IDLE))
        val result = MikrokosmosLayout.compute(width, height, count = 24)
        assertEquals(height, result.heightDp, 0.01f)
        result.points.forEach { p ->
            assertTrue("x ${p.x}", p.x in 0f..width)
            assertTrue("y ${p.y}", p.y in 0f..height)
        }
    }

    @Test fun theMapWeighsTheLeftoverHeightInsteadOfAFixedOne() {
        val fit = File("src/main/java/dev/clavent/ui/chat/AtlasFit.kt").readText()
        assertTrue(fit, "mapModifier.weight(1f)" in fit)
        assertTrue(fit, "AtlasFit.mapHeightDp(availableDp, reservedDp)" in fit)
        assertTrue(fit, "AtlasFit.reservedDp(input.mode)" in fit)
        val atlas = File("src/main/java/dev/clavent/ui/chat/AtlasView.kt").readText()
        assertTrue(atlas, "AtlasMapBody(" in atlas)
    }
}
