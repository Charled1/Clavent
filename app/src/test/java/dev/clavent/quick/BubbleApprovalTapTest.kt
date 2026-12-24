package dev.clavent.quick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * C-1: the approval a tap was rendered for may be resolved only while that same card is still the
 * pending one. A card that replaced it between composition and tap must never inherit the tap.
 */
class BubbleApprovalTapTest {
    @Test fun `a tap resolves the approval it was rendered for`() {
        assertEquals(7, bubbleTapResolveId(renderedId = 7, currentId = 7))
    }

    @Test fun `a tap meant for card A does not resolve card B`() {
        assertNull(bubbleTapResolveId(renderedId = 7, currentId = 8))
    }

    @Test fun `a tap resolves nothing once no approval is pending`() {
        assertNull(bubbleTapResolveId(renderedId = 7, currentId = null))
    }
}
