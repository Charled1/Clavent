package dev.clavent.shizuku

import dev.clavent.tools.screen.AgentScreen
import org.junit.Assert.assertEquals
import org.junit.Test

/** Package, component and URI arguments passed to the Shizuku shell must stay one safely quoted word. */
class ShizukuShellQuoteTest {
    @Test fun `plain word is wrapped in single quotes`() {
        assertEquals("'abc'", AgentScreen.quote("abc"))
    }

    @Test fun `apostrophe is escaped so it cannot end the quoted word`() {
        assertEquals("'it'\\''s'", AgentScreen.quote("it's"))
    }

    @Test fun `trailing apostrophe stays inside the quoted word`() {
        assertEquals("'a'\\'''", AgentScreen.quote("a'"))
    }
}
