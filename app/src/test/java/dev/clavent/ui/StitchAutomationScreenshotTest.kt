package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.TaskRunRequest
import dev.clavent.automation.TaskRunState
import dev.clavent.automation.Trigger
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Stitch 2.0 visual lock (ADR-0060): the automation editor timeline (23),
 * dark theme, device size. Fixture copy mirrors the mockups; all behaviour comes from the real stores.
 * Re-record with: ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = ScreenshotTestApplication::class,
    qualifiers = "w390dp-h844dp",
)
class StitchAutomationScreenshotTest {
    private val now = System.currentTimeMillis()

    @Test fun taskEditorNotificationTrigger() {
        val task =
            AgentTask(
                id = "demo-acil",
                name = "WhatsApp'tan 'acil' gelirse sesli oku",
                prompt = "Bildirim metnini bana sesli oku",
                trigger = Trigger("notification", packageName = "com.whatsapp", contains = "acil"),
                condition = "yalnız gönderen rehberdeyse",
                lastRunAt = now - 3_600_000L,
                lastOk = true,
            )
        val request = TaskRunRequest(id = task.id, name = task.name, prompt = task.prompt, model = "")
        val runs =
            listOf(
                QueuedTaskRun("r1", task.id, request, TaskRunState.SUCCEEDED, now - 3_600_000L),
                QueuedTaskRun("r2", task.id, request, TaskRunState.SUCCEEDED, now - 86_400_000L),
                QueuedTaskRun("r3", task.id, request, TaskRunState.CANCELLED, now - 172_800_000L),
            )
        captureRoboImage(java.io.File("src/test/screenshots/task-editor-stitch.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(390.dp).height(844.dp).background(Cp.colors.bgBase)) {
                    TaskEditorContent(task, R.string.auto_edit, runs, onDismiss = {}, onSave = {})
                }
            }
        }
    }
}
