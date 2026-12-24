package dev.clavent.tools.system

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceVersionTest {
    @Test fun appVersionShowsTheVersionNameAndCode() {
        assertEquals("1.1.0-81ae5745 (code 8)", DeviceCommands.appVersion("1.1.0-81ae5745", 8))
    }

    @Test fun appVersionFallsBackWhenTheNameIsMissing() {
        assertEquals("? (code 0)", DeviceCommands.appVersion(null, 0))
        assertEquals("? (code 3)", DeviceCommands.appVersion("  ", 3))
        assertEquals("1.2.0 (code 42)", DeviceCommands.appVersion(" 1.2.0 ", 42))
    }
}
