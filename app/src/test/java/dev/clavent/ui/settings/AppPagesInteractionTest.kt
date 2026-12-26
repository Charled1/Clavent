package dev.clavent.ui.settings

import androidx.activity.ComponentActivity
import dev.clavent.R
import dev.clavent.backup.BackupContent
import dev.clavent.backup.BackupContentState
import dev.clavent.settings.AppSettings
import dev.clavent.support.CoffeeCard
import dev.clavent.support.CoffeeView
import dev.clavent.support.StarCard
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.update.ReleaseAsset
import dev.clavent.update.ReleaseCandidate
import dev.clavent.update.UpdateFailure
import dev.clavent.update.UpdateUiState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h1400dp-xhdpi")
class AppPagesInteractionTest {
    private fun with(block: (ComposeRenderHarness) -> Unit) {
        val harness = ComposeRenderHarness()
        try {
            block(harness)
        } finally {
            harness.dispose()
        }
    }

    @Test fun aThemeIsPickedFromItsPicture() =
        with { harness ->
            assertEquals(3, APPEARANCE_THEME_ORDER.map(::lookThemeWord).toSet().size)
            val activity =
                harness.render {
                    ThemeChoiceRow(AppSettings.Theme.DARK) {}
                }
            harness.assertTextShown(activity, activity.getString(R.string.theme_light))
        }

    @Test fun coffeePageOpensTheLinkAndAsksForTheCode() =
        with { harness ->
            val done = mutableListOf<Any>()
            val activity =
                harness.render { CoffeeView(false, { done += "open" }) { done += "given" } }
            listOf(R.string.coffee_buy, R.string.coffee_given).forEach { harness.click(activity, activity.getString(it)) }
            assertEquals("no support without the code", listOf<Any>("open"), done)
        }

    @Test fun coffeeCardHasThreeWaysOut() =
        with { harness ->
            val done = mutableListOf<String>()
            val activity = harness.render { CoffeeCard({ done += "open" }, { done += "given" }, { done += "later" }) }
            listOf(R.string.coffee_buy, R.string.coffee_given, R.string.coffee_later).forEach { harness.click(activity, activity.getString(it)) }
            assertEquals(listOf("open", "later"), done)
        }

    @Test fun everyDoorOfTheAboutPageOpens() =
        with { harness ->
            val opened = mutableListOf<Any>()
            val activity =
                harness.render {
                    AboutView("9.9.9-abc", 7, {}, { opened += "tour" }, { opened += "setup" }, { opened += "star" }) { opened += it }
                }
            harness.assertTextShown(activity, activity.getString(R.string.abt_said, "9.9.9"))
            listOf(
                R.string.about_tour,
                R.string.about_setup,
                R.string.about_star,
                R.string.release_notes_title,
                R.string.privacy_title,
                R.string.feedback_title,
                R.string.coffee_title,
                R.string.licences_title,
            ).forEach { harness.click(activity, activity.getString(it)) }
            assertEquals(
                listOf<Any>(
                    "tour",
                    "setup",
                    "star",
                    SettingsPage.RELEASE_NOTES,
                    SettingsPage.PRIVACY,
                    SettingsPage.FEEDBACK,
                    SettingsPage.COFFEE,
                    SettingsPage.LICENSES,
                ),
                opened,
            )
        }

    @Test fun theStarCardHasTwoWaysOut() =
        with { harness ->
            val done = mutableListOf<String>()
            val activity = harness.render { StarCard({ done += "open" }) { done += "no" } }
            listOf(R.string.star_give, R.string.star_no).forEach { harness.click(activity, activity.getString(it)) }
            assertEquals(listOf("open", "no"), done)
        }

    @Test fun whatHappensWithANewVersionIsPicked() =
        with { harness ->
            val picked = mutableListOf<AppSettings.UpdateMode>()
            val activity = harness.render { UpdateModePick(AppSettings.UpdateMode.TELL) { picked += it } }
            harness.click(activity, activity.getString(R.string.update_mode_title))
            harness.click(activity, activity.getString(R.string.update_mode_download))
            assertEquals(listOf(AppSettings.UpdateMode.DOWNLOAD), picked)
        }

    private val candidate =
        ReleaseAsset("app.apk", "https://example.com/app.apk", 1).let { ReleaseCandidate("v9.9.9", "9.9.9", "Örnek not", it, it) }

    private fun update(
        state: UpdateUiState,
        tap: Int?,
        expected: String?,
    ) = with { harness ->
        val done = mutableListOf<String>()
        val activity = harness.render { UpdateView(state, { done += "check" }, { done += it.tag }, { done += "install" }, { done += "allow" }) }
        if (tap != null) harness.click(activity, activity.getString(tap))
        assertEquals(listOfNotNull(expected), done)
    }

    @Test fun theUpdateOffersOneStepAtATime() {
        update(UpdateUiState.Idle, R.string.abt_check, "check")
        update(UpdateUiState.UpToDate, R.string.abt_check, "check")
        update(UpdateUiState.Available(candidate), R.string.about_update_install, "v9.9.9")
        update(UpdateUiState.Failed(UpdateFailure.NETWORK), R.string.abt_again, "check")
    }

    @Test fun theNotesOfANewVersionAreShownInTheReadersLanguage() {
        val both = "## English\n\n- A new page\n\n## Türkçe\n\n- Yeni bir sayfa\n- İkinci satır\n"
        assertEquals("• Yeni bir sayfa\n• İkinci satır", notesIn(both, "tr"))
        assertEquals("• A new page", notesIn(both, "en"))
        assertEquals("• A new page", notesIn(both, "de"))
        assertEquals("Tek dilde not", notesIn("Tek dilde not", "tr"))
        assertEquals("", notesIn("", "tr"))
    }

    @Test fun aClosedChannelOffersNothing() =
        with { harness ->
            val activity = harness.render { UpdateView(UpdateUiState.ChannelClosed, {}, {}, {}, {}) }
            harness.assertTextShown(activity, activity.getString(R.string.about_update_channel_closed))
            harness.assertTextGone(activity, activity.getString(R.string.abt_check))
        }

    @Test fun exportSaysHowMuchGoesOut() =
        with { harness ->
            val toggled = mutableListOf<ExportKind>()
            var ran = 0
            val activity =
                harness.render {
                    ExportCentreContent(ExportCentreState(setOf(ExportKind.BUDGET, ExportKind.DOCTOR)), "Aralık 2026", { toggled += it }) { ran++ }
                }
            harness.assertTextShown(activity, activity.resources.getQuantityString(R.plurals.exp_said, 2, 2))
            harness.click(activity, activity.getString(R.string.backup_page_title))
            harness.click(activity, activity.resources.getQuantityString(R.plurals.export_cta, 2, 2))
            assertEquals(listOf(ExportKind.BACKUP), toggled)
            assertEquals(1, ran)
        }

    @Test fun aBackupSaysWhatStaysOutAndWarnsOnlyWhenKeysGoIn() {
        fun page(
            secrets: Boolean,
            check: (ComposeRenderHarness, ComponentActivity) -> Unit,
        ) = with { harness ->
            var created = 0
            var restored = 0
            val activity =
                harness.render { BackupContent(BackupContentState(false, secrets, null), {}, { created++ }) { restored++ } }
            check(harness, activity)
            harness.click(activity, activity.getString(R.string.backup_create_now))
            harness.click(activity, activity.getString(R.string.backup_pick_file))
            assertEquals(1 to 1, created to restored)
        }
        page(secrets = false) { harness, activity ->
            harness.assertTextShown(activity, activity.getString(R.string.bak_keys_detail))
            harness.assertTextGone(activity, activity.getString(R.string.backup_include_secrets_warn))
        }
        page(secrets = true) { harness, activity ->
            harness.assertTextGone(activity, activity.getString(R.string.bak_keys_detail))
            harness.assertTextShown(activity, activity.getString(R.string.backup_include_secrets_warn))
        }
    }

    @Test fun aComponentShowsItsAddressBeforeItOpens() =
        with { harness ->
            val entry = LicenseEntry("Örnek Kitaplık", "1.0", "MIT", "https://example.com/lib")
            var left = 0
            val activity = harness.render { LicensesContent(listOf(entry)) { left++ } }
            harness.assertTextGone(activity, entry.name)
            harness.click(activity, "MIT")
            harness.click(activity, entry.name)
            harness.assertTextShown(activity, entry.url)
            assertEquals(0, left)
            harness.click(activity, activity.getString(R.string.licences_open_url))
            assertEquals(1, left)
        }

    @Test fun olderReleasesOpenWhereTheyStand() =
        with { harness ->
            val entries = parseReleaseNotes(listOf("2.0.0|2026-12-20|new|Yeni not", "1.0.0|2026-12-01|fixed|Eski not"))
            val activity = harness.render { ReleaseNotesView(entries, "2.0.0-abc") }
            harness.assertTextShown(activity, "Yeni not")
            harness.assertTextGone(activity, "Eski not")
            harness.click(activity, "1.0.0")
            harness.assertTextShown(activity, "Eski not")
        }
}
