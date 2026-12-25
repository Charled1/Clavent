package dev.clavent.ui.settings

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
import dev.clavent.policy.AccessLevel
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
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
import java.io.File

/**
 * App access visual lock (ADR-0060): stateless content with
 * sample state, dark and light. Record once with -Proborazzi.test.record=true, then verify without.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = ScreenshotTestApplication::class,
    qualifiers = "w390dp-h2000dp",
)
class Stitch0910ScreenshotTest {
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

    private fun appAccessRows(): List<AppAccessRowUi> =
        listOf(
            AppAccessRowUi(
                packageName = "example.post",
                label = "Posta Örneği",
                locked = false,
                read = AccessLevel.ALLOW,
                tap = AccessLevel.ALLOW,
                send = AccessLevel.ASK,
                spanLabelRes = R.string.access_span_default,
                hasRule = false,
                expired = false,
            ),
            AppAccessRowUi(
                packageName = "com.example.bank",
                label = "Banka",
                locked = true,
                read = null,
                tap = null,
                send = null,
                spanLabelRes = R.string.access_hardline,
                hasRule = false,
                expired = false,
            ),
            AppAccessRowUi(
                packageName = "example.browse",
                label = "Örnek Tarayıcı",
                locked = false,
                read = AccessLevel.ALLOW,
                tap = AccessLevel.ASK,
                send = AccessLevel.OFF,
                spanLabelRes = R.string.access_span_session,
                hasRule = true,
                expired = false,
            ),
        )

    @Composable
    private fun appAccessFrame() {
        val rows = appAccessRows()
        AppAccessContent(
            standing = stringResource(R.string.rights_access_ask),
            ruled = rows.filter { it.hasRule },
            others = rows.filter { !it.hasRule && !it.locked },
            onOpen = {},
        )
    }

    @Config(qualifiers = "tr-w390dp-h1400dp-xhdpi")
    @Test
    fun appAccessDark() {
        captureRoboImage(File("src/test/screenshots/stitch09-app-access-dark.png")) {
            Frame(AppSettings.Theme.DARK) { appAccessFrame() }
        }
    }

    @Config(qualifiers = "tr-w390dp-h1400dp-xhdpi")
    @Test
    fun appAccessLight() {
        captureRoboImage(File("src/test/screenshots/stitch09-app-access-light.png")) {
            Frame(AppSettings.Theme.LIGHT) { appAccessFrame() }
        }
    }
}
