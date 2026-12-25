package dev.clavent.health.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.health.MINUTE_MS
import dev.clavent.health.WeekAsk
import dev.clavent.ui.theme.GroupCard
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** On Today only while the measuring week has something to say now. */
@Composable
internal fun WeekCard(
    app: ClaventApp,
    tick: Long,
    onOpen: () -> Unit,
) {
    val desk = app.healthDesk.week.desk
    val version by desk.version.collectAsState()
    val ask by produceState<WeekAsk?>(null, tick, version) {
        while (true) {
            value = withContext(Dispatchers.IO) { runCatching { desk.look() }.getOrNull() }
            delay(MINUTE_MS)
        }
    }
    ask?.let { WeekAskCard(it, onOpen) }
}

@Composable
internal fun WeekAskCard(
    ask: WeekAsk,
    onOpen: () -> Unit,
) {
    val (title, detail, action) =
        when (ask) {
            is WeekAsk.Measure ->
                Triple(
                    stringResource(R.string.health_week_day, ask.day),
                    when {
                        ask.readings > 0 -> stringResource(R.string.health_week_once_more)
                        ask.evening -> stringResource(R.string.health_week_now_evening)
                        else -> stringResource(R.string.health_week_now_morning)
                    },
                    R.string.health_week_measure,
                )
            WeekAsk.Result -> Triple(stringResource(R.string.health_week_over), stringResource(R.string.health_week_over_look), R.string.health_open)
            WeekAsk.Offer -> Triple(stringResource(R.string.health_week_due), stringResource(R.string.health_week_due_why), R.string.health_open)
        }
    GroupCard {
        Column(Modifier.padding(horizontal = Space.lg)) {
            MoneyLine(title, detail, action = stringResource(action), onAction = onOpen, onClick = onOpen, last = true)
        }
    }
}
