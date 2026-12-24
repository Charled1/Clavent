package dev.clavent.health.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.health.WaterAsk
import dev.clavent.health.WaterNotifier
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.LivePalette
import dev.clavent.ui.theme.Space

private const val PER_ROW = 8
private const val MAX_GLASSES = 16
private val GLASS = RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp, bottomStart = 12.dp, bottomEnd = 12.dp)
private val WRITTEN = Color(0xFF2C5F73)

/** How many glasses the sheet offers: at least eight, more when the day or the usual amount is higher. */
internal fun glassesOffered(ask: WaterAsk.Day): Int = if (maxOf(ask.glasses + 1, ask.target) <= PER_ROW) PER_ROW else MAX_GLASSES

/**
 * The approved evening sheet (docs/design/leap, "Su"): written glasses dark, the ones to add in mint. The usual day is
 * marked beforehand so a forgotten day takes one tap; nothing is written before the button. [onAnswer] null = it is right.
 */
@Composable
internal fun WaterDaySheet(
    ask: WaterAsk.Day,
    onAnswer: (Int?) -> Unit,
) {
    val offered = glassesOffered(ask)
    var picked by rememberSaveable { mutableIntStateOf((ask.usual ?: ask.glasses).coerceIn(minOf(ask.glasses, offered), offered)) }
    val extra = (picked - ask.glasses).coerceAtLeast(0)
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.page).padding(bottom = Space.lg).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Text(
            WaterNotifier.dayText(context, ask) + " " + stringResource(R.string.water_day_how_many),
            style = MaterialTheme.typography.titleLarge,
            color = Cp.colors.labelPrimary,
        )
        (1..offered).chunked(PER_ROW).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                row.forEach { n -> Glass(n, n <= ask.glasses, n <= picked, Modifier.weight(1f)) { picked = maxOf(ask.glasses, n) } }
            }
        }
        Text(
            if (extra == 0) {
                stringResource(R.string.water_day_nothing_new)
            } else {
                pluralStringResource(R.plurals.water_day_adding, extra, ask.glasses, extra)
            },
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelTertiary,
        )
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.sm), Alignment.CenterVertically) {
            CpButton(
                if (extra == 0) stringResource(R.string.water_day_pick) else pluralStringResource(R.plurals.water_day_save, picked, picked),
                { onAnswer(picked) },
                Modifier.weight(1f),
                enabled = extra > 0,
            )
            CpButton(WaterNotifier.rightText(context, ask.glasses), { onAnswer(null) }, primary = false)
        }
        Spacer(Modifier.height(Space.xs))
    }
}

@Composable
private fun Glass(
    n: Int,
    written: Boolean,
    full: Boolean,
    modifier: Modifier,
    onPick: () -> Unit,
) {
    val label = pluralStringResource(R.plurals.water_glasses, n, n)
    val fill =
        when {
            written -> WRITTEN
            full -> LivePalette.mint
            else -> Color.Transparent
        }
    Box(
        modifier.height(58.dp).clip(GLASS).background(fill)
            .let { if (written || full) it else it.border(1.5.dp, Cp.colors.borderStrong, GLASS) }
            .clickable(role = Role.Button, onClick = onPick)
            .semantics {
                contentDescription = label
                selected = full
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            n.toString(),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (full && !written) FontWeight.SemiBold else null,
            color =
                when {
                    written -> LivePalette.pearl
                    full -> LivePalette.ink
                    else -> Cp.colors.labelSecondary
                },
        )
    }
}
