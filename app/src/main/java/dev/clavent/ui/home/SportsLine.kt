package dev.clavent.ui.home

import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.Side
import dev.clavent.sports.Sport

/**
 * The first real live game of a switched-on sport as "GS 2–1 FB 67'"; null when no game is live,
 * when both scores are not known yet, or when the game's sport is switched off (basketball and
 * volleyball toggles included). Games arrive board-ordered (favourite team first), so the first
 * match is the one the sports board would lead with.
 */
fun sportsLiveLine(
    games: List<Game>,
    enabled: (Sport) -> Boolean,
): String? =
    games
        .firstOrNull { game ->
            game.state == GameState.LIVE &&
                enabled(game.sport) &&
                game.home.score != null &&
                game.away.score != null
        }?.let { game ->
            val score = "${game.home.score}–${game.away.score}"
            listOf(sideLabel(game.home), score, sideLabel(game.away), game.clock.trim())
                .filter { it.isNotEmpty() }
                .joinToString(" ")
        }

private fun sideLabel(side: Side): String = side.abbr.ifBlank { side.name }
