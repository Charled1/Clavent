package dev.clavent.health.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import dev.clavent.R
import dev.clavent.health.Danger
import dev.clavent.health.DangerRun
import dev.clavent.health.DangerStage
import dev.clavent.health.DangerStore
import dev.clavent.health.DangerWords
import dev.clavent.health.HealthFormat
import dev.clavent.health.HealthMetric
import dev.clavent.health.Measurement
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space

/** A dangerous reading the page has to speak about first: the newest reading of its row, and the row. */
internal data class DangerNow(
    val last: Measurement,
    val run: DangerRun,
)

/** The rows still worth a word at [now]; [last] is the newest judged reading of a metric. */
internal fun dangersNow(
    store: DangerStore,
    now: Long,
    last: (HealthMetric) -> Measurement?,
): List<DangerNow> =
    HealthMetric.entries.mapNotNull { m ->
        val run = store.run(m)?.takeIf { Danger.shown(it, now) } ?: return@mapNotNull null
        last(m)?.let { DangerNow(it, run) }
    }.sortedByDescending { it.run.stage }

/** The fixed rule on the Health page (ADR-0113): what was read, what to do, and when not to wait. */
@Composable
internal fun DangerCard(
    danger: DangerNow,
    onMeasured: () -> Unit,
) {
    val c = Cp.colors
    val context = LocalContext.current
    val (last, run) = danger
    val call = run.stage == DangerStage.CALL
    Column(
        Modifier.fillMaxWidth().clip(Radius.xl).background(c.warnSoft).padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        val value = HealthFormat.value(last.metric, last.reading)
        Text(
            stringResource(R.string.health_danger_read, value) + " " + stringResource(DangerWords.title(last.metric, run.side, run.stage)),
            Modifier.semantics {
                heading()
                liveRegion = LiveRegionMode.Assertive
            },
            style = MaterialTheme.typography.titleLarge,
            color = c.labelPrimary,
        )
        Text(
            stringResource(if (call) R.string.health_danger_three else R.string.health_danger_one, run.times.size, Danger.IN_A_ROW),
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelSecondary,
        )
        Text(
            stringResource(DangerWords.signs(run.stage)),
            style = MaterialTheme.typography.bodyLarge,
            color = c.labelPrimary,
        )
        FlowRow(
            Modifier.padding(top = Space.xs),
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            CpButton(stringResource(R.string.health_danger_dial), { DangerWords.dial(context) }, primary = call, danger = call)
            CpButton(stringResource(R.string.health_danger_again), onMeasured, primary = !call)
        }
    }
}
