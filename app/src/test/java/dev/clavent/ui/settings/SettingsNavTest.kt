package dev.clavent.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsNavTest {
    @Test fun `provider back returns to models before leaving settings`() {
        val nav = SettingsNav()
        val chat = dev.clavent.ui.nav.Destination.CHAT
        nav.open(SettingsPage.MODELS, from = chat)
        nav.openProvider("opengo")
        nav.openProvider("opengo")
        assertEquals("opengo", nav.providerId)
        assertEquals(SettingsBack.Stay, nav.onBackKey(chat))
        assertNull(nav.providerId)
        assertEquals(SettingsPage.MODELS, nav.current)
        assertEquals(SettingsBack.Go(chat), nav.onBackKey(chat))
    }

    @Test fun `provider arrow pops only the detail and reset clears the selection`() {
        val nav = SettingsNav()
        nav.open(SettingsPage.MODELS)
        nav.openProvider("opengo")
        assertTrue(nav.back())
        assertEquals(listOf(SettingsPage.MODELS), nav.stack)
        assertNull(nav.providerId)
        nav.openProvider("opengo")
        nav.reset()
        assertNull(nav.providerId)
        assertTrue(nav.stack.isEmpty())
    }

    @Test fun `a part stands over its own page and a found row opens inside its part`() {
        val nav = SettingsNav()
        nav.openPart(SettingsPart.FUTURES_KEYS)
        assertNull(nav.part)
        nav.open(SettingsPage.FUTURES)
        nav.openPart(SettingsPart.MODEL_SERVICES)
        assertNull(nav.part)
        nav.openPart(SettingsPart.FUTURES_LIMITS)
        nav.openPart(SettingsPart.FUTURES_LIMITS)
        assertEquals(SettingsPart.FUTURES_LIMITS, nav.part)
        assertTrue(nav.back())
        assertNull(nav.part)
        assertEquals(SettingsPage.FUTURES, nav.current)
        nav.reset()
        nav.open(SettingsPage.FUTURES, "Demo", part = SettingsPart.FUTURES_KEYS)
        assertEquals(SettingsPart.FUTURES_KEYS, nav.part)
        assertEquals("Demo", nav.focus)
    }

    @Test fun `a service opened from the services part leads back to it`() {
        val nav = SettingsNav()
        nav.open(SettingsPage.MODELS)
        nav.openPart(SettingsPart.MODEL_SERVICES)
        nav.openProvider("opengo")
        assertNull(nav.part)
        nav.back()
        assertEquals(SettingsPart.MODEL_SERVICES, nav.part)
    }

    @Test fun `back from sub page returns to root`() {
        val nav = SettingsNav()
        nav.open(SettingsPage.PHONE_CONTROL)
        assertEquals(SettingsPage.PHONE_CONTROL, nav.current)
        assertTrue(nav.back())
        assertTrue(nav.stack.isEmpty())
        assertNull(nav.current)
    }

    @Test fun `back at root returns false`() {
        assertFalse(SettingsNav().back())
    }

    @Test fun `a page opened from an area returns there on back, once`() {
        val nav = SettingsNav()
        nav.open(SettingsPage.MODELS)
        nav.open(SettingsPage.SPORTS, from = dev.clavent.ui.nav.Destination.SPORTS)
        assertEquals(listOf(SettingsPage.SPORTS), nav.stack)
        assertNull(nav.exit())
        assertTrue(nav.back())
        assertEquals(dev.clavent.ui.nav.Destination.SPORTS, nav.exit())
        assertNull(nav.exit())
        nav.open(SettingsPage.PROACTIVE)
        nav.back()
        assertNull(nav.exit())
    }

    @Test fun `opening the shown page again does not stack it twice`() {
        val nav = SettingsNav()
        nav.open(SettingsPage.MODELS)
        nav.open(SettingsPage.MODELS)
        assertEquals(listOf(SettingsPage.MODELS), nav.stack)
    }
}

class CompactCountTest {
    @Test fun `compact count formats thousands and millions`() {
        assertEquals("950", compactCount(950))
        assertEquals("41K", compactCount(41_234))
        assertEquals("1.2M", compactCount(1_234_567))
        assertEquals("0", compactCount(0))
    }
}

/** Orion t6 A6: the system Back key on a settings page must pop that page, never jump to chat. */
class SettingsBackKeyTest {
    private val chat = dev.clavent.ui.nav.Destination.CHAT

    @Test fun `back on a page opened from the Settings list stays in Settings`() {
        val nav = SettingsNav()
        nav.open(SettingsPage.SPORTS)
        assertEquals(SettingsBack.Stay, nav.onBackKey(chat))
        assertTrue(nav.stack.isEmpty())
    }

    @Test fun `back on a page opened from an area returns to that area`() {
        val nav = SettingsNav()
        nav.open(SettingsPage.HEALTH, from = dev.clavent.ui.nav.Destination.HEALTH)
        assertEquals(SettingsBack.Go(dev.clavent.ui.nav.Destination.HEALTH), nav.onBackKey(chat))
    }

    @Test fun `back closes the page behind the page, then the page, then leaves`() {
        val nav = SettingsNav()
        nav.open(SettingsPage.TELL)
        nav.open(SettingsPage.PROACTIVE)
        assertEquals(SettingsBack.Stay, nav.onBackKey(chat))
        assertEquals(SettingsPage.TELL, nav.current)
        assertEquals(SettingsBack.Stay, nav.onBackKey(chat))
        assertTrue(nav.atHome)
        assertEquals(SettingsBack.Go(chat), nav.onBackKey(chat))
    }

    @Test fun `a page opened from an area leaves no page behind it`() {
        val nav = SettingsNav()
        nav.open(SettingsPage.APPEARANCE)
        nav.open(SettingsPage.HEALTH, from = dev.clavent.ui.nav.Destination.HEALTH)
        assertEquals(SettingsBack.Go(dev.clavent.ui.nav.Destination.HEALTH), nav.onBackKey(chat))
    }

    @Test fun `back on the Settings home leaves to the parent`() {
        assertEquals(SettingsBack.Go(chat), SettingsNav().onBackKey(chat))
    }

    @Test fun `a mcp-skills deep link opens the mcp and skills page`() {
        val nav = SettingsNav.deepLinked("clavent://open/mcp-skills")
        assertEquals(SettingsPage.MCP_SKILLS, nav.current)
        assertEquals(SettingsPage.MCP_SKILLS, SettingsNav.deepLinked("clavent://open/skills").current)
    }

    @Test fun `other deep links leave the settings stack at home`() {
        assertNull(SettingsNav.deepLinked("clavent://open/settings").current)
        assertNull(SettingsNav.deepLinked("clavent://open/budget").current)
        assertNull(SettingsNav.deepLinked(null).current)
        assertNull(SettingsNav.deepLinked("https://open/mcp-skills").current)
    }

    @Test fun `applyBackKey stays after a pop and goes at the home`() {
        val nav = SettingsNav()
        nav.open(SettingsPage.SPORTS)
        var gone: dev.clavent.ui.nav.Destination? = null
        nav.applyBackKey(chat) { gone = it }
        assertNull(gone)
        assertTrue(nav.stack.isEmpty())
        nav.applyBackKey(chat) { gone = it }
        assertEquals(chat, gone)
    }

    @Test fun `settingsPageFor names only the pages with a link of their own`() {
        assertEquals(SettingsPage.MCP_SKILLS, SettingsNav.settingsPageFor("clavent://open/mcp-skills"))
        assertEquals(SettingsPage.MCP_SKILLS, SettingsNav.settingsPageFor("clavent://open/skills"))
        assertEquals(SettingsPage.MCP_SKILLS, SettingsNav.settingsPageFor("clavent://open/MCP-SKILLS"))
        assertEquals(SettingsPage.GAPS, SettingsNav.settingsPageFor("clavent://open/gaps"))
        assertEquals(SettingsPage.OWN_TOOLS, SettingsNav.settingsPageFor("clavent://open/own-tools"))
        assertNull(SettingsNav.settingsPageFor("clavent://open/settings"))
        assertNull(SettingsNav.settingsPageFor("clavent://open/budget"))
        assertNull(SettingsNav.settingsPageFor("clavent://open/setup"))
        assertNull(SettingsNav.settingsPageFor(null))
        assertNull(SettingsNav.settingsPageFor("https://open/mcp-skills"))
    }

    @Test fun `back finds each list where it was left`() {
        val nav = SettingsNav()
        val home = nav.scroll
        nav.open(SettingsPage.TELL)
        val door = nav.scroll
        nav.open(SettingsPage.PROACTIVE)
        val page = nav.scroll
        assertEquals("three lists, three positions", 3, setOf(home, door, page).size)
        nav.back()
        assertSame(door, nav.scroll)
        nav.back()
        assertSame(home, nav.scroll)
        nav.open(SettingsPage.TELL)
        assertNotSame("a page opened anew starts at its top", door, nav.scroll)
        nav.reset()
        assertNotSame(home, nav.scroll)
    }
}
