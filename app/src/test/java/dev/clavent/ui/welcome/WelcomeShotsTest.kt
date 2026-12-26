package dev.clavent.ui.welcome

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.geometry.Rect
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.chat.AppTour
import dev.clavent.ui.chat.TourActs
import dev.clavent.ui.chat.TourLight
import dev.clavent.ui.settings.SettingsShots
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The pages of the first start and the tour's light (ADR-0124). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h800dp-xhdpi")
class WelcomeShotsTest {
    private val nothing = TourActs({}, {})

    @Test fun asleep() = SettingsShots.shots("welcome-asleep") { HelloView(800, { 0.1f }, {}, {}, {}) }

    @Test fun hello() = SettingsShots.shots("welcome-hello") { HelloView(Waking.TOTAL_MS, { 0.1f }, {}, {}, {}) }

    @Test fun way() = SettingsShots.shots("welcome-way") { WayPage(false, {}) {} }

    @Test fun service() = SettingsShots.shots("welcome-service") { ServicePage({}, {}, {}) }

    @Test fun key() =
        SettingsShots.shots("welcome-key") {
            KeyPage(KeyUi(key = "x".repeat(39), note = "Google bu anahtarı tanımadı. Eksik kopyalanmış olabilir; sayfadan yeniden kopyalayıp dene."), KeyActs())
        }

    @Test fun connected() = SettingsShots.shots("welcome-connected") { KeyPage(KeyUi(connected = true, words = "Merhaba, tanıştığımıza çok sevindim!"), KeyActs()) }

    @Test fun firstJob() =
        SettingsShots.shots("welcome-first") {
            FirstJobPage(listOf("Yarın 9'da su içmemi hatırlat", "Bu hafta için bana küçük bir hedef öner", "Bana neler yapabildiğini anlat"), {}, {})
        }

    @Test fun tourMenu() = SettingsShots.shots("tour-menu") { Box { TourLight(AppTour.Stop.MENU.ordinal, Rect(40f, 60f, 136f, 156f), nothing) } }

    @Test fun tourApproval() = SettingsShots.shots("tour-approval") { Box { TourLight(AppTour.Stop.APPROVAL.ordinal, null, nothing) } }

    @Test fun tourStop() = SettingsShots.shots("tour-stop") { Box { TourLight(AppTour.Stop.STOP.ordinal, null, nothing) } }
}
