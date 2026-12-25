package dev.clavent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import dev.clavent.ui.theme.pageGround
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Stitch 53b (shared model picker sheet) visual lock (ADR-0060): stateless content with sample
 * state, dark and light. Record: ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = dev.clavent.ui.ScreenshotTestApplication::class,
    qualifiers = "w390dp-h2000dp",
)
class Stitch53ScreenshotTest {
    @Composable
    private fun Frame(
        theme: AppSettings.Theme,
        content: @Composable () -> Unit,
    ) {
        ClaventTheme(theme) {
            Surface(Modifier.page(), color = pageGround, contentColor = Cp.colors.labelPrimary) {
                Box(Modifier.width(390.dp).page().padding(Space.page)) {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) { content() }
                }
            }
        }
    }

    @Composable
    private fun pickerFrame() {
        ModelPickerSheetContent(
            state =
                ModelPickerSheetState(
                    subtitle =
                        stringResource(
                            R.string.model_picker_role_line,
                            stringResource(R.string.model_picker_main_role),
                        ),
                    groups =
                        listOf(
                            ModelPickerGroupUi(
                                providerId = "opencode-go",
                                title = "OpenCode Go",
                                visionCapable = true,
                                models = listOf("muse-ember-1.1-free", "deepseek-v4.1-flash", "glm-5.3", "grok-4.7"),
                            ),
                            ModelPickerGroupUi(
                                providerId = "googleapis",
                                title = "Googleapis",
                                visionCapable = false,
                                models = listOf("gemini-2.5-flash", "gemini-2.5-pro"),
                            ),
                        ),
                    recent =
                        listOf(
                            ModelPickerRecentUi("opencode-go", "OpenCode Go", "muse-ember-1.1-free", true),
                            ModelPickerRecentUi("deepseek-api", "DeepSeek", "deepseek-v4.1-flash", false),
                            ModelPickerRecentUi("opencode-go", "OpenCode Go", "glm-5.3", true),
                        ),
                    selectedProviderId = "opencode-go",
                    selectedModel = "muse-ember-1.1-free",
                    visionWarning = null,
                    testLine = null,
                    testing = false,
                    canTest = true,
                    canApply = true,
                    showClear = false,
                ),
            actions =
                ModelPickerActions(
                    onDismiss = {},
                    onSelect = { _, _ -> },
                    onApply = {},
                    onTest = {},
                    onClear = {},
                ),
        )
    }

    @Test fun pickerDark() {
        captureRoboImage(java.io.File("src/test/screenshots/stitch53-picker-dark.png")) {
            Frame(AppSettings.Theme.DARK) { pickerFrame() }
        }
    }

    @Test fun pickerLight() {
        captureRoboImage(java.io.File("src/test/screenshots/stitch53-picker-light.png")) {
            Frame(AppSettings.Theme.LIGHT) { pickerFrame() }
        }
    }
}
