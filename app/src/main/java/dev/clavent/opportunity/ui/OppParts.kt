package dev.clavent.opportunity.ui

import android.content.res.Resources
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.ui.MoneyChoice
import dev.clavent.budget.ui.MoneyLook
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.opportunity.Barred
import dev.clavent.opportunity.Idea
import dev.clavent.opportunity.OppDoc
import dev.clavent.opportunity.SourceKind
import dev.clavent.opportunity.Way
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpSlider
import dev.clavent.ui.theme.Space
import kotlin.math.ceil

internal fun Barred.text(): Int =
    when (this) {
        Barred.LICENCE -> R.string.opp_barred_licence
        Barred.OTHERS_WORK -> R.string.opp_barred_others
        Barred.PLATFORM -> R.string.opp_barred_platform
        Barred.LOGIN -> R.string.opp_barred_login
        Barred.MONEY -> R.string.opp_barred_money
        Barred.HOURS -> R.string.opp_barred_hours
        Barred.UNCHECKED -> R.string.opp_barred_unchecked
    }

internal fun SourceKind.text(): Int =
    when (this) {
        SourceKind.FORUM -> R.string.opp_kind_forum
        SourceKind.SHOP -> R.string.opp_kind_shop
        SourceKind.SEARCH -> R.string.opp_kind_search
        SourceKind.NEWS -> R.string.opp_kind_news
        SourceKind.OFFICIAL -> R.string.opp_kind_official
        SourceKind.SOCIAL -> R.string.opp_kind_social
    }

internal fun Way.text(): Int =
    when (this) {
        Way.THREADS -> R.string.opp_way_threads
        Way.TELEGRAM -> R.string.opp_way_telegram
        Way.MARKET -> R.string.opp_way_market
        Way.SITE -> R.string.opp_way_site
        Way.HAND -> R.string.opp_way_hand
    }

private val HOURS =
    listOf(R.string.opp_hours_1, R.string.opp_hours_2, R.string.opp_hours_3, R.string.opp_hours_4, R.string.opp_hours_5, R.string.opp_hours_5, R.string.opp_hours_7, R.string.opp_hours_7)

/** Hours are said whole and never smaller than they are. */
internal fun needs(
    res: Resources,
    idea: Idea,
): String {
    val hours = ceil(idea.hours).toInt().coerceAtLeast(1)
    if (idea.money == 0) return res.getQuantityString(R.plurals.opp_needs_free, hours, hours)
    return res.getQuantityString(R.plurals.opp_needs_money, hours, hours, MoneyLook(false, res.configuration.locales[0]).lira(idea.money * MoneyLook.LIRA))
}

/** The corner's two answers; the sentence says what the hours rule out. */
@Composable
internal fun Answers(
    hours: Int,
    topics: String,
    onHours: (Int) -> Unit,
    onTopics: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = Space.lg)) {
        MoneyChoice(stringResource(R.string.opp_hours), pluralStringResource(R.plurals.opp_hours_n, hours, hours))
        CpSlider(hours, OppDoc.HOUR_RANGE, onValue = onHours)
        Text(stringResource(HOURS[hours - 1]), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelTertiary, minLines = 2)
        Text(stringResource(R.string.opp_topics), Modifier.padding(top = Space.lg, bottom = Space.sm), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelPrimary)
        OutlinedTextField(topics, { onTopics(it.take(TOPICS)) }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.opp_topics_hint)) })
        MoneyNote(stringResource(R.string.opp_topics_note))
    }
}

private const val TOPICS = OppDoc.MAX_TOPICS * OppDoc.TOPIC

internal fun topicsOf(text: String): List<String> = text.split(',', '\n').map(String::trim).filter(String::isNotEmpty)

/** Every idea on one line: what speaks for it to the right, against it to the left, a dash for what could not be found. */
@Composable
internal fun Scale(ideas: List<Idea>) {
    val c = Cp.colors
    Column(Modifier.fillMaxWidth().padding(top = Space.lg)) {
        for (i in ideas) {
            val (word, color) = verdict(i)
            val cons = i.against.count { !it.unknown }
            val lost = i.against.size - cons
            val spoken = stringResource(R.string.opp_scale_spoken, i.title, word, i.proofs.size, cons, lost)
            Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken }) {
                Row(Modifier.fillMaxWidth().padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                    Text(i.title, Modifier.weight(1f).alignByBaseline(), style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
                    Text(word, Modifier.alignByBaseline(), style = MaterialTheme.typography.bodySmall, color = color)
                }
                Canvas(Modifier.fillMaxWidth().height(34.dp)) { marks(i.proofs.size, cons, lost, Inks(c.success, c.warn, c.labelTertiary, c.borderStrong, c.labelPrimary, c.bgBase)) }
            }
        }
        Sides()
    }
}

/** The scale with nothing on it yet. */
@Composable
internal fun EmptyScale() {
    val c = Cp.colors
    val spoken = stringResource(R.string.opp_empty_spoken)
    Column(Modifier.fillMaxWidth().padding(top = Space.lg).clearAndSetSemantics { contentDescription = spoken }) {
        Canvas(Modifier.fillMaxWidth().height(84.dp)) {
            val middle = size.width / 2
            for (n in 1..EMPTY) {
                val y = size.height * n / (EMPTY + 1)
                drawLine(c.border, Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx())
                repeat(n) { drawCircle(c.borderStrong, 5.dp.toPx(), Offset(middle + (it + 1) * GAP.toPx(), y), style = Stroke(1.5.dp.toPx())) }
                repeat(EMPTY - n + 1) { drawCircle(c.borderStrong, 5.dp.toPx(), Offset(middle - (it + 1) * GAP.toPx(), y), style = Stroke(1.5.dp.toPx())) }
            }
            drawLine(c.labelPrimary, Offset(middle, 0f), Offset(middle, size.height), 1.5.dp.toPx(), StrokeCap.Round)
        }
        Sides()
    }
}

@Composable
private fun Sides() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
        Text(stringResource(R.string.opp_against), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Cp.colors.warn, textAlign = TextAlign.End)
        Text(stringResource(R.string.opp_for), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Cp.colors.success)
    }
}

@Composable
internal fun verdict(idea: Idea): Pair<String, Color> = if (idea.worth) stringResource(R.string.opp_mark_worth) to Cp.colors.success else stringResource(R.string.opp_mark_thin) to Cp.colors.warn

private class Inks(
    val pro: Color,
    val con: Color,
    val lost: Color,
    val line: Color,
    val middle: Color,
    val base: Color,
)

private const val EMPTY = 3
private val GAP = 20.dp

private fun DrawScope.marks(
    pros: Int,
    cons: Int,
    lost: Int,
    ink: Inks,
) {
    val y = size.height / 2
    val middle = size.width / 2
    val gap = minOf(GAP.toPx(), middle / (maxOf(pros, cons + lost) + 1))

    fun x(place: Int) = axis(place, 1, middle + gap, middle)
    drawLine(ink.line, Offset(x(-cons - lost), y), Offset(x(pros), y), 1.5.dp.toPx())
    repeat(pros) { drawCircle(ink.pro, 6.dp.toPx(), Offset(x(it + 1), y)) }
    repeat(cons) { ring(Offset(x(-it - 1), y), ink) }
    repeat(lost) {
        val at = x(-cons - it - 1)
        drawLine(ink.lost, Offset(at - 4.dp.toPx(), y), Offset(at + 4.dp.toPx(), y), 3.dp.toPx(), StrokeCap.Round)
    }
    drawLine(ink.middle, Offset(middle, y - 11.dp.toPx()), Offset(middle, y + 11.dp.toPx()), 1.5.dp.toPx(), StrokeCap.Round)
}

private fun DrawScope.ring(
    at: Offset,
    ink: Inks,
) {
    drawCircle(ink.base, 5.dp.toPx(), at)
    drawCircle(ink.con, 5.dp.toPx(), at, style = Stroke(2.2.dp.toPx()))
}

/** One mark in front of a reason: a dot for, a ring against, a dash for what is not known. */
@Composable
internal fun Mark(
    kind: MarkKind,
    modifier: Modifier = Modifier,
) {
    val c = Cp.colors
    Canvas(modifier) {
        val at = Offset(size.width / 2, size.height / 2)
        when (kind) {
            MarkKind.PRO -> drawCircle(c.success, 5.dp.toPx(), at)
            MarkKind.CON -> drawCircle(c.warn, 4.5.dp.toPx(), at, style = Stroke(2.dp.toPx()))
            MarkKind.LOST -> drawLine(c.labelTertiary, at - Offset(4.dp.toPx(), 0f), at + Offset(4.dp.toPx(), 0f), 3.dp.toPx(), StrokeCap.Round)
        }
    }
}

internal enum class MarkKind { PRO, CON, LOST }

/** Resources for the plural sentences built outside a composable. */
@Composable
internal fun res(): Resources = LocalContext.current.resources
