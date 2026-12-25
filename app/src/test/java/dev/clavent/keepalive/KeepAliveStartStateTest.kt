package dev.clavent.keepalive

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import dev.clavent.ui.ScreenshotTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 2.0 report item 25: a refused keep-alive start is recorded so the health card cannot say "running". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class KeepAliveStartStateTest {
    @Before fun reset() {
        KeepAliveService.live.value = false
        KeepAliveService.startFailed.value = false
    }

    @Test fun `a failed foreground start is recorded and never marks the service live`() {
        KeepAliveService.recordForegroundResult(ok = false)
        assertTrue(KeepAliveService.startFailed.value)
        assertFalse(KeepAliveService.live.value)
    }

    @Test fun `a successful foreground start clears the failure and marks the service live`() {
        KeepAliveService.recordForegroundResult(ok = false)
        KeepAliveService.recordForegroundResult(ok = true)
        assertFalse(KeepAliveService.startFailed.value)
        assertTrue(KeepAliveService.live.value)
    }

    @Test fun `a refused startForegroundService records the failure and reports false`() {
        val refusing =
            object : ContextWrapper(RuntimeEnvironment.getApplication()) {
                override fun startForegroundService(intent: Intent): ComponentName? {
                    error("background start not allowed")
                }
            }
        assertFalse(KeepAliveService.start(refusing))
        assertTrue(KeepAliveService.startFailed.value)
        assertEquals(false, KeepAliveService.live.value)
    }
}
