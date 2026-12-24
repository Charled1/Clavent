package dev.clavent.ui.futures

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.futures.PaperPortfolio
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The wallet sheet over fixed amounts. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = dev.clavent.ui.ScreenshotTestApplication::class)
class WalletScreenshotTest {
    @Test
    @Config(qualifiers = "tr-w360dp-h800dp")
    fun expandedWallet() = walletShot("wallet-dark", AppSettings.Theme.DARK, 1f)

    @Test
    @Config(qualifiers = "tr-w320dp-h1000dp")
    fun narrowWallet() = walletShot("wallet-large-text", AppSettings.Theme.LIGHT, 1.5f)

    private fun walletShot(name: String, theme: AppSettings.Theme, scale: Float) {
        captureRoboImage(java.io.File("src/test/screenshots/" + name + ".png")) {
            ClaventTheme(theme) {
                val density = androidx.compose.ui.platform.LocalDensity.current.density
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density, scale),
                ) {
                    Box(Modifier.background(Cp.colors.bgBase)) {
                        WalletDetails(
                            dev.clavent.futures.WalletRead.Ok(dev.clavent.futures.FuturesAccount(1234.56, 1200.0, 875.0, 34.56)),
                            dev.clavent.futures.WalletRead.NoKey,
                            PaperPortfolio(1000.0, -128.25, 600.0, 123, 5, 1),
                        ) { androidx.compose.material3.TextButton(onClick = {}) { androidx.compose.material3.Text(stringResource(R.string.futures_paper_reset)) } }
                    }
                }
            }
        }
    }
}
