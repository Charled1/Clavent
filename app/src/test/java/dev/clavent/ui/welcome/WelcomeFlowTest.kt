package dev.clavent.ui.welcome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WelcomeFlowTest {
    @Test fun `back goes one page back and never undoes a connected model`() {
        assertNull(WelcomeFlow.back(WelcomeStage.HELLO))
        assertEquals(WelcomeStage.SERVICE, WelcomeFlow.back(WelcomeStage.KEY))
        assertEquals(WelcomeStage.HELLO, WelcomeFlow.back(WelcomeStage.DETAIL))
        assertEquals(WelcomeStage.FIRST, WelcomeFlow.back(WelcomeStage.FIRST))
    }

    @Test fun `only who wants the phone used sees the permissions`() {
        assertEquals(WelcomeStage.PHONE, WelcomeFlow.afterModel(usesPhone = true))
        assertEquals(WelcomeStage.FIRST, WelcomeFlow.afterModel(usesPhone = false))
    }

    @Test fun `the thread only grows`() {
        val way = listOf(WelcomeStage.HELLO, WelcomeStage.WAY, WelcomeStage.SERVICE, WelcomeStage.KEY, WelcomeStage.PHONE, WelcomeStage.FIRST)
        assertTrue(way.map(WelcomeFlow::progress).zipWithNext().all { (a, b) -> b > a })
    }
}
