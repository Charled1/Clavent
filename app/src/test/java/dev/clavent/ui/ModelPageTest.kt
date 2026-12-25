package dev.clavent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.engine.Capability
import dev.clavent.engine.FailoverReason
import dev.clavent.engine.ThinkLevels
import dev.clavent.mcp.ModelRow
import dev.clavent.settings.AppSettings
import dev.clavent.tools.media.MediaEnd
import dev.clavent.ui.settings.AskBody
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import dev.clavent.ui.theme.pageGround
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Model (maketler-8) and the page of one service behind it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h2500dp-xhdpi")
class ModelPageTest {
    private val screen = ComposeRenderHarness()

    @After fun tearDown() = screen.dispose()

    private val used =
        ModelPageUi(
            main = "deepseek-v4.1-flash",
            writers =
                listOf(
                    WriterUi("opencode-go", "deepseek-v4.1-flash", ModelRow("opencode-go", "deepseek-v4.1-flash", 41, 83, 72_000, ok = 34, doubt = 3, failed = 4), true),
                    WriterUi("opencode-go", "glm-5.3", ModelRow("opencode-go", "glm-5.3", 12, 75, 118_000, ok = 9, doubt = 0, failed = 3), false),
                    WriterUi("gemini", "gemini-2.5-flash", null, false),
                ),
            vision = "grok-4.7",
            light = null,
            tests = emptyList(),
            effort = "",
            backups = listOf(BackupSlotUi(1, "glm-5.3", "OpenCode Go", true), BackupSlotUi(2, "gemini-2.5-flash", "Gemini", false)),
            canAddBackup = false,
            switches = listOf(FailoverEventUi("14:02", "Bugün", "Ana", "Yedek 1", FailoverReason.RATE_LIMIT)),
            capabilities =
                listOf(
                    CapabilityRowUi(Capability.IMAGE, "gpt-image-1 · OpenAI", false, null, false),
                    CapabilityRowUi(Capability.SPEECH_TO_TEXT, "Bu telefonda", false, null, false),
                    CapabilityRowUi(Capability.TEXT_TO_SPEECH, "atanmadı", true, null, false),
                    CapabilityRowUi(Capability.EMBEDDING, "atanmadı", true, null, true),
                ),
            providers =
                listOf(
                    ProviderRowUi("opencode-go", "OpenCode Go", "12 model", false, "bugün 170 / 200 istek, sınıra yakın", near = true),
                    ProviderRowUi("gemini", "Gemini", "Kayıtlı anahtar yok", true, null),
                ),
        )

    private val fresh =
        used.copy(
            vision = null,
            effort = "high",
            backups = emptyList(),
            canAddBackup = true,
            switches = emptyList(),
            writers = listOf(WriterUi("gemini", "deepseek-v4.1-flash", null, true)),
            providers = used.providers.drop(1),
        )

    private val service =
        ProviderPageUi(
            name = "OpenCode Go",
            stand = ProviderStand.CONNECTED,
            isAccount = false,
            maskedKey = "••••••••7f2c",
            canTest = true,
            lastLine = "Bağlantı tamam · 320 ms",
            models = listOf("deepseek-v4.1-flash", "glm-5.3", "grok-4.7", "kimi-k2", "qwen-3.5", "minimax-m3", "mimo-2"),
            canFetch = true,
            requestsUsed = 170,
            requestsLimit = 200,
            tokensUsed = 180_000,
            tokensLimit = 1_000_000,
            limitOpen = false,
            usages = listOf(ProviderUsageUi("Ana", PickerTarget.Main), ProviderUsageUi("Yedek 1", PickerTarget.Backup(0))),
            canDelete = true,
        )

    @Composable
    private fun Page(ui: ModelPageUi) {
        val acts = ModelPageActs(siteKeys = {}, decisions = {})
        Column(verticalArrangement = Arrangement.spacedBy(Space.xxl)) {
            CpTopBar(stringResource(R.string.settings_model_services))
            Column(Modifier.padding(horizontal = Space.page)) { ModelPage(ui, acts) }
            AskBody(stringResource(R.string.model_ask_main)) { WriterWays(ui.writers, {}) {} }
            AskBody(stringResource(R.string.model_backups)) { BackupWays(ui, acts) }
            AskBody(stringResource(R.string.model_effort)) { EffortWays(ThinkLevels(listOf("disabled", "low", "high", "max"), "max"), "high") {} }
            Column(Modifier.padding(horizontal = Space.page)) { ModelServicesPart(ui.providers, acts) }
            Column(Modifier.padding(horizontal = Space.page)) { ModelOtherPart(ui, acts) }
        }
    }

    private fun shoot(
        name: String,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) { Surface(Modifier.page(), color = pageGround, contentColor = Cp.colors.labelPrimary) { content() } }
    }

    @Test fun dark() = shoot("model-dark") { Page(used) }

    @Test fun light() = shoot("model-light", AppSettings.Theme.LIGHT) { Page(used) }

    @Test
    @Config(fontScale = 1.5f, qualifiers = "tr-w390dp-h3600dp-xhdpi")
    fun large() = shoot("model-large") { Page(used) }

    @Test fun fresh() = shoot("model-fresh") { Page(fresh) }

    @Test fun serviceDark() = shoot("service-dark") { Column(Modifier.padding(horizontal = Space.page)) { ProviderPage(service, ProviderPageActs()) } }

    /** ADR-0114: what the agent learned is there to see and to take away. */
    @Test fun serviceLearned() {
        val body = JsonObject(emptyMap())
        val image = MediaEnd("nvidia", "image", listOf("black-forest-labs/flux.2-pro"), "https://ai.api.nvidia.com/v1/genai/{model}", body, "x", provenAt = 1)
        val video = MediaEnd("nvidia", "video", listOf("nvidia/cosmos-3"), "https://ai.api.nvidia.com/v1/genai/{model}", body, "x")
        val forgotten = mutableListOf<MediaEnd>()
        val ui = service.copy(name = "NVIDIA", usages = emptyList(), models = service.models.take(2), learned = listOf(image, video))
        shoot("service-learned") { Column(Modifier.padding(horizontal = Space.page)) { ProviderPage(ui, ProviderPageActs()) } }
        val page = screen.render { ProviderPage(ui.copy(learned = listOf(image)), ProviderPageActs(onForget = { forgotten += it })) }
        screen.assertTextShown(page, "Resim ve video için öğrendikleri")
        screen.click(page, "Kaldır")
        assertEquals(listOf(image), forgotten)
    }

    @Test
    @Config(fontScale = 1.5f, qualifiers = "en-w390dp-h2400dp-xhdpi")
    fun serviceLarge() =
        shoot("service-large", AppSettings.Theme.LIGHT) {
            Column(Modifier.padding(horizontal = Space.page)) {
                ProviderPage(service.copy(stand = ProviderStand.NO_KEY, maskedKey = null, canTest = false, canFetch = false, lastLine = null, requestsLimit = 0, tokensLimit = 0), ProviderPageActs())
            }
        }

    @Test fun `only the levels the model has are offered, and the one it lacks counts as its own way`() {
        val picked = mutableListOf<String>()
        val levels = ThinkLevels(listOf("low", "high", "max"), "high")
        val page = screen.render { EffortWays(levels, levels.fitting("medium")) { picked += it } }
        screen.assertTextShown(page, "Kendi hali: Uzun")
        screen.click(page, "Elinden geldiğince uzun")
        assertEquals(listOf("max"), picked)
    }

    @Test fun `a model without a thinking setting says so`() {
        val page = screen.render { ModelPage(used.copy(effort = "high", thinking = ThinkLevels(emptyList())), ModelPageActs()) }
        screen.assertTextShown(
            page,
            "Cevapları deepseek-v4.1-flash yazıyor. O durursa glm-5.3 devralıyor. Bu modelde düşünme ayarı yok.",
        )
    }

    @Test fun `a backup is taken out by its own place and the two can change places`() {
        val removed = mutableListOf<Int>()
        var swapped = 0
        val page = screen.render { BackupWays(used, ModelPageActs(removeBackup = { removed += it }, swapBackups = { swapped++ })) }
        screen.click(page, "Kaldır")
        screen.click(page, "Sıralarını değiştir")
        assertEquals(listOf(0), removed)
        assertEquals(1, swapped)
    }

    @Test fun `each model that may write says how its work went, and picking one names it`() {
        val picked = mutableListOf<WriterUi>()
        var all = 0
        val page = screen.render { WriterWays(used.writers, { picked += it }) { all++ } }
        screen.assertTextShown(page, "41 işten 34 tanesi bitti, genelde 1 dk 12 sn")
        screen.assertTextShown(page, "Henüz ölçülmüş işi yok")
        screen.click(page, "glm-5.3")
        screen.click(page, "Bütün modeller")
        assertEquals(listOf("glm-5.3"), picked.map { it.model })
        assertEquals(1, all)
    }

    @Test fun `the services row speaks up only for a missing key or a limit that is nearly gone`() {
        screen.assertTextShown(screen.render { ModelPage(used, ModelPageActs()) }, "1 servis sınıra yakın")
        screen.dispose()
        screen.assertTextShown(screen.render { ModelPage(fresh, ModelPageActs()) }, "Cevap yazan servisin anahtarı yok")
        screen.dispose()
        screen.assertTextShown(screen.render { ModelPage(used.copy(providers = used.providers.map { it.copy(near = false) }), ModelPageActs()) }, "1 servis hazır")
    }

    @Test fun `the first setup shows no way to pages it does not have`() {
        val page = screen.render { ModelServicesPart(used.providers, ModelPageActs()) }
        screen.assertTextGone(page, "API anahtarları")
    }

    @Test fun `a service is deleted only after the question`() {
        var deleted = 0
        val page = screen.render { ProviderPage(service, ProviderPageActs(onDelete = { deleted++ })) }
        screen.click(page, "Sağlayıcıyı sil")
        assertEquals(0, deleted)
        screen.assertTextShown(page, "OpenCode Go silinsin mi?")
    }
}
