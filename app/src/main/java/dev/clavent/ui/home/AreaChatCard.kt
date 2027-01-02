package dev.clavent.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.Pool
import dev.clavent.budget.ui.MainMoneyLabels
import dev.clavent.budget.ui.rememberPortfolio
import dev.clavent.invest.InvestFormat
import dev.clavent.ui.chat.TurnWork
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.rememberResumeCount
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** An area under a reply: one figure with its name where there is one, a sentence otherwise, and at most a few lines. */
internal data class AreaCardUi(
    val name: String,
    val big: Pair<String, String>? = null,
    val say: String? = null,
    val rows: List<Pair<String, String>> = emptyList(),
)

/** What the budget says of itself now; null words mean nothing was written down yet. */
internal fun budgetCard(
    name: String,
    p: Pool?,
    /** Part of the balance, but not in the account. */
    inFund: Long,
    hidden: Boolean,
    words: (Int) -> String,
): AreaCardUi {
    if (p == null || !p.known) return AreaCardUi(name, say = words(R.string.area_card_budget_none))

    fun money(v: Long) = MainMoneyLabels.withUnit(v, hidden)
    val free =
        when {
            p.shortfall > 0 -> words(R.string.area_card_short) to money(p.shortfall)
            p.cycle?.payday != null -> words(R.string.area_card_to_payday) to money(p.freeNow)
            else -> words(R.string.area_card_to_month_end) to money(p.freeNow)
        }
    val today = (if (p.overspent) words(R.string.area_card_over) to money(-p.todayLeft) else words(R.string.area_card_today) to money(p.todayLeft)).takeIf { p.daysLeft > 0 }
    return AreaCardUi(name, words(R.string.area_card_money) to money(p.balance - inFund), rows = listOfNotNull(today, free, (words(R.string.area_card_fund) to money(inFund)).takeIf { inFund > 0 }))
}

/** Areas with no figures of their own: their card tells what this turn did there. */
internal val WORK_AREAS = setOf("travel", "shopping", "news", "research", "mail", "docs", "code", "habits", "archive", "browser")

private const val NAMES = 3

/** The work behind the answer: what was read, which files, how many messages and what stayed undone. */
internal fun workCard(
    name: String,
    area: String,
    work: TurnWork,
    words: (Int) -> String,
): AreaCardUi {
    fun some(list: List<String>) = list.take(NAMES).joinToString(", ") + if (list.size > NAMES) " +${list.size - NAMES}" else ""
    val rows =
        listOfNotNull(
            (words(R.string.work_card_sites) to some(work.sites)).takeIf { work.sites.isNotEmpty() && area !in setOf("mail", "habits", "archive") },
            (words(R.string.work_card_files) to some(work.files)).takeIf { work.files.isNotEmpty() && area in setOf("docs", "code", "archive") },
            (words(R.string.work_card_messages) to "${work.messages}").takeIf { work.messages > 0 && area == "mail" },
            (words(R.string.work_card_unfinished) to "${work.unfinished}").takeIf { work.unfinished > 0 },
        )
    val say =
        when (area) {
            "habits" -> R.string.work_card_habits
            "archive" -> R.string.work_card_archive
            else -> R.string.work_card_ledger
        }
    return AreaCardUi(name, say = words(say), rows = rows)
}

/** The card of [area] as its records stand now; an old reply therefore shows today's state, and says so. */
@Composable
internal fun AreaChatCard(
    app: ClaventApp,
    area: String,
    work: TurnWork,
    onNavigate: (Destination) -> Unit,
) {
    val context = LocalContext.current
    AreaCardView(rememberAreaCard(app, area, work)) { openArea(context, area, onNavigate) }
}

@Composable
private fun rememberAreaCard(
    app: ClaventApp,
    area: String,
    work: TurnWork,
): AreaCardUi? {
    val res = LocalContext.current.resources
    val name = areaName(area)
    val hidden by app.mainMoneyPrefs.hideAmounts.collectAsState()
    val nothing = stringResource(R.string.areas_nothing)
    return when (area) {
        "budget" -> {
            val resumed = rememberResumeCount()
            val balance = app.budgetDesk.version.collectAsState()
            val card by produceState<AreaCardUi?>(null, resumed, hidden, balance.value) {
                val view = withContext(Dispatchers.IO) { runCatching { app.money.book.view(LocalDate.now()) }.getOrNull() }
                value = budgetCard(name, view?.pool, view?.inFund ?: 0, hidden, res::getString)
            }
            card
        }
        "invest" -> {
            val portfolio by rememberPortfolio(app)
            portfolio?.let { p ->
                if (p.classes.isEmpty()) {
                    AreaCardUi(name, say = stringResource(R.string.areas_invest_none))
                } else {
                    val total = if (hidden) MainMoneyLabels.MASK else InvestFormat.tl(p.totalTry)
                    AreaCardUi(name, stringResource(R.string.area_card_worth) to total)
                }
            }
        }
        "futures" -> AreaCardUi(name, say = rememberAreaLines(app, true)[area] ?: stringResource(R.string.areas_futures_off))
        "calendar" -> AreaCardUi(name, say = stringResource(R.string.area_card_calendar))
        in WORK_AREAS -> workCard(name, area, work, res::getString)
        "miniapps" -> AreaCardUi(name, say = stringResource(R.string.area_card_miniapps))
        else -> AreaCardUi(name, say = rememberAreaLines(app, true)[area] ?: nothing)
    }
}

@Composable
internal fun AreaCardView(
    ui: AreaCardUi?,
    onOpen: () -> Unit,
) {
    if (ui == null) return
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.sm).clip(Radius.lg).background(c.bgLayer2)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.areas_open), onClick = onOpen).padding(Space.lg).testTag("area-chat-card"),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(ui.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = c.accentText)
            Icon(CpIcons.ChevronRight, null, Modifier.size(20.dp), tint = c.labelSecondary)
        }
        ui.big?.let { (what, figure) ->
            Column {
                Text(what, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
                Text(figure, style = MaterialTheme.typography.headlineMedium, color = c.labelPrimary)
            }
        }
        ui.say?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary) }
        ui.rows.forEach { (what, figure) ->
            HorizontalDivider(color = c.border)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                Text(what, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
                Text(figure, style = MaterialTheme.typography.titleSmall, color = c.labelPrimary)
            }
        }
        if (ui.big != null) Text(stringResource(R.string.area_card_now), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
    }
}
