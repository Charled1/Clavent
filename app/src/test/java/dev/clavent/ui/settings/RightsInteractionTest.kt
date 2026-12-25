package dev.clavent.ui.settings

import dev.clavent.R
import dev.clavent.apivault.ApiStatus
import dev.clavent.engine.AgentLimits
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h1400dp-xhdpi")
class RightsInteractionTest {
    @Test fun theOtherAppsOpenFromTheirFoldAndTheirRuleIsOneTapAway() {
        val harness = ComposeRenderHarness()
        val other = AppAccessRowUi("example.notes", "Defter", false, null, null, null, null, false, false)
        var opened: AppAccessRowUi? = null
        try {
            val activity = harness.render { AppAccessContent("soruyorum", emptyList(), listOf(other), { opened = it }) }
            harness.assertTextGone(activity, "Defter")
            harness.click(activity, activity.getString(R.string.access_section_other))
            harness.click(activity, "Defter")
            assertEquals(other, opened)
        } finally {
            harness.dispose()
        }
    }

    @Test fun keysAreCountedByHowTheyStand() {
        fun service(
            present: Boolean,
            status: ApiStatus? = null,
            keyless: Boolean = false,
        ) = ApiServiceUiState("x", "X", "x.example", false, present, null, null, null, status, 0, null, keyless)
        val state =
            ApiKeysListState(
                builtIn = listOf(service(true), service(false)),
                yours = listOf(service(false, keyless = true), service(true, ApiStatus.AUTH_FAILED)),
            )
        assertEquals(KeysStanding(ready = 2, missing = 1, trouble = 1, pending = 0), keysStanding(state))
    }

    @Test fun limitsStayFoldedAndSayHowManyWereMoved() {
        val harness = ComposeRenderHarness()
        try {
            val limits = AgentLimits().let { it.copy(phoneToolTurnLimit = it.phoneToolTurnLimit + 1) }
            val activity = harness.render { ClaventTheme(AppSettings.Theme.DARK) { AgentLimitsContent(limits, {}, {}) } }
            harness.assertTextShown(activity, activity.resources.getQuantityString(R.plurals.rights_limits_moved, 1, 1))
            harness.assertTextGone(activity, activity.getString(R.string.agent_limit_phone_turn))
            harness.click(activity, activity.getString(R.string.agent_limits_phone_section))
            harness.assertTextShown(activity, activity.getString(R.string.agent_limit_phone_turn))
        } finally {
            harness.dispose()
        }
    }
}
