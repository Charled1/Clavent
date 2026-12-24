package dev.clavent.ui.chat

import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenVisibilityTest {
    @Test fun visible_only_while_resumed() {
        assertTrue(seenByUser(Lifecycle.State.RESUMED))
        assertFalse(seenByUser(Lifecycle.State.STARTED))
        assertFalse(seenByUser(Lifecycle.State.CREATED))
        assertFalse(seenByUser(Lifecycle.State.DESTROYED))
    }
}
