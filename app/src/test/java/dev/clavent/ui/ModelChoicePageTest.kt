package dev.clavent.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.engine.Capability
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.ModelProfile
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.page
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w392dp-h1400dp")
class ModelChoicePageTest {
    private val screen = ComposeRenderHarness()

    @After fun dispose() = screen.dispose()

    private val groups =
        listOf(
            ModelPickerGroupUi("go", "OpenCode Go", listOf("muse-ember-1.1-free", "glm-5.3", "grok-4.7") + (1..9).map { "deney-$it" }),
            ModelPickerGroupUi("google", "Gemini", listOf("gemini-3.1-flash", "text-embedding-005")),
        )
    private val main = DshRoute("go", "muse-ember-1.1-free")
    private val glm = DshRoute("go", "glm-5.3")

    private fun profile(route: DshRoute) =
        ProfileModel(
            route,
            "OpenCode Go",
            "https://api.example.org/v1",
            if (route == main) {
                ModelProfile(
                    probes = mapOf(ModelFeature.CHAT to true, ModelFeature.TOOLS to true),
                    advertised = mapOf(ModelFeature.VISION to true, ModelFeature.EMBEDDING to false),
                    contextTokens = 128_000,
                    scannedAt = 1_700_000_000_000L,
                )
            } else {
                ModelProfile()
            },
        )

    private fun ui(
        target: PickerTarget = PickerTarget.Main,
        now: DshRoute? = main,
        open: DshRoute? = null,
    ) = ModelChoiceUi(target, now, choiceSections(groups, target.feature()?.takeIf { it != ModelFeature.CHAT }, listOf(main), ::profile), open)

    private fun shot(
        name: String,
        light: Boolean = false,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(if (light) AppSettings.Theme.LIGHT else AppSettings.Theme.DARK) { Box(Modifier.width(392.dp).height(844.dp).page()) { content() } }
    }

    @Test fun choice() = shot("model-choice-dark") { ModelChoicePage(ui(open = glm).copy(testLine = "✓ 820 ms"), ModelChoiceActs()) }

    @Test fun choiceLight() = shot("model-choice-light", light = true) { ModelChoicePage(ui(PickerTarget.Vision, now = null), ModelChoiceActs()) }

    @Test
    @Config(fontScale = 1.5f)
    fun choiceLarge() = shot("model-choice-large") { ModelChoicePage(ui(open = glm), ModelChoiceActs()) }

    @Test fun about() = shot("model-about") { ModelAbout(profile(main), ModelAboutActs()) }

    @Test fun aModelOpensInPlaceAndIsOnlyTakenWhenAsked() {
        var open by mutableStateOf<DshRoute?>(null)
        var used = false
        var tried = false
        val page = screen.render { ModelChoicePage(ui(open = open), ModelChoiceActs(open = { open = it }, use = { used = true }, test = { tried = true })) }
        screen.assertTextShown(page, "Cevapları kim yazsın?")
        screen.assertTextGone(page, "Bunu kullan")
        screen.click(page, "glm-5.3")
        screen.click(page, "Dene")
        assertTrue(tried && !used)
        screen.click(page, "Bunu kullan")
        assertTrue(used)
    }

    @Test fun theOneAtWorkIsNotOfferedAgain() {
        val page = screen.render { ModelChoicePage(ui(open = main), ModelChoiceActs()) }
        screen.assertTextShown(page, "Şu an bunu muse-ember-1.1-free yapıyor.")
        screen.assertTextShown(page, "Dene")
        screen.assertTextGone(page, "Bunu kullan")
    }

    @Test fun everyKindOfWorkHasItsQuestionAndItsNobody() {
        var target by mutableStateOf<PickerTarget>(PickerTarget.Main)
        var nobody = 0
        val page = screen.render { ModelChoicePage(ui(target, now = null), ModelChoiceActs(nobody = { nobody++ })) }
        screen.assertTextGone(page, "Ana model yapsın")
        target = PickerTarget.Light
        screen.click(page, "Ana model yapsın")
        target = PickerTarget.CapabilityKind(Capability.IMAGE)
        screen.click(page, "Kimse yapmasın")
        target = PickerTarget.CapabilityKind(Capability.SPEECH_TO_TEXT)
        screen.click(page, "Telefonun kendisi yapsın")
        target = PickerTarget.Backup(1)
        screen.assertTextShown(page, "2. yedek kim olsun?")
        assertEquals(3, nobody)
    }

    @Test fun theUsersWordAndATryAreSentAsTheyAre() {
        var told: Pair<ModelFeature, Boolean?>? = null
        var tried: ModelFeature? = null
        val page = screen.render { ModelAbout(profile(glm), ModelAboutActs(told = { f, w -> told = f to w }, probe = { tried = it })) }
        screen.click(page, "Dene")
        assertTrue(tried != null)
        screen.click(page, "Resim görür")
        screen.click(page, "Hayır, yapamaz")
        assertEquals(ModelFeature.VISION to false, told)
    }
}
