package dev.clavent.ui.futures

import org.junit.Assert.assertEquals
import org.junit.Test

class VadeliDoorTest {
    @Test fun shutForEverybodyUntilOpenedAndNeverShutOnSomebodyWhoHasKeys() {
        assertEquals(true, futuresShut(opened = false, hasKeys = false))
        assertEquals(false, futuresShut(opened = true, hasKeys = false))
        assertEquals(false, futuresShut(opened = false, hasKeys = true))
    }
}
