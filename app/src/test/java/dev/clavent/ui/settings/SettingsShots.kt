package dev.clavent.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space

internal object SettingsShots {
    internal fun shots(name: String, content: @Composable () -> Unit) {
        listOf("", "-light", "-large").forEach { suffix ->
            captureRoboImage(java.io.File("src/test/screenshots/$name$suffix.png")) {
                val density = androidx.compose.ui.platform.LocalDensity.current
                val scale = if (suffix == "-large") 1.5f else 1f
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, scale),
                ) {
                    Frame(if (suffix == "-light") AppSettings.Theme.LIGHT else AppSettings.Theme.DARK, content)
                }
            }
        }
    }

    @Composable
    private fun Frame(theme: AppSettings.Theme, content: @Composable () -> Unit) {
        ClaventTheme(theme) {
            androidx.compose.material3.Surface(
                color = Cp.colors.bgBase,
                contentColor = Cp.colors.labelPrimary,
            ) {
                Box(Modifier.width(390.dp).background(Cp.colors.bgBase).padding(Space.page)) {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) { content() }
                }
            }
        }
    }

}
