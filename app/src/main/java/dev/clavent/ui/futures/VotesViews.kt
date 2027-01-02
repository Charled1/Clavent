package dev.clavent.ui.futures

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.ui.MoneySection
import dev.clavent.futures.Ballot
import dev.clavent.futures.Council
import dev.clavent.futures.Seat
import dev.clavent.futures.SeatRecord
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpColors
import dev.clavent.ui.theme.Space

internal fun seatName(seat: Seat): Int =
    when (seat) {
        Seat.TREND -> R.string.vd_seat_trend
        Seat.RISK -> R.string.vd_seat_risk
        Seat.MARKET -> R.string.vd_seat_market
        Seat.AGAINST -> R.string.vd_seat_against
    }

/** The four judges, each with its answer and the one sentence that decided it. */
@Composable
internal fun VotesOn(votes: List<Ballot>) {
    if (votes.isEmpty()) return
    val yes = votes.count { it.yes == true }
    val outcome = stringResource(if (Council.passed(votes)) R.string.vd_votes_passed else R.string.vd_votes_failed, Council.NEED)
    MoneySection(stringResource(R.string.vd_votes, votes.size, yes), outcome) {
        val pilot = dev.clavent.futures.PaperCouncil.ballotBlock(votes)
        Text(
            stringResource(
                when (pilot) {
                    dev.clavent.futures.PaperCouncil.Result.RISK -> R.string.paper_risk
                    null -> R.string.paper_pass
                    else -> R.string.paper_votes
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelSecondary,
        )
        votes.forEach { vote ->
            val said =
                stringResource(
                    when (vote.yes) {
                        true -> R.string.vd_vote_yes
                        false -> R.string.vd_vote_no
                        null -> R.string.vd_vote_none
                    },
                )
            val c = Cp.colors
            Row(Modifier.fillMaxWidth().padding(vertical = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                Canvas(Modifier.padding(top = Space.xxs).size(20.dp).clearAndSetSemantics {}) { mark(vote.yes, c) }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(seatName(vote.seat)) + ": " + said, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
                    if (vote.reason.isNotBlank()) Text(vote.reason, style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
                }
            }
        }
    }
}

/** A tick, a cross or an empty ring: the shape says it without the colour. */
private fun DrawScope.mark(
    yes: Boolean?,
    c: CpColors,
) {
    val r = size.minDimension / 2
    if (yes == null) {
        drawCircle(c.labelTertiary, r - 1.dp.toPx(), style = Stroke(1.5.dp.toPx()))
        return
    }
    drawCircle(if (yes) c.success else c.warn, r)
    val line = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
    val sign = Path()
    if (yes) {
        sign.moveTo(r * 0.55f, r * 1.05f)
        sign.lineTo(r * 0.88f, r * 1.38f)
        sign.lineTo(r * 1.46f, r * 0.7f)
    } else {
        sign.moveTo(r * 0.64f, r * 0.64f)
        sign.lineTo(r * 1.36f, r * 1.36f)
        sign.moveTo(r * 1.36f, r * 0.64f)
        sign.lineTo(r * 0.64f, r * 1.36f)
    }
    drawPath(sign, c.bgBase, style = line)
}

/** Which judge was right how often, once the trades behind the votes have ended. */
@Composable
internal fun SeatRecords(seats: List<SeatRecord>) {
    if (seats.none { it.votes > 0 }) return
    val c = Cp.colors
    MoneySection(stringResource(R.string.vd_seats), stringResource(R.string.vd_seats_text)) {
        seats.forEach { s ->
            Column(Modifier.fillMaxWidth().padding(vertical = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Row(Modifier.fillMaxWidth()) {
                    Text(stringResource(seatName(s.seat)), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
                    Text(stringResource(R.string.vd_seat_right, s.votes, s.right), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
                }
                Canvas(Modifier.fillMaxWidth().height(6.dp).clearAndSetSemantics {}) {
                    drawPath(bar(0f, 0f, size.width, size.height, 3.dp.toPx()), c.bgModule)
                    if (s.right > 0) drawPath(bar(0f, 0f, axis(s.right, s.votes, size.width), size.height, 3.dp.toPx()), c.accent)
                    drawLine(c.labelPrimary, Offset(size.width / 2, -3.dp.toPx()), Offset(size.width / 2, size.height + 3.dp.toPx()), 1.5.dp.toPx())
                }
            }
        }
    }
}
