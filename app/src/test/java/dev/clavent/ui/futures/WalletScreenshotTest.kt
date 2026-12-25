package dev.clavent.ui.futures

import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.futures.FuturesAccount
import dev.clavent.futures.PaperPortfolio
import dev.clavent.futures.WalletRead
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.settings.AskBody
import dev.clavent.ui.theme.ClaventTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The wallet sheet over fixed amounts. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class WalletScreenshotTest {
    @Test
    @Config(qualifiers = "tr-w360dp-h800dp")
    fun expandedWallet() = walletShot("wallet-dark", AppSettings.Theme.DARK, 1f)

    @Test
    @Config(qualifiers = "tr-w320dp-h1000dp")
    fun narrowWallet() = walletShot("wallet-large-text", AppSettings.Theme.LIGHT, 1.5f)

    private fun walletShot(
        name: String,
        theme: AppSettings.Theme,
        scale: Float,
    ) {
        captureRoboImage(File("src/test/screenshots/" + name + ".png")) {
            ClaventTheme(theme) {
                val density = LocalDensity.current.density
                CompositionLocalProvider(
                    LocalDensity provides Density(density, scale),
                ) {
                    Surface {
                        AskBody(stringResource(R.string.futures_wallet_title)) {
                            WalletLines(
                                WalletRead.Ok(FuturesAccount(1234.56, 1200.0, 875.0, 34.56)),
                                WalletRead.NoKey,
                                PaperPortfolio(1000.0, -128.25, 600.0, 123, 5, 1),
                            ) {}
                        }
                    }
                }
            }
        }
    }
}
