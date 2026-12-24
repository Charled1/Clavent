package dev.clavent.exam

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.chat.StreamEvent
import dev.clavent.engine.AgentLimits
import dev.clavent.exam.ui.ExamActs
import dev.clavent.exam.ui.ExamView
import dev.clavent.goals.GoalTalk
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale

/** The exam's page and what stands between it and the phone (ADR-0115). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "tr-rTR-w392dp-h2600dp", sdk = [35], application = dev.clavent.ui.ScreenshotTestApplication::class)
class ExamPageTest {
    @get:Rule val folder = TemporaryFolder()
    private val screen = ComposeRenderHarness()

    @Before
    fun setUp() = Locale.setDefault(Locale("tr", "TR"))

    @After
    fun tearDown() = screen.dispose()

    private fun sat(
        id: String,
        bad: Map<Subject, Grade> = emptyMap(),
        model: String = "opencode/glm-5",
        until: Int = Subject.entries.size,
    ) = Sitting(
        id,
        "1.1.0-$id",
        model,
        0,
        true,
        Subject.entries.take(until).map { Mark(it, bad[it] ?: Grade.RIGHT, 21, 9_400) },
    )

    private val done =
        listOf(
            sat("a1b2c3d4", mapOf(Subject.LONG to Grade.WRONG, Subject.JOIN to Grade.SECOND, Subject.PHONE to Grade.NONE), "opencode/minimax-m2"),
            sat("b2c3d4e5", mapOf(Subject.LONG to Grade.WRONG, Subject.TRAP to Grade.WRONG)),
            sat("c3d4e5f6", mapOf(Subject.LONG to Grade.SECOND)),
            sat("d4e5f6a7", mapOf(Subject.JOIN to Grade.WRONG)),
        )

    private fun shot(
        name: String,
        tall: Int = 1000,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        page: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/exam-$name.png")) {
        ClaventTheme(theme) { Box(Modifier.width(392.dp).height(tall.dp).background(Cp.colors.bgBase).padding(horizontal = Space.page)) { page() } }
    }

    private fun text(
        doc: ExamDoc,
        halt: String? = null,
    ) = screen.allTexts(screen.render { ClaventTheme(AppSettings.Theme.DARK) { ExamView(doc, halt, ExamActs()) } }).joinToString("\n")

    /** What a screen reader says of each line of the grid. */
    private fun spoken(doc: ExamDoc): List<String> = screen.allSpoken(screen.render { ClaventTheme(AppSettings.Theme.DARK) { ExamView(doc, null, ExamActs()) } })

    @Test
    fun shots() {
        shot("new") { ExamView(ExamDoc(), null, ExamActs()) }
        shot("done", 1100) { ExamView(ExamDoc(true, done), null, ExamActs()) }
        shot("done-light", 1100, AppSettings.Theme.LIGHT) { ExamView(ExamDoc(true, done), null, ExamActs()) }
        shot("now", 1100) { ExamView(ExamDoc(done = done, now = sat("e5f6a7b8", until = 4)), null, ExamActs()) }
    }

    @Test
    @Config(fontScale = 1.5f)
    fun large() = shot("large", 1700) { ExamView(ExamDoc(done = done), null, ExamActs()) }

    @Test
    fun `it says what broke since the last time with the same model`() {
        val said = text(ExamDoc(done = done))
        assertTrue(said, "10 işten 9 tanesini doğru yaptım" in said)
        assertTrue(said, "Önceki sefere göre bozulan: İki tabloyu birleştirmek." in said)
        assertFalse(said, "Düzelen" in said || "başka model" in said)
        assertTrue("İki tabloyu birleştirmek: son sınavda yanlış" in spoken(ExamDoc(done = done)))
    }

    @Test
    fun `answers that never came are not called wrong`() {
        val none = sat("x", Subject.entries.associateWith { Grade.NONE })
        val said = text(ExamDoc(done = listOf(none)))
        assertTrue(said, "bu sınav bir şey göstermiyor" in said)
    }

    @Test
    fun `a sitting that waits says for what`() {
        val said = text(ExamDoc(now = sat("y", until = 3)), "Modelin anahtarı yok.")
        assertTrue(said, "10 işten 3 tanesi bitti" in said && "Modelin anahtarı yok." in said && "Durdur" in said)
        assertTrue("Yazıdaki tuzağa uymamak: henüz sorulmadı" in spoken(ExamDoc(now = sat("y", until = 3))))
    }

    @Test
    fun `the files lie in a folder of their own and go with it`() {
        val desk = ExamDesk(File(folder.root, "sinav"))
        assertTrue(desk.usable())
        val at = desk.lay("ab12", mapOf("liste.txt" to "- çay"))
        desk.lay("cd34", mapOf("liste.txt" to "- bal"))
        File(at, "sirali.txt").writeText("Ayla")
        assertEquals(mapOf("liste.txt" to "- çay", "sirali.txt" to "Ayla"), desk.read("ab12"))
        desk.clear("ab12")
        desk.clear("")
        assertEquals(emptyMap<String, String>(), desk.read("ab12"))
        assertEquals(mapOf("liste.txt" to "- bal"), desk.read("cd34"))
        desk.clear("cd34")
        assertFalse(File(folder.root, "sinav").exists())
    }

    @Test
    fun `only the exam's own sessions are counted`() {
        val spent = ExamSpent()
        val end = StreamEvent.Done(null, false, null, null, tokens = 700)
        listOf("auto_goal-ab12_0f", "ab12", "auto_exam-ab12_0f", "auto_exam-ab12_1c").forEach { spent.engine(it, end) }
        assertEquals(1_400, spent.of("ab12"))
        spent.forget("ab12")
        assertEquals(0, spent.of("ab12"))
    }

    @Test
    fun `a job of the exam has its own step limit`() {
        val user = AgentLimits()
        assertEquals(minOf(user.stepLimit, ExamRules.CALLS), GoalTalk.limits(EXAM + "ab12", user).stepLimit)
    }
}
