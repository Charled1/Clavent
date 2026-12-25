package dev.clavent.ui.settings

import dev.clavent.engine.ProviderSpec
import dev.clavent.futures.FuturesSettingsTest
import dev.clavent.notify.QuietHours
import dev.clavent.ui.theme.SentenceWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class SettingsHomeTest {
    private fun said(template: String) = Said(template, SentenceWord("") {})

    @Test fun `every sentence keeps its own word when they are said in one breath`() {
        assertEquals("%1\$s first. Second %2\$s. %3\$s", inOneBreath(listOf(said("%1\$s first."), said("Second %1\$s."), said("%1\$s"))))
    }

    @Test fun `quiet hours start from the usual night and are kept where the rule reads them`() {
        val prefs = FuturesSettingsTest.FakePrefs()
        val nights = QuietNights(prefs)
        assertEquals(QuietNight(false, "22:00", "08:00"), nights.value)
        nights.set(QuietNight(true, "23:00", "07:30"))
        assertEquals(QuietNight(true, "23:00", "07:30"), QuietNights(prefs).value)
        assertTrue(QuietHours.active(prefs, LocalDateTime.of(2026, 12, 23, 23, 30)))
        nights.set(nights.value.copy(on = false))
        assertFalse(QuietHours.active(prefs, LocalDateTime.of(2026, 12, 23, 23, 30)))
        assertEquals("the hours stay for the next time", "23:00", QuietNights(prefs).value.from)
    }

    private fun spec(
        id: String,
        requiresKey: Boolean = true,
    ) = ProviderSpec(id, id, "https://example.com", ProviderSpec.API_CHAT, listOf("m"), requiresKey)

    @Test fun `usable providers need no key or have one stored`() {
        val defs = listOf(spec("open"), spec("local", requiresKey = false), spec("keyed"), spec("missing"))
        assertEquals(2, usableProviderCount(defs) { it == "keyed" })
        assertEquals(1, usableProviderCount(defs) { false })
        assertEquals(0, usableProviderCount(emptyList()) { true })
    }
}
