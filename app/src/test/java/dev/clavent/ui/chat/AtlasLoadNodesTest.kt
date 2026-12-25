package dev.clavent.ui.chat

import android.os.BadParcelableException
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Atlas crash: a package-manager binder failure inside `loadNodes` propagated out of the
 * `produceState` coroutine and killed the app. Loading must fall back to the empty state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class AtlasLoadNodesTest {
    @Test fun `a binder failure while loading nodes yields the empty state instead of propagating`() {
        val nodes =
            loadNodesOrEmpty {
                throw BadParcelableException("Failure retrieving array; only received 131 of 195")
            }
        assertTrue(nodes.isEmpty())
    }

    @Test fun `loaded nodes pass through unchanged`() {
        val node = AtlasNode(AppAtlas.App("com.example", "Example"), "✨", null)
        assertEquals(listOf(node), loadNodesOrEmpty { listOf(node) })
    }

    @Test fun `cancellation still propagates`() {
        assertThrows(CancellationException::class.java) {
            loadNodesOrEmpty { throw CancellationException("cancelled") }
        }
    }
}
