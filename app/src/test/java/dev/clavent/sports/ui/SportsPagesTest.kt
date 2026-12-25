package dev.clavent.sports.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.settings.AppSettings
import dev.clavent.sports.Board
import dev.clavent.sports.EventKind
import dev.clavent.sports.FavTeam
import dev.clavent.sports.Game
import dev.clavent.sports.GameEvent
import dev.clavent.sports.GameState
import dev.clavent.sports.LeagueRules
import dev.clavent.sports.Leagues
import dev.clavent.sports.Lineup
import dev.clavent.sports.MatchSummary
import dev.clavent.sports.MemoryKv
import dev.clavent.sports.Side
import dev.clavent.sports.Sport
import dev.clavent.sports.SportsHub
import dev.clavent.sports.SportsPrefs
import dev.clavent.sports.StandingRow
import dev.clavent.sports.Standings
import dev.clavent.sports.StatLine
import dev.clavent.sports.UnsupportedSource
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.page
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "tr-w411dp-h891dp-mdpi", application = ScreenshotTestApplication::class)
class SportsPagesTest {
    private val league = Leagues.byId("tur.1")!!
    private val team = FavTeam("a", "Kuzey Yıldızı", league.id)
    private val prefs =
        SportsPrefs(MemoryKv()).apply {
            setFavorite(Sport.FOOTBALL, team)
            setRules(league.id, LeagueRules(3, 1, 0, 2, 5))
        }
    private val hub = SportsHub(UnsupportedSource, prefs, { 1_797_681_600_000L })
    private val game =
        Game(
            "g1", "tur.1", Sport.FOOTBALL, 0L, GameState.LIVE, "67′",
            Side("a", "Kuzey Yıldızı", "KY", 2), Side("b", "Boğazhisar", "BH", 1),
            events =
                listOf(
                    GameEvent(EventKind.GOAL, "12′", "a", "S. Demir"),
                    GameEvent(EventKind.GOAL, "41′", "b", "A. Deniz"),
                    GameEvent(EventKind.RED_CARD, "45′", "b", "E. Ak"),
                    GameEvent(EventKind.GOAL, "58′", "a", "S. Demir"),
                ),
        )
    private val summary =
        MatchSummary(
            stats = listOf(StatLine("Şut", "12", "7"), StatLine("Topla oynama", "56%", "44%")),
            lineups =
                listOf(
                    Lineup(
                        "Kuzey Yıldızı",
                        "4-2-3-1",
                        listOf("1 Ali", "2 Efe", "3 Veli", "4 Alp", "5 Can", "6 Ege", "8 Bora", "11 Aras", "7 Samet", "10 Deniz", "9 Demir"),
                        listOf("14 Yiğit"),
                        ordered = true,
                    ),
                ),
        )

    @Composable
    private fun tabs(tab: Int) = SportTabs(listOf("Bugün", "Puan durumu", "Takımlarım"), tab) {}

    private fun shot(
        name: String,
        light: Boolean,
        width: Int,
        gap: Int = 0,
        page: @Composable () -> Unit,
    ) {
        captureRoboImage(File("src/test/screenshots/sports-$name.png")) {
            ClaventTheme(if (light) AppSettings.Theme.LIGHT else AppSettings.Theme.DARK) {
                Column(
                    Modifier.width(width.dp).page().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(gap.dp),
                ) { page() }
            }
        }
    }

    @Test fun todayDark() =
        shot("today-dark", false, 392) {
            tabs(0)
            val today = LocalDate.of(2026, 12, 19)
            DayStrip(today, today) {}
            val later =
                game.copy(
                    id = "g2",
                    start = 1_797_706_800_000L,
                    state = GameState.PRE,
                    clock = "",
                    events = emptyList(),
                    home = Side("c", "Ada", "AD", null),
                    away = Side("d", "Sahil", "SH", null),
                )
            DayContent(hub, Board(listOf(game, later), emptyList()), null, true, null, {}, {})
        }

    @Test fun flowLight() =
        shot("flow-light", true, 392, gap = 12) {
            MatchBody(game, game.clock, summary, 0) {}
        }

    @Test fun standingsLight() =
        shot("standings-light", true, 392) {
            tabs(1)
            val names = listOf("Boğazhisar", "Kuzey Yıldızı", "Ada", "Sahil", "Çamlıtepe", "Yıldırım")
            val table =
                Standings(
                    "tur.1",
                    names.mapIndexed { index, name ->
                        StandingRow(index + 1, if (index == 1) "a" else "t$index", name, 12, (27 - 2 * index).toString(), "+${12 - index}", null)
                    },
                )
            TableContent(hub, league, table) {}
        }

    @Test fun teamsDark() =
        shot("teams-dark", false, 392) {
            tabs(2)
            val results =
                (0..4).map {
                    game.copy(
                        id = "m$it",
                        state = GameState.POST,
                        clock = "FT",
                        start = 1_797_681_600_000L - (5 - it) * 604_800_000L,
                        home = game.home.copy(score = it),
                        events = emptyList(),
                    )
                }
            TeamResults(hub, team, league, Board(results, emptyList())) {}
        }

    @Test fun squadDark() =
        shot("squad-dark", false, 392, gap = 12) {
            MatchBody(game, game.clock, summary, 1) {}
        }

    @Test
    @Config(fontScale = 1.3f)
    fun compareSmall() =
        shot("compare-small", true, 320, gap = 12) {
            MatchBody(game, game.clock, summary, 2) {}
        }

    @Test fun rulesDark() = shot("rules-dark", false, 392) { RulesPage(league, LeagueRules(3, 1, 0, 2, null), {}) {} }

    @Test fun noSourceLight() = shot("no-source-light", true, 392) { NoSource {} }
}
