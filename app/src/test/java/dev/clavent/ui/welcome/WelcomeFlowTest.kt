package dev.clavent.ui.welcome

import dev.clavent.R
import dev.clavent.engine.StartArea
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WelcomeFlowTest {
    @Test fun `back goes one page back and never undoes a connected model`() {
        assertNull(WelcomeFlow.back(WelcomeStage.HELLO))
        assertEquals(WelcomeStage.SERVICE, WelcomeFlow.back(WelcomeStage.KEY))
        assertEquals(WelcomeStage.HELLO, WelcomeFlow.back(WelcomeStage.DETAIL))
        assertEquals(WelcomeStage.AREAS, WelcomeFlow.back(WelcomeStage.SERVICE))
        assertEquals(WelcomeStage.FIRST, WelcomeFlow.back(WelcomeStage.FIRST))
    }

    @Test fun `only who wants the phone used sees the permissions`() {
        assertEquals(WelcomeStage.PHONE, WelcomeFlow.afterWay(usesPhone = true))
        assertEquals(WelcomeStage.FIRST, WelcomeFlow.afterWay(usesPhone = false))
    }

    @Test fun `the first questions are about what was picked`() {
        assertEquals(listOf(R.string.first_budget, R.string.first_health, R.string.welcome_job_what), firstQuestions(listOf(StartArea.HEALTH, StartArea.BUDGET)))
        assertEquals(5, firstQuestions(StartArea.entries).size)
    }

    @Test fun `the thread only grows`() {
        val way = listOf(WelcomeStage.HELLO, WelcomeStage.AREAS, WelcomeStage.SERVICE, WelcomeStage.KEY, WelcomeStage.WAY, WelcomeStage.PHONE, WelcomeStage.FIRST)
        assertTrue(way.map(WelcomeFlow::progress).zipWithNext().all { (a, b) -> b > a })
    }
}
