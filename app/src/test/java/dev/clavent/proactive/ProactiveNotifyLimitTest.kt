package dev.clavent.proactive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveNotifyLimitTest {
    @Test fun under_the_limit_is_allowed() = assertTrue(NotifyLimit.allow(2, 3, quiet = false, appShowing = false))

    @Test fun at_the_limit_is_not() = assertFalse(NotifyLimit.allow(3, 3, quiet = false, appShowing = false))

    @Test fun zero_limit_never_notifies() = assertFalse(NotifyLimit.allow(0, 0, quiet = false, appShowing = false))

    @Test fun quiet_hours_block() = assertFalse(NotifyLimit.allow(0, 3, quiet = true, appShowing = false))

    @Test fun open_app_blocks() = assertFalse(NotifyLimit.allow(0, 3, quiet = false, appShowing = true))
}
