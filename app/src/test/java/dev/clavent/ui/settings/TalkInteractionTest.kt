package dev.clavent.ui.settings

import android.content.Context
import dev.clavent.R
import dev.clavent.notify.NotificationChannels
import dev.clavent.notify.QuietHours
import dev.clavent.signal.Area
import dev.clavent.signal.Share
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import dev.clavent.proactive.R as PR

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h1400dp-xhdpi")
class TalkInteractionTest {
    private fun with(block: (ComposeRenderHarness) -> Unit) {
        val harness = ComposeRenderHarness()
        try {
            block(harness)
        } finally {
            harness.dispose()
        }
    }

    @Test fun sharingChoicesCloseAfterAPick() =
        with { harness ->
            var picked: Share? = null
            val activity = harness.render { AreaRow(Area.CALENDAR, Share.OFF) { picked = it } }
            val model = activity.getString(PR.string.mind_share_model)
            harness.assertTextGone(activity, model)
            harness.click(activity, activity.getString(PR.string.mind_share_off))
            harness.assertTextShown(activity, model)
            harness.click(activity, model)
            assertEquals(Share.entries[2], picked)
            harness.assertTextGone(activity, model)
        }

    @Test fun quietHoursCanBeSwitchedOnWhereTheyAreSaid() =
        with { harness ->
            val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("quiet-test", Context.MODE_PRIVATE)
            prefs.edit().putBoolean(QuietHours.KEY_ENABLED, false).commit()
            val nights = QuietNights(prefs)
            val activity = harness.render { QuietHoursChoice(nights) }
            harness.click(activity, activity.getString(R.string.home_quiet_on, DEFAULT_FROM, DEFAULT_TO))
            assertEquals(QuietNight(true, DEFAULT_FROM, DEFAULT_TO), nights.value)
            assertEquals(nights.value, QuietNights(prefs).value)
            harness.click(activity, activity.getString(R.string.home_quiet_off))
            assertEquals(false, QuietNights(prefs).value.on)
        }

    @Test fun resettingAsksFirst() =
        with { harness ->
            var done = 0
            val activity = harness.render { PlainAsk("Başlık", "Emin misin", "Sıfırla") { done++ } }
            harness.click(activity, "Sıfırla")
            assertEquals(0, done)
        }

    @Test fun theBubbleSaysWhatItNeeds() {
        assertEquals(BubbleStand.HIDDEN, bubbleStand(enabled = false, canShow = true))
        assertEquals(BubbleStand.SHOWN, bubbleStand(enabled = true, canShow = true))
        assertEquals(BubbleStand.NEEDS_LEAVE, bubbleStand(enabled = true, canShow = false))
    }

    @Test fun switchedOffKindsAreNamedWithoutOpeningTheGroup() =
        with { harness ->
            val kinds = NotificationChannels.kinds.filter { it.task }
            val activity = harness.render { KindsFold(R.string.notify_group_task, kinds, kinds.drop(1).associate { it.id to true }) }
            val name = activity.getString(kinds.first().name)
            harness.assertTextShown(activity, activity.getString(R.string.talk_kinds_off, name))
            harness.assertTextGone(activity, activity.getString(R.string.notify_on))
            harness.click(activity, activity.getString(R.string.notify_group_task))
            harness.assertTextShown(activity, activity.getString(R.string.notify_on))
            assertTrue(harness.allTexts(activity).count { it == activity.getString(R.string.notify_off) } == 1)
        }
}
