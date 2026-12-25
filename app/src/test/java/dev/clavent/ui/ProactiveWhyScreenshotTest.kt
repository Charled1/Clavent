package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.proactive.CardSource
import dev.clavent.proactive.Kinds
import dev.clavent.proactive.ProactiveCard
import dev.clavent.proactive.Route
import dev.clavent.settings.AppSettings
import dev.clavent.ui.settings.AskBody
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The why sheet over a rule card that was also
 * notified, dark theme, device width. Creation time is a fixed instant so the recorded date is stable.
 * Re-record with: ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = ScreenshotTestApplication::class,
    qualifiers = "tr-w390dp-h844dp",
)
class ProactiveWhyScreenshotTest {
    @Test fun whySheet() {
        val createdAt =
            LocalDateTime.of(2026, 11, 28, 9, 41).atZone(ZoneId.of("Europe/Istanbul")).toInstant().toEpochMilli()
        val card =
            ProactiveCard(
                id = "c1",
                source = CardSource.RULE,
                kind = Kinds.UNREAD,
                title = "Ayşe yarınki toplantıyı sordu",
                body = "Yanıt taslağı hazır.",
                prompt = "Ayşe'ye yanıt taslağı hazırla",
                createdAt = createdAt,
                route = Route.NOTIFY,
            )
        captureRoboImage(File("src/test/screenshots/proactive-why-stitch.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Column(Modifier.width(390.dp).background(Cp.colors.bgLayer1)) {
                    AskBody("Bu kart neden çıktı?") { ProactiveWhyContent(card, onMute = {}) }
                }
            }
        }
    }

    @Test fun aCardThatStayedQuietSaysWhy() {
        val card = ProactiveCard("c2", CardSource.TASK, Kinds.UNREAD, "Rapor", "", "", createdAt = 0L, route = Route.FEED, deliveryReason = "quiet")
        val screen = ComposeRenderHarness()
        try {
            var muted = 0
            val page = screen.render { Column { ProactiveWhyContent(card) { muted++ } } }
            screen.assertTextShown(page, "Bunu zamanı gelen bir görev getirdi. Bildirim göndermedim, yalnız burada durdu. Sessiz saatler açıktı.")
            screen.click(page, "Bu türü bir daha gösterme")
            org.junit.Assert.assertEquals(1, muted)
        } finally {
            screen.dispose()
        }
    }
}
