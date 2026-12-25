package dev.clavent.ui

import androidx.compose.foundation.layout.Column
import dev.clavent.R
import dev.clavent.futures.FuturesStatus
import dev.clavent.sourceText
import dev.clavent.sports.Board
import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.Leagues
import dev.clavent.sports.MemoryKv
import dev.clavent.sports.Side
import dev.clavent.sports.Sport
import dev.clavent.sports.SportsHub
import dev.clavent.sports.SportsPrefs
import dev.clavent.sports.UnsupportedSource
import dev.clavent.sports.ui.DayContent
import dev.clavent.ui.futures.CockpitStatus
import dev.clavent.ui.settings.PlainSlider
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.settings.SubagentTemplateEditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale

/** What the walk through the phone on 2026-12-16 found unclear, as a user reads it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h2400dp-xhdpi")
class DeviceWalkTest {
    private val turkish by lazy { localizedContext(Locale.forLanguageTag("tr")) }

    private fun with(block: (ComposeRenderHarness) -> Unit) {
        val harness = ComposeRenderHarness()
        try {
            block(harness)
        } finally {
            harness.dispose()
        }
    }

    private fun source(path: String) = File("src/main/java/dev/clavent/$path").readText()

    @Test fun leaguesThatCouldNotBeReadAreTriedAgainFromTheirNote() =
        with { harness ->
            val hub = SportsHub(UnsupportedSource, SportsPrefs(MemoryKv()), { 0L })
            val game =
                Game(
                    id = "g",
                    leagueId = "tur.1",
                    sport = Sport.FOOTBALL,
                    start = 0L,
                    state = GameState.PRE,
                    clock = "",
                    home = Side("a", "Ada", "AD", null),
                    away = Side("b", "Sahil", "SH", null),
                )
            var tries = 0
            val activity =
                harness.render {
                    Column {
                        DayContent(hub, Board(listOf(game), listOf(Leagues.byId("eng.1")!!)), null, true, null, { tries++ }, {})
                    }
                }
            harness.click(activity, "Eksikleri yeniden dene")
            assertEquals(1, tries)
        }

    @Test fun theRealAndTheVirtualAccountHaveTheirOwnLines() =
        with { harness ->
            val status = FuturesStatus(demo = false, tradesToday = 0, limit = 1, paperOpen = 3)
            val activity = harness.render { CockpitStatus(false, null, 5, { 0L }, status) }
            harness.assertTextShown(activity, "Gerçek: bugün 0/1 işlem")
            harness.assertTextShown(activity, "Sanal: 3 açık")
        }

    @Test fun aHelpersToolsAreSaidInWords() =
        with { harness ->
            val activity = harness.render { SubagentTemplateEditor(null, emptySet(), {}) { null } }
            harness.click(activity, activity.getString(R.string.subagent_tools_web))
            harness.assertTextShown(activity, "İnternette ara")
            assertFalse("web_search" in harness.allTexts(activity))
        }

    @Test fun aSlidersNumberCanBeTyped() =
        with { harness ->
            val activity = harness.render { PlainSlider("Sınır", 40, 5..100) {} }
            harness.click(activity, "40")
            harness.assertTextShown(activity, "5 ile 100 arasında")
        }

    @Test fun aPageHasTheNameOfItsDoor() {
        assertEquals(turkish.getString(R.string.apps_title), turkish.getString(SettingsPage.MINI_APPS.title))
        assertEquals("Verdiğin izinler", turkish.getString(SettingsPage.APPROVALS.title))
        assertTrue("Destination.MEMORY to R.string.nav_memory" in source("MainActivity.kt"))
        assertTrue("DrawerPlace(CpIcons.Layers, stringResource(R.string.apps_title)" in source("ui/chat/ChatDrawer.kt"))
    }

    @Test fun technicalWordsAreGone() {
        val notes = turkish.resources.getStringArray(R.array.release_notes_lines).joinToString()
        assertFalse(notes, "unavailable" in notes)
        listOf(
            R.string.rotate_token,
            R.string.pc_connect_copy_token,
            R.string.pc_connect_confirm_detail,
            R.string.batch_prompt,
            R.string.explicit_error_secret,
        ).map(turkish::getString)
            .forEach { assertFalse(it, Regex("(?i)token|prompt|phone-mcp").containsMatchIn(it)) }
    }

    /** A toast lies over the microphone; the composer says it in its own line. */
    @Test fun aVoiceProblemIsNotAToast() {
        val chat = sourceText("src/main/java/dev/clavent/ui/ChatScreen.kt").replace(Regex("\\s+"), " ")
        val toast = Regex("""makeText\( ?ctx, ctx\.getString\((voiceErrorText|R\.string\.voice_)""")
        assertFalse(toast.containsMatchIn(chat))
    }
}
