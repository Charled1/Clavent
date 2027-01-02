package dev.clavent

import dev.clavent.tools.apps.OpenScreens
import dev.clavent.ui.nav.Destination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** `clavent://open/<screen>` deep links may only navigate, and only to allowlisted screens. */
class DeepLinkTest {
    @Test fun `each allowlisted screen opens its destination`() {
        val expected =
            mapOf(
                "chat" to Destination.CHAT,
                "today" to Destination.TODAY,
                "apps" to Destination.APPS,
                "automations" to Destination.AUTOMATION,
                "tasks" to Destination.AUTOMATION,
                "checklists" to Destination.CHECKLISTS,
                "budget" to Destination.BUDGET,
                "memory" to Destination.MEMORY,
                "futures" to Destination.FUTURES,
                "health" to Destination.HEALTH,
                "sports" to Destination.SPORTS,
                "proactive" to Destination.PROACTIVE,
                "goals" to Destination.GOALS,
                "opportunity" to Destination.OPPORTUNITY,
                "social" to Destination.SOCIAL,
                "settings" to Destination.SETTINGS,
                "diagnostics" to Destination.DIAGNOSTICS,
            )
        for ((id, dest) in expected) {
            assertEquals(id, dest, MainActivity.deepLinkDestination("clavent://open/$id"))
            assertTrue("allowlist is missing $id", id in OpenScreens.ids)
        }
        assertTrue("setup wizard stays off the allowlist", "setup" !in OpenScreens.ids)
    }

    @Test fun `aliases and letter case are accepted`() {
        assertEquals(Destination.AUTOMATION, MainActivity.deepLinkDestination("clavent://open/automation"))
        assertEquals(Destination.DIAGNOSTICS, MainActivity.deepLinkDestination("clavent://open/diag"))
        assertEquals(Destination.DIAGNOSTICS, MainActivity.deepLinkDestination("clavent://open/DIAGNOSTICS"))
        assertEquals(Destination.BUDGET, MainActivity.deepLinkDestination("CLAVENT://OPEN/Budget"))
    }

    @Test fun `unknown or malformed links are ignored`() {
        val ignored =
            listOf<String?>(
                null,
                "",
                "   ",
                "clavent://open",
                "clavent://open/",
                "clavent://open/setup",
                "clavent://open/nope",
                "clavent://open/../../etc",
                "clavent://open/..",
                "https://open/diagnostics",
                "clavent://other/diagnostics",
                "clavent://open/diagnostics junk",
                "clavent://open/%",
                "not a uri",
            )
        for (uri in ignored) assertNull("uri=$uri", MainActivity.deepLinkDestination(uri))
    }

    @Test fun `query and fragment never change the destination`() {
        assertEquals(
            Destination.DIAGNOSTICS,
            MainActivity.deepLinkDestination("clavent://open/diagnostics?screen=budget&text=send+this"),
        )
        assertEquals(Destination.BUDGET, MainActivity.deepLinkDestination("clavent://open/budget#futures"))
        assertNull(MainActivity.deepLinkDestination("clavent://open/?screen=budget"))
    }

    @Test fun `extra path segments stay on the first screen`() {
        assertEquals(Destination.DIAGNOSTICS, MainActivity.deepLinkDestination("clavent://open/diagnostics/extra"))
    }

    @Test fun `the manifest advertises the orion open deep link`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("""android:scheme="clavent""""))
        assertTrue(manifest.contains("""android:host="open""""))
        assertTrue(manifest.contains("android.intent.category.BROWSABLE"))
    }

    @Test fun `an ignored link falls back to the home screen`() {
        assertEquals(
            Destination.CHAT,
            MainActivity.launchDestination(MainActivity.deepLinkDestination("clavent://open/nope"), showWizard = false),
        )
    }

    @Test fun `the mcp and skills screen is a navigation destination`() {
        assertEquals(Destination.SETTINGS, MainActivity.deepLinkDestination("clavent://open/mcp-skills"))
        assertEquals(Destination.SETTINGS, MainActivity.deepLinkDestination("clavent://open/skills"))
        assertEquals(Destination.SETTINGS, MainActivity.deepLinkDestination("clavent://open/MCP-SKILLS"))
        assertTrue("mcp-skills" in OpenScreens.ids)
        assertTrue("skills" in OpenScreens.ids)
        assertEquals("SETTINGS", OpenScreens.destinationName("mcp-skills"))
    }

    @Test fun `the main activity is reused so warm deep links arrive via onNewIntent`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:launchMode=\"singleTop\""))
    }
}
