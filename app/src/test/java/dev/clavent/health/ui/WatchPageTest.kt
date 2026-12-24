package dev.clavent.health.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.health.Place
import dev.clavent.health.WatchMemory
import dev.clavent.health.WatchPath
import dev.clavent.health.WatchSpot
import dev.clavent.health.WatchStep
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime
import java.time.ZoneId

/** ADR-0113 slice 5 on the screen; the app and its pages are made up. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w411dp-h2400dp-mdpi", application = ScreenshotTestApplication::class)
class WatchPageTest {
    private val zone = ZoneId.of("Europe/Istanbul")

    private fun move(
        action: String,
        target: String? = null,
    ) = WatchStep(
        move =
            buildJsonObject {
                put("action", action)
                target?.let { put("target", it) }
            },
    )

    private fun look(metric: String) = WatchStep(spot = WatchSpot(metric, "x", Place(0, 0, 40)))

    private val path =
        WatchPath(
            "Örnek Saat",
            "com.example.watch",
            listOf(move("open"), move("tap", "Sağlık"), look("sleep"), look("pulse"), move("scroll"), move("tap", "#card"), look("blood_pressure")),
        )

    private val read =
        WatchMemory(
            allowed = true,
            path = path,
            readAt = LocalDateTime.of(2026, 12, 24, 8, 12).atZone(zone).toInstant().toEpochMilli(),
            brought = listOf("sleep", "pulse"),
        )

    private fun shoot(
        name: String,
        m: WatchMemory,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        busy: Boolean = false,
        failed: Boolean = false,
    ) = captureRoboImage(java.io.File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) {
            Column(Modifier.background(Cp.colors.bgBase).width(411.dp).padding(horizontal = Space.page, vertical = Space.sm)) {
                WatchBody(m, busy, failed, WatchActions(), zone)
            }
        }
    }

    @Test fun none() = shoot("health-watch-none", WatchMemory())

    @Test fun allowed() = shoot("health-watch-allowed", WatchMemory(allowed = true))

    @Test fun read() = shoot("health-watch", read)

    @Test fun light() = shoot("health-watch-light", read, AppSettings.Theme.LIGHT, busy = true)

    @Test fun lost() = shoot("health-watch-lost", read.copy(lost = true))

    @Test fun failed() = shoot("health-watch-failed", read.copy(readAt = null, brought = emptyList()), failed = true)
}
