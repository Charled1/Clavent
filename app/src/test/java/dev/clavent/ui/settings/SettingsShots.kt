package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import java.io.File

internal object SettingsShots {
    internal fun shots(
        name: String,
        content: @Composable () -> Unit,
    ) {
        listOf("", "-light", "-large").forEach { suffix ->
            captureRoboImage(File("src/test/screenshots/$name$suffix.png")) {
                val density = LocalDensity.current
                val scale = if (suffix == "-large") 1.5f else 1f
                CompositionLocalProvider(
                    LocalDensity provides Density(density.density, scale),
                ) {
                    Frame(if (suffix == "-light") AppSettings.Theme.LIGHT else AppSettings.Theme.DARK, content)
                }
            }
        }
    }

    @Composable
    private fun Frame(
        theme: AppSettings.Theme,
        content: @Composable () -> Unit,
    ) {
        ClaventTheme(theme) {
            Surface(
                color = Cp.colors.bgBase,
                contentColor = Cp.colors.labelPrimary,
            ) {
                Box(Modifier.width(390.dp).page().padding(Space.page)) {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) { content() }
                }
            }
        }
    }
}
