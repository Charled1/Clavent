package dev.clavent.ui.settings

import dev.clavent.R
import dev.clavent.settings.AppSettings
import dev.clavent.settings.HealthInputs
import dev.clavent.settings.HealthIssue
import dev.clavent.selfadb.PrivilegedBackendChoice
import dev.clavent.setup.ShizukuSetup
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The settings of maketler-13 at work: what is tapped does what it says, and what works takes no room. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h1800dp-xhdpi")
class CalmPagesTest {
    private fun with(block: (ComposeRenderHarness) -> Unit) {
        val harness = ComposeRenderHarness()
        try {
            block(harness)
        } finally {
            harness.dispose()
        }
    }

    private val fine = HealthInputs(engineReady = true, accessibility = true, privileged = true, notificationListener = true, batteryUnrestricted = true)

    @Test fun theHomeOpensASubjectAnAreaAndThePause() =
        with { harness ->
            val done = mutableListOf<Any>()
            val ui = SettingsHomeUi(null, HOME_SUBJECTS.map { HomeRow(it, null) }, paused = false)
            val activity = harness.render { SettingsHomeView(ui, SettingsHomeActs({ done += it }, { done += it }, { done += it })) {} }
            HOME_SUBJECTS.forEach { harness.click(activity, activity.getString(it.title)) }
            harness.click(activity, activity.getString(R.string.nav_futures))
            harness.click(activity, activity.getString(R.string.home_pause))
            assertEquals(HOME_SUBJECTS + SettingsPage.FUTURES + true, done)
        }

    @Test fun whatWaitsStandsOnTopWithItsOneAction() =
        with { harness ->
            var fixed = 0
            val ui = SettingsHomeUi(SettingsTrouble("Kesik", "Yapamadıklarım", "Bağla") { fixed++ }, emptyList(), paused = false)
            val activity = harness.render { SettingsHomeView(ui, SettingsHomeActs()) {} }
            harness.click(activity, "Bağla")
            assertEquals(1, fixed)
        }

    @Test fun aFoundSwitchWorksInTheResultsAndAnythingElseLeadsToItsPlace() =
        with { harness ->
            val on = MutableStateFlow(false)
            var opened: SearchHit? = null
            var asked: String? = null
            val quiet = SearchHit(SettingsPage.TELL, R.string.quiet_hours)
            val hits = listOf(quiet, SearchHit(SettingsPage.CONVERSATION, R.string.set_speak))
            val activity =
                harness.render {
                    SettingsFound(" ses ", hits, mapOf(R.string.set_speak to LiveSetting(null, on) { on.value = it }), { opened = it }) { asked = it }
                }
            harness.click(activity, activity.getString(R.string.set_speak))
            assertTrue(on.value)
            assertNull(opened)
            harness.click(activity, activity.getString(R.string.quiet_hours))
            assertEquals(quiet, opened)
            harness.click(activity, activity.getString(R.string.search_ask, "ses"))
            assertEquals("ses", asked)
        }

    @Test fun nothingFoundStillOffersToAsk() =
        with { harness ->
            val activity = harness.render { SettingsFound("zzz", emptyList(), emptyMap(), {}, {}) }
            harness.assertTextShown(activity, activity.getString(R.string.settings_search_none))
            harness.assertTextShown(activity, activity.getString(R.string.search_ask, "zzz"))
        }

    @Test fun theWayOfAskingIsPickedInItsSheet() =
        with { harness ->
            var picked: Int? = null
            val activity = harness.render { ModeWays(2) { picked = it } }
            harness.click(activity, activity.getString(R.string.home_mode_weighty))
            assertEquals(1, picked)
        }

    @Test fun workingConnectionsAreOneSentence() =
        with { harness ->
            val activity = harness.render { LinksView(LinksUi(fine, PrivilegedBackendChoice.SHIZUKU_ONLY, 0, 0, null), LinksActs()) }
            Way.entries.forEach { harness.assertTextGone(activity, activity.getString(it.title())) }
            harness.assertTextShown(activity, activity.getString(R.string.links_works_all))
        }

    @Test fun aCutConnectionBringsItsOwnFix() =
        with { harness ->
            var fixed: HealthIssue? = null
            val cut = fine.copy(privileged = false, shizuku = ShizukuSetup.NOT_RUNNING)
            val activity =
                harness.render { LinksView(LinksUi(cut, PrivilegedBackendChoice.SHIZUKU_ONLY, 0, 0, null), LinksActs(fix = { fixed = it })) }
            harness.assertTextShown(activity, activity.getString(R.string.links_cut_change))
            harness.click(activity, activity.getString(R.string.links_fix_change))
            assertEquals(HealthIssue.PRIVILEGED, fixed)
        }

    @Test fun theBubbleIsSwitchedInItsSheet() =
        with { harness ->
            var want: Boolean? = null
            val activity = harness.render { BubbleWays(BubbleStand.SHOWN) { want = it } }
            harness.click(activity, activity.getString(R.string.tell_bubble_off))
            assertEquals(false, want)
        }

    @Test fun theTalkPageOpensItsPartsAndTurnsTheVoice() =
        with { harness ->
            val parts = mutableListOf<SettingsPart>()
            var turned = 0
            val style = TalkWord(AppSettings.PERSONALITIES.map { it.first }, 0) {}
            val activity =
                harness.render {
                    TalkView(style, null, TalkVoice(aloud = true, name = "Deniz", archive = true, role = "-"), TalkActs({ turned++ }) { parts += it })
                }
            harness.clickWord(activity, activity.getString(R.string.talk_word_aloud))
            listOf(R.string.talk_part_voice, R.string.live_set_title, R.string.assistant_role_title, R.string.talk_archive_title)
                .forEach { harness.click(activity, activity.getString(it)) }
            assertEquals(1, turned)
            assertEquals(listOf(SettingsPart.TALK_VOICE, SettingsPart.TALK_LIVE, SettingsPart.TALK_ROLE, SettingsPart.TALK_OLD), parts)
        }

    @Test fun theNotebookPutsAWaitingToolForward() =
        with { harness ->
            val opened = mutableListOf<SettingsPage>()
            val activity = harness.render { NotebookView(NotebookUi(waiting = 1, memories = 4)) { opened += it } }
            harness.click(activity, activity.getString(R.string.vd_look))
            harness.click(activity, activity.getString(R.string.book_learned))
            assertEquals(listOf(SettingsPage.OWN_TOOLS, SettingsPage.MEMORY), opened)
        }

    @Test fun theBackupLineSaysWhenOrThatThereIsNone() =
        with { harness ->
            val activity = harness.render { LookView(LookUi(AppSettings.Theme.DARK, AppSettings.LaunchScreen.HOME, true, 0L), LookActs()) }
            harness.assertTextShown(activity, activity.getString(R.string.look_no_backup))
        }
}
