package dev.clavent.startup

import org.junit.Assert.assertEquals
import org.junit.Test

/** Cold start (perf report #3): StrictMode is a debug-build tripwire for main-thread disk/network, never release. */
class DebugStrictModeTest {
    @Test fun releaseBuildNeverInstallsStrictMode() {
        var installs = 0
        DebugStrictMode.install(isDebug = false) { installs++ }
        assertEquals(0, installs)
    }

    @Test fun debugBuildInstallsStrictModeOnce() {
        var installs = 0
        DebugStrictMode.install(isDebug = true) { installs++ }
        assertEquals(1, installs)
    }
}
