package dev.clavent.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.proactive.R as PR
import dev.clavent.signal.Area
import dev.clavent.signal.MindMemory
import dev.clavent.signal.MindWake
import dev.clavent.signal.Share
import dev.clavent.ui.mind.MindLook
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** When the model may be woken: once a night, and a few times a day at most (ADR-0100). */
@Composable
internal fun ProactiveWakes(
    app: ClaventApp,
    enabled: Boolean,
) {
    val night by app.settings.mindNight.collectAsState()
    val day by app.settings.mindDayWakes.collectAsState()
    PlainSwitch(
        stringResource(PR.string.mind_night),
        stringResource(PR.string.mind_night_desc),
        night,
        enabled = enabled,
        onChange = app.settings::setMindNight,
    )
    PlainSlider(
        stringResource(PR.string.mind_day_wakes),
        day,
        0..MindWake.MAX_DAY_LIMIT,
        detail = stringResource(PR.string.mind_day_wakes_desc),
        enabled = enabled,
        onValue = app.settings::setMindDayWakes,
    )
}

/** "Hangi veriye bakayım?": every area off, counted on the phone, or read by the model too. */
@Composable
internal fun ProactiveAreas(
    app: ClaventApp,
    noteAboutCards: String,
) {
    val shares by app.settings.mindShares.collectAsState()
    PlainSection(stringResource(PR.string.mind_data), stringResource(PR.string.mind_data_note) + " " + noteAboutCards) {
        Area.entries.forEach { area ->
            AreaRow(area, shares[area] ?: Share.OFF, area == Area.entries.last()) { app.mind.setShare(area, it) }
        }
    }
}

internal fun areaLabel(a: Area): Int =
    when (a) {
        Area.BUDGET -> PR.string.mind_area_budget
        Area.CALENDAR -> PR.string.mind_area_calendar
        Area.FUTURES -> PR.string.mind_area_futures
        Area.HEALTH -> PR.string.mind_area_health
        Area.MESSAGES -> PR.string.mind_area_messages
        Area.SCREEN -> PR.string.mind_area_screen
    }

@Composable
internal fun AreaRow(
    area: Area,
    share: Share,
    last: Boolean = false,
    onPick: (Share) -> Unit,
) = PlainPick(
    stringResource(areaLabel(area)),
    listOf(PR.string.mind_share_off, PR.string.mind_share_phone, PR.string.mind_share_model).map { stringResource(it) },
    share.ordinal,
    last = last,
) { onPick(Share.entries[it]) }

/** What happened today, "Şimdi bak", and the signs that were kept back. */
@Composable
internal fun ProactiveToday(app: ClaventApp) {
    val memory by app.mind.store.state.collectAsState()
    val looking by app.mind.looking.collectAsState()
    val hidden by app.mainMoneyPrefs.hideAmounts.collectAsState()
    var open by remember { mutableStateOf(false) }
    val look = remember(hidden) { MindLook(app.mind.words, hidden) }
    val kept = memory.view?.let { v -> v.findings.filter { it.id != v.top } }.orEmpty()
    PlainSection(
        stringResource(PR.string.mind_today),
        stringResource(PR.string.mind_today_counts, wakesToday(memory), memory.view?.findings.orEmpty().size, kept.size),
    ) {
        if (open) kept.forEachIndexed { i, it -> MoneyLine(look.saying(it, memory).title, last = i == kept.lastIndex) }
        PlainActs {
            DiagGo(stringResource(if (looking) PR.string.mind_looking else PR.string.mind_look_now), enabled = !looking, onClick = app.mind::lookNow)
            if (kept.isNotEmpty() && !open) MoneyGo(stringResource(PR.string.mind_unshown), Modifier) { open = true }
        }
    }
}

private fun wakesToday(memory: MindMemory): Int =
    memory.wakes.count { Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).toLocalDate() == LocalDate.now() }
