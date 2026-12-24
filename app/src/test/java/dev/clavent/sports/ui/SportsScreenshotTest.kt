package dev.clavent.sports.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.settings.AppSettings
import dev.clavent.sports.EventKind
import dev.clavent.sports.Game
import dev.clavent.sports.GameEvent
import dev.clavent.sports.GameState
import dev.clavent.sports.Side
import dev.clavent.sports.Sport
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 2.0 Spor (Stitch 16, ADR-0060): pills, segmented tabs and the live hero over a fake game, dark theme.
 * Re-record with: ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    qualifiers = "w411dp-h891dp-mdpi",
    application = dev.clavent.ui.ScreenshotTestApplication::class,
)
class SportsScreenshotTest {
    private val liveGame =
        Game(
            id = "g1",
            leagueId = "tur.1",
            sport = Sport.FOOTBALL,
            start = 0L,
            state = GameState.LIVE,
            clock = "67'",
            home = Side("gs", "Galatasaray", "G", 2),
            away = Side("fb", "Fenerbahçe", "F", 1),
            events =
                listOf(
                    GameEvent(EventKind.GOAL, "12'", "gs", "Icardi"),
                    GameEvent(EventKind.GOAL, "41'", "fb", "Dzeko"),
                    GameEvent(EventKind.GOAL, "58'", "gs", "Osimhen"),
                ),
        )

    @Test fun liveHeroDark() {
        captureRoboImage(java.io.File("src/test/screenshots/sports-live.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Column(Modifier.background(Cp.colors.bgBase).width(411.dp)) {
                    sportPills(listOf(Sport.FOOTBALL, Sport.BASKETBALL, Sport.VOLLEYBALL), Sport.FOOTBALL, {})
                    segmentedTabs(0, {})
                    liveHeroCard(liveGame, "67'", watched = false, {}, {})
                }
            }
        }
    }
}
