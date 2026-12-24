package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import org.junit.After
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import dev.clavent.automation.*
import dev.clavent.R
import java.time.*

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w392dp-h1400dp")
class JobTableTest {
    private val screen = ComposeRenderHarness()

    @After fun dispose() = screen.dispose()

    private fun shot(name: String, light: Boolean = false, tall: Int = 844, content: @Composable () -> Unit) =
        captureRoboImage(File("src/test/screenshots/$name.png")) {
            ClaventTheme(if (light) AppSettings.Theme.LIGHT else AppSettings.Theme.DARK) {
                Box(Modifier.width(392.dp).height(tall.dp).background(Cp.colors.bgBase)) { content() }
            }
        }

    private val now = LocalDateTime.parse("2026-12-23T09:14")
    private val nine = now.minusMinutes(14).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val task = AgentTask("a", "Sabah özeti", "takvimime ve havaya bak", Trigger("daily", "07:30"),
        lastRunAt = nine - 5400000, lastOk = true, lastResult = "İki randevun var, ilki 10:00’da. Hava 11 derece.")
    private val parcel = task.copy(id = "b", name = "Kargo nerede?", trigger = Trigger("interval", minutes = 60),
        lastRunAt = nine, lastResult = "Kargo yolda, yarın gelecek.")
    private val jobs = listOf(task, parcel,
        AgentTask("c", "Fatura gelince", "Bak", Trigger("notification")),
        AgentTask("d", "Akşam özeti", "Bak", Trigger("daily", "21:15")),
        AgentTask("e", "Haftalık rapor", "Bak", Trigger("weekly", "20:00", days = listOf(7))),
        task.copy(id = "p", enabled = false), task.copy(id = "z", origin = TaskOrigin.AGENT, enabled = false, lastRunAt = 0, lastResult = null))
    private fun run(t: AgentTask, time: Long, failed: Boolean = false) =
        QueuedTaskRun(time.toString(), t.id, TaskRunRequest(t.id, t.name, t.prompt, ""),
            if (failed) TaskRunState.FAILED else TaskRunState.SUCCEEDED, time, result = if (failed) "Kargo sitesi açılmadı." else null)
    private val history = listOf(run(task, task.lastRunAt), run(parcel, nine - 3600000, true), run(parcel, nine))
    private var opened = ""

    @Composable private fun table(empty: Boolean = false) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            JobTable(if (empty) jobDay(emptyList(), emptyList(), now) else jobDay(jobs, history, now), null) {
                ReminderCardActions({ opened = it.id }, {}, {}, {})
            }
        }
    }

    @Composable private fun detail(empty: Boolean = false) {
        TaskEditorContent(if (empty) task.copy(lastRunAt = 0, lastResult = null) else task, R.string.auto_edit,
            if (empty) emptyList() else (0..13).map { run(task, task.lastRunAt - it * 86400000L, it == 9).let { if (it.result == null) it else it.copy(result = "İnternet yoktu.") } },
            {}, {}, {}, {})
    }

    @Test fun dark() = shot("jobs-dark") { table() }
    @Test fun light() = shot("jobs-light", true) { table() }
    @Test @Config(fontScale = 1.5f) fun large() = shot("jobs-large", tall = 1300) { table() }
    @Test fun empty() = shot("jobs-empty", tall = 360) { table(true) }
    @Test fun sentence() = shot("job-dark") { detail() }
    @Test fun sentenceLight() = shot("job-light", true) { detail() }
    @Test @Config(fontScale = 1.5f) fun sentenceLarge() = shot("job-large", tall = 1200) { detail() }
    @Test fun sentenceEmpty() = shot("job-empty") { detail(true) }

    @Test fun rowOpensJob() {
        val page = screen.render { table() }
        screen.click(page, task.name)
        assertEquals(task.id, opened)
    }

    @Test fun onlyOnePickerOpens() {
        val page = screen.render { detail() }
        screen.click(page, "07:30")
        screen.assertTextShown(page, "Saat kaçta?")
        screen.click(page, "Her gün")
        screen.assertTextGone(page, "Saat kaçta?")
        screen.click(page, "Hafta içi")
        screen.assertTextShown(page, "Hafta içi")
    }

    @Test fun deliveryChangesOnlyOnSave() {
        var saved: AgentTask? = null
        val page = screen.render {
            TaskEditorContent(task, R.string.auto_edit, emptyList(), {}, { saved = it })
        }
        screen.click(page, "bildirimle")
        screen.click(page, "akışta")
        assertNull(saved)
        screen.click(page, "Kaydet")
        assertEquals(task.copy(deliver = AgentTask.DELIVER_FEED), saved)
    }
}
