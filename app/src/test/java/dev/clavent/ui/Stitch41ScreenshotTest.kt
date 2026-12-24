package dev.clavent.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.ModelProfile
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

internal object Sample41 {
    val actions = ProfileActions({}, {}, { _, _ -> }, {}, {}, {}, { _, _ -> })
    private val vision = ModelFeature.VISION
    private val chat = mapOf(ModelFeature.CHAT to true, ModelFeature.TOOLS to true)
    private val scan = ModelProfile(scannedAt = 1_700_000_000_000L)
    val custom =
        ProfileModel(
            DshRoute("hydrojen", "hydrojen"),
            "Hydrojen",
            "https://api.hydrojen.ai/api/v1",
            scan.copy(probes = chat, advertised = mapOf(ModelFeature.EMBEDDING to false), contextTokens = 128000),
        )
    private val gemini =
        ProfileModel(
            DshRoute("google", "gemini-3.1-flash"),
            "Gemini",
            "https://example.org/v1",
            scan.copy(advertised = mapOf(vision to true)),
        )
    private val main =
        ProfileModel(
            DshRoute("go", "muse-ember-1.1-free"),
            "OpenCode Go",
            "https://example.org/v1",
            scan.copy(probes = chat + (vision to true)),
        )
    private val embedding = gemini.copy(route = DshRoute("google", "text-embedding-005"), profile = scan)
    private val qwen = main.copy(route = DshRoute("go", "qwen3-vl-plus"), profile = scan)
    private val rows = listOf(gemini, main, qwen, custom, embedding)
    val page =
        CapabilityPage41(
            rows,
            mapOf(ModelFeature.CHAT to main.route, vision to gemini.route, ModelFeature.EMBEDDING to embedding.route),
            rows.associate { it.route.provider to it.provider },
        )

    @Composable
    fun Picker(probe: (ProfileModel) -> Unit = {}) {
        val groups =
            rows.groupBy { it.route.provider }.map { (id, models) ->
                ModelPickerGroupUi(id, models.first().provider, false, models.map { it.route.model })
            }
        val role = stringResource(R.string.profile_vision_role)
        ModelPickerSheetContent(
            ModelPickerSheetState(
                subtitle = stringResource(R.string.model_picker_role_line, role),
                groups = groups,
                recent = emptyList(),
                selectedProviderId = gemini.route.provider,
                selectedModel = gemini.route.model,
                visionWarning = null,
                testLine = null,
                testing = false,
                canTest = true,
                canApply = true,
                showClear = false,
                profilePicker = ProfilePicker(vision, rows),
            ),
            ModelPickerActions({}, { _, _ -> }, {}, {}, {}, onProbe = probe),
        )
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h2200dp")
class Stitch41ScreenshotTest {
    private fun capture(
        name: String,
        sheet: Boolean = false,
        content: @Composable () -> Unit,
    ) {
        captureRoboImage(File("src/test/screenshots/stitch41-$name.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                val background = if (sheet) Cp.colors.bgLayer1 else Cp.colors.bgBase
                Surface(color = background, contentColor = Cp.colors.labelPrimary) {
                    Box(Modifier.width(390.dp).padding(if (sheet) 0.dp else 16.dp)) { content() }
                }
            }
        }
    }

    @Test fun capabilities() {
        capture("capabilities") { Capabilities41Content(Sample41.page, Sample41.actions) }
    }

    @Test fun picker() {
        capture("picker", sheet = true) { Sample41.Picker() }
    }

    @Test fun profile() {
        capture("profile") { ModelProfile41Content(Sample41.custom, Sample41.actions) }
    }
}
