package dev.clavent.sports.ui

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
 * 2.0 Spor (Stitch 16, ADR-0060): the sport choice and the live card over a fake game, dark theme.
 * Re-record with: ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    qualifiers = "w411dp-h891dp-mdpi",
    application = ScreenshotTestApplication::class,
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
        captureRoboImage(File("src/test/screenshots/sports-live.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Column(Modifier.page().width(411.dp)) {
                    SportPick(listOf(Sport.FOOTBALL, Sport.BASKETBALL, Sport.VOLLEYBALL), Sport.FOOTBALL) {}
                    LiveCard(liveGame, "Süper Lig", "67'", watched = false, {}) {}
                }
            }
        }
    }
}
