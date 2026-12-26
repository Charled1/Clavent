package dev.clavent.ui.theme

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import dev.clavent.ui.ScreenshotTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** How wide a page stands, and where the tour's dark is drawn behind it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class PageRoomTest {
    private fun column(): Rect {
        var at = Rect.Zero
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent { Box(Modifier.fillMaxSize()) { Box(Modifier.readable().height(10.dp).onGloballyPositioned { at = it.boundsInWindow() }) } }
        shadowOf(Looper.getMainLooper()).idle()
        return at
    }

    @Test
    @Config(qualifiers = "w390dp-h800dp-mdpi")
    fun `a phone gives the page all its width`() = assertEquals(0f to 390f, column().let { it.left to it.right })

    @Test
    @Config(qualifiers = "w768dp-h1173dp-mdpi")
    fun `a tablet keeps the page in the middle`() = assertEquals(64f to 704f, column().let { it.left to it.right })

    @Test fun `the dark stays behind the bars and never under the page`() {
        val page = Rect(0f, 40f, 400f, 780f)
        val strips = WindowNight.strips(Size(400f, 800f), page)
        assertEquals(listOf(Rect(0f, 0f, 400f, 40f), Rect(0f, 780f, 400f, 800f)), strips)
        assertTrue(strips.none { it.overlaps(page) })
    }
}
