package dev.clavent.quick

import android.app.Application
import android.content.Context
import android.graphics.PixelFormat
import android.os.Looper
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The bubble's side card is a ComposeView in its own overlay window, added from a Service. No Activity owns that
 * window, so Compose finds no lifecycle owner and throws as soon as the window attaches (device 2026-12-13, release
 * 1.1.0-eb27a781: "ViewTreeLifecycleOwner not found from ComposeView").
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OverlayComposeOwnerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val wm = context.getSystemService(WindowManager::class.java)

    private fun overlay() =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        )

    @Test fun aBareComposeViewInAnOverlayWindowCrashes() {
        val view = ComposeView(context).apply { setContent { } }
        assertThrows(IllegalStateException::class.java) {
            wm.addView(view, overlay())
            shadowOf(Looper.getMainLooper()).idle()
        }
        runCatching { wm.removeViewImmediate(view) }
    }

    @Test fun withTheOwnerTheOverlayComposesAndIsDestroyedOnRemoval() {
        val owner = OverlayComposeOwner()
        var composed = false
        val view = ComposeView(context).apply { setContent { composed = true } }
        owner.install(view)
        assertEquals(Lifecycle.State.RESUMED, owner.lifecycle.currentState)

        wm.addView(view, overlay())
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(composed)

        wm.removeView(view)
        owner.destroy()
        assertEquals(Lifecycle.State.DESTROYED, owner.lifecycle.currentState)
    }
}
