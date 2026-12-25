package dev.clavent.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.automation.*
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.page
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.*

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w392dp-h1400dp")
class JobTableTest {
    private val screen = ComposeRenderHarness()

    @After fun dispose() = screen.dispose()

    private fun shot(
        name: String,
        light: Boolean = false,
        tall: Int = 844,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(if (light) AppSettings.Theme.LIGHT else AppSettings.Theme.DARK) {
            Box(Modifier.width(392.dp).height(tall.dp).page()) { content() }
        }
    }

    private val now = LocalDateTime.parse("2026-12-23T09:14")
    private val nine = now.minusMinutes(14).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val task =
        AgentTask(
            "a",
            "Sabah özeti",
            "takvimime ve havaya bak",
            Trigger("daily", "07:30"),
            lastRunAt = nine - 5400000,
            lastOk = true,
            lastResult = "İki randevun var, ilki 10:00’da. Hava 11 derece.",
        )
    private val parcel =
        task.copy(
            id = "b",
            name = "Kargo nerede?",
            trigger = Trigger("interval", minutes = 60),
            lastRunAt = nine,
            lastResult = "Kargo yolda, yarın gelecek.",
        )
    private val jobs =
        listOf(
            task,
            parcel,
            AgentTask("c", "Fatura gelince", "Bak", Trigger("notification")),
            AgentTask("d", "Akşam özeti", "Bak", Trigger("daily", "21:15")),
            AgentTask("e", "Haftalık rapor", "Bak", Trigger("weekly", "20:00", days = listOf(7))),
            task.copy(id = "p", enabled = false),
            task.copy(id = "z", origin = TaskOrigin.AGENT, enabled = false, lastRunAt = 0, lastResult = null),
        )

    private fun run(
        t: AgentTask,
        time: Long,
        failed: Boolean = false,
    ) = QueuedTaskRun(
        time.toString(),
        t.id,
        TaskRunRequest(t.id, t.name, t.prompt, ""),
        if (failed) TaskRunState.FAILED else TaskRunState.SUCCEEDED,
        time,
        result = if (failed) "Kargo sitesi açılmadı." else null,
    )

    private val history = listOf(run(task, task.lastRunAt), run(parcel, nine - 3600000, true), run(parcel, nine))
    private var opened = ""

    @Composable private fun table(empty: Boolean = false) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            JobTable(if (empty) jobDay(emptyList(), emptyList(), now) else jobDay(jobs, history, now), null) {
                JobActions({ opened = it.id }, {}, {}, {})
            }
        }
    }

    @Composable private fun detail(empty: Boolean = false) {
        TaskEditorContent(
            if (empty) task.copy(lastRunAt = 0, lastResult = null) else task,
            R.string.auto_edit,
            {},
            {},
            if (empty) emptyList() else (0..13).map { run(task, task.lastRunAt - it * 86400000L, it == 9).let { if (it.result == null) it else it.copy(result = "İnternet yoktu.") } },
            {},
            {},
        )
    }

    @Test fun dark() = shot("jobs-dark") { table() }

    @Test fun light() = shot("jobs-light", true) { table() }

    @Test
    @Config(fontScale = 1.5f)
    fun large() = shot("jobs-large", tall = 1300) { table() }

    @Test fun empty() = shot("jobs-empty", tall = 360) { table(true) }

    @Test fun sentence() = shot("job-dark") { detail() }

    @Test fun sentenceLight() = shot("job-light", true) { detail() }

    @Test
    @Config(fontScale = 1.5f)
    fun sentenceLarge() = shot("job-large", tall = 1200) { detail() }

    @Test fun sentenceEmpty() = shot("job-empty") { detail(true) }

    @Test fun notice() =
        shot("job-notice") {
            val job =
                AgentTask(
                    "n",
                    "Acil mesaj",
                    "bildirim metnini bana sesli oku.",
                    Trigger("notification", packageName = "WhatsApp", contains = "acil"),
                    condition = "gönderen rehberdeyse",
                    allowedTools = listOf("screen_read"),
                )
            TaskEditorContent(job, R.string.auto_edit, {}, {})
        }

    @Test fun mine() =
        shot("job-agent", tall = 1100) {
            val job =
                task.copy(
                    origin = TaskOrigin.AGENT,
                    lastResult = null,
                    trigger = Trigger("interval", minutes = 120),
                    budget = WakeBudget(maxRunsPerDay = 6, maxAlarmsPerDay = 3, minGapMinutes = 30, batteryFloor = 25, quietFrom = "22:00", quietTo = "08:00"),
                )
            TaskEditorContent(job, R.string.auto_edit, {}, {})
        }

    @Test fun batch() = shot("job-batch") { BatchForm({}, {}) }

    @Test fun steps() =
        shot("job-steps") {
            StepsForm(TaskTemplate("s", "", listOf(TaskStep("", "Yarınki toplantılarımı bul"), TaskStep("", ""))), {}, {})
        }

    /** The clocks of the limits were set on a holder nobody looked at, so tapping them did nothing. */
    @Test fun everyClockOpens() {
        val job = task.copy(origin = TaskOrigin.AGENT, budget = WakeBudget(quietFrom = "22:00", quietTo = "08:00"))
        val page = screen.render { TaskEditorContent(job, R.string.auto_edit, {}, {}) }
        for (word in listOf("07:30", "22:00", "08:00")) {
            screen.clickWord(page, word)
            screen.assertTextShown(page, "Vazgeç")
            screen.click(page, "Vazgeç", onTop = true)
            screen.assertTextGone(page, "Vazgeç")
        }
    }

    @Test fun limitsAreOnlySaidOfTheAgentsOwnJobs() {
        val page = screen.render { detail() }
        screen.assertTextGone(page, "Kendime koyduğum sınırlar")
    }

    @Test fun aBatchIsNamedByItsRequestAndShowsTheFirstLine() {
        var made: BatchDraft? = null
        val page = screen.render { BatchForm({}, { made = it }) }
        screen.type(page, "Her satır için ne yapayım?", "{item} fiyatını bul")
        screen.type(page, "Listen, her satıra bir tane", "süt\n\nekmek")
        screen.assertTextShown(page, "süt fiyatını bul")
        screen.click(page, "2 işi sıraya al")
        assertEquals("Fiyatını bul", made?.name)
        assertEquals(listOf("süt", "ekmek"), made?.items())
    }

    @Test fun blanksAreFilledInTheRequestItself() {
        var ran: AgentTask? = null
        val page = screen.render { FillForm(task.copy(prompt = "{şehir} havasını söyle"), {}, { ran = it }) }
        screen.type(page, "şehir", "İzmir")
        screen.assertTextShown(page, "İzmir havasını söyle")
        screen.click(page, "Çalıştır")
        assertEquals("İzmir havasını söyle", ran?.prompt)
    }

    @Test fun rowOpensJob() {
        val page = screen.render { table() }
        screen.click(page, task.name)
        assertEquals(task.id, opened)
    }

    @Test fun onlyOnePickerOpens() {
        val page = screen.render { detail() }
        screen.clickWord(page, "bildirimle")
        screen.assertTextShown(page, "Akışta")
        screen.clickWord(page, "Her gün")
        screen.assertTextGone(page, "Akışta")
        screen.click(page, "Hafta içi")
        screen.assertTextShown(page, "Hafta içi saat 07:30 olunca takvimime ve havaya bak, sonucu bildirimle göster.")
    }

    @Test fun deliveryChangesOnlyOnSave() {
        var saved: AgentTask? = null
        val page =
            screen.render {
                TaskEditorContent(task, R.string.auto_edit, {}, { saved = it })
            }
        screen.clickWord(page, "bildirimle")
        screen.click(page, "Akışta")
        assertNull(saved)
        screen.click(page, "Kaydet")
        assertEquals(task.copy(deliver = AgentTask.DELIVER_FEED), saved)
    }
}
