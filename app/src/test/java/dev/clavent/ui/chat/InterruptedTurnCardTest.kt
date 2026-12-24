package dev.clavent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.chat.Step
import dev.clavent.chat.StepState
import dev.clavent.chat.StreamEvent
import dev.clavent.chat.TurnCheckpoint
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The card of a chat whose task was cut off (ADR-0060 golden). Record: -Proborazzi.test.record=true */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = dev.clavent.ui.ScreenshotTestApplication::class,
    qualifiers = "tr-w360dp-h800dp",
    fontScale = 1.3f,
)
class InterruptedTurnCardTest {
    @Test fun showsWhereTheTaskStopped() {
        val items =
            listOf(
                Step("Faturayı e-postada bul", StepState.DONE),
                Step("PDF olarak indir", StepState.DONE),
                Step("Tutarı geçen ayın faturasıyla karşılaştır ve farkı not et", StepState.ACTIVE),
                Step("Takvime son ödeme gününü ekle", StepState.PENDING),
            )
        captureRoboImage(java.io.File("src/test/screenshots/interrupted-turn.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(360.dp).background(Cp.colors.bgBase).padding(Space.page)) {
                    InterruptedTurnCard(
                        steps = StreamEvent.Steps(2, items.size, items),
                        point = TurnCheckpoint(6, 0, 1),
                        onContinue = {},
                    )
                }
            }
        }
    }
}
