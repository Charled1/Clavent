package dev.clavent.ui.futures

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.futures.RaceVerdict
import dev.clavent.futures.Strategy
import dev.clavent.futures.StrategyRace
import dev.clavent.futures.changesFrom
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.GroupCard
import dev.clavent.ui.theme.Space
import java.util.Locale

/** "Gece kırılımı sürümü · çıkışlar değişti" */
@Composable
internal fun VariantOf(
    line: StrategyLine,
    parent: Strategy,
) = Text(
    modifier = Modifier.padding(bottom = Space.xs),
    text = stringResource(R.string.race_variant_of, parent.name, changesText(LocalContext.current, line.strategy.plan.changesFrom(parent.plan))),
    style = MaterialTheme.typography.labelMedium,
    color = Cp.colors.accentText,
)

/** [done] of [all] steps towards a verdict. */
@Composable
internal fun Segments(
    done: Int,
    all: Int,
) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth().padding(top = Space.xs), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(all) { i ->
            Box(Modifier.weight(1f).height(5.dp).clip(CircleShape).background(if (i < done) c.accent else c.bgModule))
        }
    }
}

/** On the card: how far the decision is and who is ahead. */
@Composable
internal fun RaceState(line: RaceLine) {
    val c = Cp.colors
    val locale = LocalConfiguration.current.locales[0]
    val race = line.race
    val lead = race.own.totalR - race.other.totalR
    ToNextLook(race)
    Text(
        when {
            race.evidence == 0 -> stringResource(R.string.race_waiting, line.rival.name)
            lead >= 0 -> stringResource(R.string.race_ahead, line.rival.name, fmtR(lead, locale).removePrefix("+"))
            else -> stringResource(R.string.race_behind, line.rival.name, fmtR(-lead, locale).removePrefix("+"))
        },
        style = MaterialTheme.typography.bodySmall,
        color = c.labelPrimary,
    )
    LooksLeft(race)
}

/**
 * The stretch from the last decision point to the next: up to 30 segments, where the whole way to 90 would draw them too thin
 * to see. A race that is won waits for the variant's own proof, not for blocks.
 */
@Composable
private fun ToNextLook(race: StrategyRace) {
    val next = race.nextLook ?: return
    if (race.verdict == RaceVerdict.WON) return
    Segments(race.evidence - race.lastLook, next - race.lastLook)
}

/** What the race waits for next; a race won after its last decision point still waits for the variant's own proof. */
@Composable
private fun LooksLeft(race: StrategyRace) {
    val next = race.nextLook
    val text =
        when {
            race.verdict == RaceVerdict.WON -> stringResource(R.string.race_proof_waits)
            next == null -> return
            else -> pluralStringResource(R.plurals.race_left, next - race.evidence, next - race.evidence)
        }
    Text(text, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
}

/** The variant and its incumbent over the window both share, and how big the lead must be to count. */
@Composable
internal fun RaceCard(
    variant: Strategy,
    line: RaceLine,
) {
    val c = Cp.colors
    val locale = LocalConfiguration.current.locales[0]
    val race = line.race
    GroupCard {
        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(
                stringResource(R.string.race_title),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                color = c.labelPrimary,
            )
            Text(stringResource(R.string.race_text), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
            ToNextLook(race)
            LooksLeft(race)
            if (race.own.trades + race.other.trades > 0) {
                Column {
                    Side("", stringResource(R.string.strategy_row_trades), stringResource(R.string.race_total), stringResource(R.string.race_drop), head = true)
                    Side(variant.name, "${race.own.trades}", fmtR(race.own.totalR, locale), dropText(race.own.maxDrawdownR, locale))
                    Side(line.rival.name, "${race.other.trades}", fmtR(race.other.totalR, locale), dropText(race.other.maxDrawdownR, locale))
                }
            }
            val error = race.error
            val needed = race.needed
            if (error != null && needed != null) {
                Text(
                    pluralStringResource(R.plurals.race_gauge, race.blockDays, race.blockDays),
                    Modifier.padding(top = Space.sm),
                    style = MaterialTheme.typography.labelMedium,
                    color = c.labelSecondary,
                )
                LuckGauge(race.gain, error, needed)
                Text(
                    stringResource(R.string.race_needed, fmtR(needed, locale), race.trial),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelTertiary,
                )
            }
        }
    }
}

private fun dropText(
    value: Double,
    locale: Locale,
) = "%.1fR".format(locale, value)

@Composable
private fun Side(
    name: String,
    trades: String,
    total: String,
    drop: String,
    head: Boolean = false,
) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics(mergeDescendants = true) {}) {
        Text(name, Modifier.weight(1.6f), style = MaterialTheme.typography.bodySmall, color = c.labelPrimary)
        listOf(trades, total, drop).forEach {
            Text(
                it,
                Modifier.weight(1f),
                style = if (head) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                color = if (head) c.labelSecondary else c.labelPrimary,
                textAlign = TextAlign.End,
            )
        }
    }
    HorizontalDivider(color = c.border)
}
