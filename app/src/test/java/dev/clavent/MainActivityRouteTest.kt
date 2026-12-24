package dev.clavent

import dev.clavent.ui.nav.Destination
import org.junit.Assert.assertEquals
import org.junit.Test

class MainActivityRouteTest {
    @Test fun `requested destination wins over wizard`() {
        assertEquals(Destination.FUTURES, MainActivity.launchDestination(Destination.FUTURES, showWizard = true))
    }

    @Test fun `wizard opens when nothing requested`() {
        assertEquals(Destination.SETUP, MainActivity.launchDestination(null, showWizard = true))
    }

    @Test fun `chat otherwise`() {
        assertEquals(Destination.CHAT, MainActivity.launchDestination(null, showWizard = false))
    }

    @Test fun `legacy SETUP tab still opens settings`() {
        assertEquals(Destination.SETTINGS, MainActivity.destinationOf("SETUP"))
    }

    @Test fun `SETUP destination restores from saved name`() {
        assertEquals(Destination.SETUP, Destination.valueOf("SETUP"))
    }
}
