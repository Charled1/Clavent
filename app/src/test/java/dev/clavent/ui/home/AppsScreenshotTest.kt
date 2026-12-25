package dev.clavent.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.settings.AppSettings
import dev.clavent.tools.miniapp.MiniAppManifest
import dev.clavent.tools.miniapp.MiniAppNetwork
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.page
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 2.0 stitch (24-bugun-koyu / 21-uygulamalar, ADR-0060): the Uygulamalar screen, recorded from fixed fixture data. Re-record with:
 * ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = ScreenshotTestApplication::class,
    qualifiers = "tr-w390dp-h844dp",
)
class AppsScreenshotTest {
    private data class MiniAppFixture(
        val id: String,
        val name: String,
        val version: String,
        val tools: List<String>,
        val hosts: List<String>,
        val description: String = "",
        val icon: String = "",
    )

    private fun miniApp(fixture: MiniAppFixture) =
        MiniAppEntryUi(
            fixture.id,
            versions = listOf(fixture.version),
            manifest =
                MiniAppManifest(
                    id = fixture.id,
                    name = fixture.name,
                    version = fixture.version,
                    description = fixture.description,
                    icon = fixture.icon,
                    tools = fixture.tools,
                    network = MiniAppNetwork(fixture.hosts),
                ),
        )

    private val miniApps =
        listOf(
            miniApp(
                MiniAppFixture(
                    "fatura-takip",
                    "Fatura Takip",
                    "3.0.0",
                    listOf("notif_read", "notify_user"),
                    emptyList(),
                    description = "Faturaları tek listede",
                    icon = "receipt",
                ),
            ),
            miniApp(
                MiniAppFixture(
                    "su-sayaci",
                    "Su Sayacı",
                    "1.0.0",
                    emptyList(),
                    emptyList(),
                    description = "Günlük su hedefi",
                    icon = "droplet",
                ),
            ),
            miniApp(
                MiniAppFixture(
                    "kur-cevirici",
                    "Kur Çevirici",
                    "2.0.1",
                    emptyList(),
                    listOf("tcmb.gov.tr"),
                    description = "Anlık döviz ve altın çevirici",
                    icon = "exchange",
                ),
            ),
        )

    @Test fun appsDark() {
        captureRoboImage(File("src/test/screenshots/apps-dark.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(390.dp).height(844.dp).page()) {
                    AppsContent(miniApps, {}, {})
                }
            }
        }
    }

    @Test fun appsLargeText() {
        captureRoboImage(File("src/test/screenshots/apps-large-text.png")) {
            ClaventTheme(AppSettings.Theme.LIGHT) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                    Box(Modifier.width(320.dp).height(844.dp).page()) {
                        AppsContent(miniApps, {}, {})
                    }
                }
            }
        }
    }

    @Test fun appsLight() {
        captureRoboImage(File("src/test/screenshots/apps-light.png")) {
            ClaventTheme(AppSettings.Theme.LIGHT) {
                Box(Modifier.width(390.dp).height(844.dp).page()) {
                    AppsContent(miniApps, {}, {})
                }
            }
        }
    }

    @Test fun about() {
        captureRoboImage(File("src/test/screenshots/apps-about.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(390.dp).height(844.dp).page()) { MiniAppAbout(miniApps.first().copy(versions = listOf("2.1.0")), {}, {}) }
            }
        }
    }

    @Test fun appsEmpty() {
        captureRoboImage(File("src/test/screenshots/apps-empty.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(390.dp).height(844.dp).page()) { AppsContent(emptyList(), {}, {}) }
            }
        }
    }
}
