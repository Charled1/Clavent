package dev.clavent

import dev.clavent.tools.apps.OpenScreens
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.settings.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Launch-intent resolution shared by the cold start (`onCreate`) and the warm start (`onNewIntent`,
 * delivered while the app is already open): the same strict validation must produce the same
 * destination and Settings sub-page on both paths.
 */
class LaunchNavTest {
    private fun resolve(
        data: String? = null,
        tab: String? = null,
        action: String? = null,
        allowNewChat: Boolean = true,
    ): NavRequest = LaunchNav.resolve(LaunchIntent(data, tab, action, allowNewChat, 0, null))

    @Test fun `mcp-skills deep link resolves to Settings on the MCP and skills page`() {
        for (link in listOf("clavent://open/mcp-skills", "clavent://open/skills", "clavent://open/MCP-SKILLS")) {
            val r = resolve(data = link)
            assertEquals(link, Destination.SETTINGS, r.destination)
            assertEquals(link, SettingsPage.MCP_SKILLS, r.settingsPage)
            assertTrue(link, r.hasExplicitNavigation)
            assertEquals(link, Destination.SETTINGS, LaunchNav.warmDestination(r))
        }
    }

    @Test fun `a screen counts as shown only when it is the one in front`() {
        val book = resolve(data = "clavent://open/gaps")
        OnScreen.place = NavPlace(Destination.CHAT, null)
        OnScreen.resumed = true
        assertFalse(OnScreen.shows(book))
        OnScreen.place = NavPlace(Destination.SETTINGS, SettingsPage.MCP_SKILLS)
        assertFalse("another settings page", OnScreen.shows(book))
        OnScreen.place = NavPlace(Destination.SETTINGS, SettingsPage.GAPS)
        assertTrue(OnScreen.shows(book))
        OnScreen.resumed = false
        assertFalse("the app is not in front", OnScreen.shows(book))
    }

    @Test fun `every allowlisted link resolves to its destination on the warm path too`() {
        for (id in OpenScreens.ids - "today") {
            val r = resolve(data = "clavent://open/$id")
            assertEquals(id, MainActivity.deepLinkDestination("clavent://open/$id"), r.destination)
            assertEquals(id, r.destination, LaunchNav.warmDestination(r))
        }
        assertEquals(Destination.BUDGET, resolve(data = "clavent://open/budget").destination)
        assertEquals(Destination.DIAGNOSTICS, resolve(data = "clavent://open/diag").destination)
        assertEquals(Destination.SETTINGS, resolve(data = "clavent://open/settings").destination)
        assertNull(resolve(data = "clavent://open/settings").settingsPage)
    }

    @Test fun `the today link and the digest notification open the home page`() {
        for (r in listOf(resolve(data = "clavent://open/today"), resolve(tab = "TODAY"))) {
            assertEquals(Destination.CHAT, r.destination)
            assertTrue("home is a chat with nothing in it", r.newChat)
        }
        val restored = resolve(tab = "TODAY", allowNewChat = false)
        assertEquals(Destination.CHAT, restored.destination)
        assertFalse("a restored activity keeps the chat it was in", restored.newChat)
    }

    @Test fun `unknown or malformed links navigate nowhere`() {
        val ignored =
            listOf(
                null,
                "",
                "clavent://open",
                "clavent://open/",
                "clavent://open/setup",
                "clavent://open/nope",
                "clavent://open/../../etc",
                "https://open/mcp-skills",
                "clavent://other/mcp-skills",
                "clavent://open/mcp-skills junk",
            )
        for (link in ignored) {
            val r = resolve(data = link)
            assertNull("link=$link", r.destination)
            assertNull("link=$link", r.settingsPage)
            assertFalse("link=$link", r.hasExplicitNavigation)
            assertNull("link=$link", LaunchNav.warmDestination(r))
        }
    }

    @Test fun `query and fragment never change the destination or the settings page`() {
        val r = resolve(data = "clavent://open/mcp-skills?screen=budget&text=send+this#futures")
        assertEquals(Destination.SETTINGS, r.destination)
        assertEquals(SettingsPage.MCP_SKILLS, r.settingsPage)
    }

    @Test fun `the tab extra keeps its legacy allowlist`() {
        assertEquals(Destination.BUDGET, resolve(tab = "BUDGET").destination)
        assertEquals(Destination.DIAGNOSTICS, resolve(tab = "DIAG").destination)
        assertEquals(Destination.SETTINGS, resolve(tab = "SETUP").destination)
        assertNull(resolve(tab = "SETUP").settingsPage)
        assertNull(resolve(tab = "nope").destination)
        assertFalse(resolve(tab = "nope").hasExplicitNavigation)
    }

    @Test fun `a deep link wins over the tab extra`() {
        val r = resolve(data = "clavent://open/budget", tab = "SETTINGS")
        assertEquals(Destination.BUDGET, r.destination)
    }

    @Test fun `new-chat only counts on a fresh delivery`() {
        val fresh = resolve(action = MainActivity.ACTION_NEW_CHAT, allowNewChat = true)
        assertTrue(fresh.newChat)
        assertEquals(Destination.CHAT, fresh.destination)
        assertEquals(Destination.CHAT, LaunchNav.warmDestination(fresh))
        val restored = resolve(action = MainActivity.ACTION_NEW_CHAT, allowNewChat = false)
        assertFalse(restored.newChat)
        assertNull(restored.destination)
        assertFalse(restored.hasExplicitNavigation)
    }

    @Test fun `budget tab and proposal id are validated`() {
        fun withExtras(
            budgetTab: Int = 0,
            proposal: String? = null,
        ): NavRequest = LaunchNav.resolve(LaunchIntent(null, null, null, true, budgetTab, proposal))

        assertEquals(2, withExtras(budgetTab = 2).budgetTab)
        assertEquals(0, withExtras(budgetTab = 99).budgetTab)
        assertEquals(0, withExtras(budgetTab = -1).budgetTab)
        assertEquals("p-1_AB", withExtras(proposal = "p-1_AB").proposalId)
        assertNull(withExtras(proposal = "bad id!").proposalId)
        assertNull(withExtras(proposal = "x".repeat(65)).proposalId)
        assertNull(withExtras(proposal = "").proposalId)
    }

    @Test fun `a strategy notice opens the futures screen on that strategy`() {
        fun tapped(strategy: String?) = LaunchNav.resolve(LaunchIntent(null, "FUTURES", null, true, 0, null, strategy))

        assertEquals(Destination.FUTURES, tapped("S4").destination)
        assertEquals("S4", tapped("S4").strategyId)
        assertNull(tapped("S4 or 1=1").strategyId)
        assertNull(tapped(null).strategyId)
    }

    @Test fun `a request without navigation leaves the warm destination alone`() {
        val r = resolve()
        assertNull(LaunchNav.warmDestination(r))
        assertFalse(r.newChat)
    }

    @Test fun `open screen links are built only for allowlisted ids`() {
        assertEquals("clavent://open/mcp-skills", LaunchNav.openScreenLink("mcp-skills"))
        assertEquals("clavent://open/skills", LaunchNav.openScreenLink("skills"))
        assertEquals("clavent://open/budget", LaunchNav.openScreenLink("budget"))
        assertNull(LaunchNav.openScreenLink("setup"))
        assertNull(LaunchNav.openScreenLink("nope"))
        assertNull(LaunchNav.openScreenLink("../mcp-skills"))
        assertNull(LaunchNav.openScreenLink("mcp-skills/extra"))
        assertNull(LaunchNav.openScreenLink(""))
    }
}
