package dev.clavent.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.chat.ChatItem
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** How a finished task reads once the agent checked its own result (ADR-0060 golden, ADR-0082). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = ScreenshotTestApplication::class,
    qualifiers = "tr-w360dp-h800dp",
    fontScale = 1.3f,
)
class TaskSummaryRowTest {
    @Test fun saysWhatWasCheckedAndWhatCouldNotBeConfirmed() {
        val done = ChatItem.TaskSummary("1", emptyList(), 4, 4, stopped = false, elapsedMs = 95_000)
        captureRoboImage(File("src/test/screenshots/task-summary-self-check.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Column(Modifier.width(360.dp).page().padding(Space.page)) {
                    TaskSummaryRow(done)
                    TaskSummaryRow(done.copy(key = "2", checked = true))
                    TaskSummaryRow(
                        done.copy(
                            key = "3",
                            needsCheck = true,
                            unconfirmed = "Takvim kaydı eklendi ama hatırlatıcının kurulduğunu göremedim",
                        ),
                    )
                }
            }
        }
    }
}
