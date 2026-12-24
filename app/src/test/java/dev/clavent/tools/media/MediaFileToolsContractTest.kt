package dev.clavent.tools.media

import dev.clavent.chat.MEDIA_FILE_TOOLS
import dev.clavent.media.ForgeBridge
import dev.clavent.tools.files.fileTools
import dev.clavent.ui.ScreenshotTestApplication
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Permanent contract (device report 2026-12-13): every tool the chat promotes to a tappable
 * file card ([MEDIA_FILE_TOOLS]) must stay registered by mediaTools + fileTools. A renamed or
 * dropped tool fails here instead of silently losing its card on device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class MediaFileToolsContractTest {
    @Test
    fun everyMediaFileToolIsRegistered() {
        val context = RuntimeEnvironment.getApplication()
        val registered = (mediaTools(context, ForgeBridge) + fileTools(context)).map { it.name }.toSet()
        val missing = MEDIA_FILE_TOOLS - registered
        assertTrue("MEDIA_FILE_TOOLS not registered by mediaTools+fileTools: $missing", missing.isEmpty())
    }
}
