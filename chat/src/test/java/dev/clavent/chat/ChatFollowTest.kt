package dev.clavent.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** G1/D7: the scroll-down button's own animation must not switch follow off again. */
class ChatFollowTest {
    @Test fun `user scrolling away from the bottom stops following`() {
        assertFalse(followAfterScrollEvent(programmatic = false, scrolling = true, canScrollForward = true, currentFollow = true))
    }

    @Test fun `user scrolling to the bottom resumes following`() {
        assertTrue(followAfterScrollEvent(programmatic = false, scrolling = true, canScrollForward = false, currentFollow = false))
    }

    @Test fun `programmatic scroll to the bottom keeps following`() {
        // The audit bug: animateScrollToItem emits scrolling=true with more=true on the way
        // down, which used to flip follow back to false mid-animation.
        assertTrue(followAfterScrollEvent(programmatic = true, scrolling = true, canScrollForward = true, currentFollow = true))
        assertTrue(followAfterScrollEvent(programmatic = true, scrolling = true, canScrollForward = false, currentFollow = true))
    }

    @Test fun `no scroll in progress leaves follow unchanged`() {
        assertTrue(followAfterScrollEvent(programmatic = false, scrolling = false, canScrollForward = true, currentFollow = true))
        assertFalse(followAfterScrollEvent(programmatic = false, scrolling = false, canScrollForward = false, currentFollow = false))
    }
}
