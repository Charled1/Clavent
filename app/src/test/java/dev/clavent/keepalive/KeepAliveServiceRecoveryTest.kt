package dev.clavent.keepalive

import dev.clavent.ClaventApp
import dev.clavent.startup.StartupFailure
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/** An app whose startup already failed (recovery mode): none of the DB-backed services were wired. */
class RecoveryGateApplication : ClaventApp() {
    override fun onCreate() {
        startupFailure.value = StartupFailure("budget.db", "IllegalStateException")
    }
}

/** Review 3: in recovery mode the sticky background service must stop itself, not crash on unwired fields. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = RecoveryGateApplication::class)
class KeepAliveServiceRecoveryTest {
    @Test fun serviceStopsItselfInRecoveryMode() {
        val service = Robolectric.buildService(KeepAliveService::class.java).create().get()
        assertTrue(Shadows.shadowOf(service).isStoppedBySelf)
    }
}
