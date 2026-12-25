package dev.clavent.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.mcp.Risk
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.GrantSpan
import dev.clavent.settings.AppSettings
import dev.clavent.tools.miniapp.MiniAppManifest
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Hairline
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.CompletableDeferred
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = ScreenshotTestApplication::class,
    qualifiers = "tr-w390dp-h884dp",
)
class MiniAppRunnerScreenshotTest {
    @Test fun runnerWithApproval() {
        val manifest = MiniAppManifest("market", "Market listesi", "1.0.0", tools = listOf("notify", "calendar_read"))
        val entry = MiniAppEntryUi(manifest.id, emptyList(), manifest)
        val request =
            ApprovalCenter.Pending(
                1,
                "notify",
                "Bildirim gönder",
                "",
                CompletableDeferred(),
                options = listOf(GrantSpan.ONCE, GrantSpan.ALWAYS),
            )
        captureRoboImage(File("src/test/screenshots/stitch38-mini-app.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                val c = Cp.colors
                Column(Modifier.width(390.dp).height(884.dp).background(c.bgBase)) {
                    MiniAppFrame(entry, {}, {}, Modifier.weight(1f)) {
                        // A deterministic stand-in for the installed HTML in the WebView slot.
                        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                            listOf("Süt", "Ekmek", "Yumurta").forEach { item ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(c.bgLayer2, Radius.lg)
                                        .border(Hairline, c.border, Radius.lg),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(false, {})
                                    Text(item, color = c.labelPrimary)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                                Text(
                                    "Ekle",
                                    Modifier.weight(1f).background(c.bgBase, Radius.lg).padding(Space.lg),
                                    color = c.labelTertiary,
                                )
                                val button = Modifier.background(c.bgLayer2, Radius.lg).padding(Space.lg)
                                Text("+", button, color = c.labelPrimary)
                            }
                        }
                    }
                    MiniAppSheet(entry.name, request, Risk.WRITE) { _, _ -> }
                }
            }
        }
    }
}
