package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.settings.AppSettings
import dev.clavent.signal.Area
import dev.clavent.signal.Share
import dev.clavent.ui.ScreenshotTestApplication
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The parts of the talk pages whose state the page shots cannot show: open words, a name, a bubble, chosen apps. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = ScreenshotTestApplication::class,
    qualifiers = "tr-w390dp-h2000dp-xhdpi",
)
class TalkScreenshotTest {
    @Test fun conversation() {
        SettingsShots.shots("settings-conversation") {
            TalkView(
                TalkWord(AppSettings.PERSONALITIES.map { stringResource(it.second) }, 0) {},
                TalkWord(listOf(R.string.lang_system, R.string.lang_tr, R.string.lang_en).map { stringResource(it) }, 0) {},
                TalkVoice(aloud = true, name = "Deniz", archive = true, role = stringResource(R.string.assistant_role_none)),
                TalkActs(),
            )
        }
    }

    @Test fun liveUse() = SettingsShots.shots("settings-live-use") { LiveUseView(10, quick = true, behind = true, touch = true) }

    @Test fun tell() =
        SettingsShots.shots("settings-tell") {
            TellView(
                TellUi(
                    allowed = true,
                    watching = true,
                    quiet = QuietNight(true, "23:00", "07:30"),
                    bubble = BubbleStand.SHOWN,
                    areas = listOf("Takvim", "Bütçe", "Sağlık"),
                    off = listOf("Yatırım uyarıları"),
                ),
                TellActs(),
            ) {}
        }

    @Test fun bubble() = SettingsShots.shots("settings-bubble") { AskBody(stringResource(R.string.tell_ask_bubble)) { BubbleWays(BubbleStand.SHOWN) {} } }

    @Test fun proactive() =
        SettingsShots.shots("settings-proactive") {
            Column {
                WatchSaid(true, 3, {}) {}
                PlainSection(stringResource(dev.clavent.proactive.R.string.mind_data)) {
                    AreaRow(Area.CALENDAR, Share.OFF) {}
                    AreaRow(Area.HEALTH, Share.PHONE, last = true) {}
                }
            }
        }
}
