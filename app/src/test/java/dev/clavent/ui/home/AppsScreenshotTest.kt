package dev.clavent.ui.home

import androidx.compose.foundation.background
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
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 2.0 stitch (24-bugun-koyu / 21-uygulamalar, ADR-0060): the Uygulamalar screen, recorded from fixed fixture data. Re-record with:
 * ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = dev.clavent.ui.ScreenshotTestApplication::class,
    qualifiers = "w390dp-h844dp",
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

    private val areas =
        listOf(
            AreaEntry(
                CpIcons.Wallet,
                "Budget",
                "4,250 left",
                AreaValueTone.NORMAL,
                Destination.BUDGET,
                AreaHue.VIOLET,
                description = "Budget left this month",
            ),
            AreaEntry(
                CpIcons.Candles,
                "Futures",
                "▲ +12.40 USDT",
                AreaValueTone.POSITIVE,
                Destination.FUTURES,
                AreaHue.GREEN,
                description = "Open futures positions",
            ),
            AreaEntry(
                CpIcons.Chart,
                "Investing",
                "186,420 TL",
                AreaValueTone.NORMAL,
                Destination.BUDGET,
                AreaHue.BLUE,
                description = "Your investment portfolio",
            ),
            AreaEntry(
                CpIcons.Heart,
                "Health",
                "6,240 steps",
                AreaValueTone.NORMAL,
                Destination.HEALTH,
                AreaHue.PINK,
                description = "Steps, sleep and water",
            ),
            AreaEntry(
                CpIcons.Ball,
                "Sports",
                "GS 2–1 FB 67'",
                AreaValueTone.NORMAL,
                Destination.SPORTS,
                AreaHue.AMBER,
                description = "Live scores of the leagues you follow",
            ),
            AreaEntry(
                CpIcons.Database,
                "Memory",
                "412 records",
                AreaValueTone.NORMAL,
                Destination.MEMORY,
                AreaHue.VIOLET,
                description = "What Orion remembers",
            ),
        )

    private val miniApps =
        listOf(
            miniApp(
                MiniAppFixture(
                    "fatura-takip",
                    "Fatura Takip",
                    "3.0.0",
                    listOf("miniapp_kv_get", "miniapp_kv_set", "notif_post"),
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
                    listOf("http_get"),
                    listOf("tcmb.gov.tr"),
                    description = "Anlık döviz ve altın çevirici",
                    icon = "exchange",
                ),
            ),
        )

    private val actions = AppsActions(onBack = {}, onNavigate = {}, onNewMiniApp = {}, onAsk = {})

    @Test fun appsDark() {
        captureRoboImage(java.io.File("src/test/screenshots/apps-dark.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(390.dp).height(844.dp).background(Cp.colors.bgBase)) {
                    AppsContent(areas, miniApps, actions)
                }
            }
        }
    }

    @Test fun appsLargeText() {
        captureRoboImage(java.io.File("src/test/screenshots/apps-large-text.png")) {
            ClaventTheme(AppSettings.Theme.LIGHT) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                    Box(Modifier.width(320.dp).height(844.dp).background(Cp.colors.bgBase)) {
                        AppsContent(areas, miniApps, actions)
                    }
                }
            }
        }
    }

    @Test fun appsLight() {
        captureRoboImage(java.io.File("src/test/screenshots/apps-light.png")) {
            ClaventTheme(AppSettings.Theme.LIGHT) {
                Box(Modifier.width(390.dp).height(844.dp).background(Cp.colors.bgBase)) {
                    AppsContent(areas, miniApps, actions)
                }
            }
        }
    }
}
