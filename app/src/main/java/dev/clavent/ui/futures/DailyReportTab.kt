package dev.clavent.ui.futures

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.futures.DailyReport
import dev.clavent.futures.DayFinding
import dev.clavent.futures.DayFindingType
import dev.clavent.futures.DaySection
import dev.clavent.futures.HypothesisState
import dev.clavent.futures.Kind
import dev.clavent.futures.StrategyStepKind
import dev.clavent.futures.Weakening
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.Space
import java.util.Locale

@Composable
internal fun DailyReportTab(
    page: DailyReportPage,
    onAsk: (String) -> Unit,
) {
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val days = listOfNotNull(page.today) + page.finished
    val report = days.firstOrNull { it.day == picked } ?: page.finished.firstOrNull() ?: page.today
    LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        if (report == null) {
            item { ReportNote(stringResource(R.string.daily_empty), Modifier.padding(Space.md)) }
            return@LazyColumn
        }
        item {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.page, vertical = Space.xs),
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                days.forEach { d ->
                    CpChip(
                        if (d === page.today) stringResource(R.string.daily_today) else reportDay(d.date, "d MMM EEE"),
                        { picked = d.day },
                        active = d.day == report.day,
                    )
                }
            }
        }
        item {
            val state =
                when {
                    report === page.today -> stringResource(R.string.daily_running)
                    report.updatedAt > report.writtenAt ->
                        stringResource(R.string.daily_updated, reportMoment(report.updatedAt))
                    else -> stringResource(R.string.daily_final)
                }
            ReportNote(state, Modifier.padding(horizontal = Space.page))
        }
        reportItems(report)
        item {
            CpButton(
                stringResource(R.string.daily_ask),
                { onAsk(report.day) },
                Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.sm),
                primary = false,
            )
        }
    }
}

private fun LazyListScope.reportItems(report: DailyReport) {
    if (report.sections.isEmpty()) item { CardColumn { ReportNote(stringResource(R.string.daily_no_trades)) } }
    report.sections.forEach { section -> item(key = "section-${section.kind}") { SectionCard(section, report.demo) } }
    val (mistakes, needless) = report.findings.partition { it.type.mistake }
    item { Heading(R.string.daily_mistakes) }
    item { FindingsCard(mistakes, report.demo, R.string.daily_mistakes_none) }
    item { Heading(R.string.daily_needless) }
    item { FindingsCard(needless, report.demo, R.string.daily_needless_none) }
    item { Heading(R.string.daily_weakening) }
    item { WeakeningCard(report.weakening, report.demo) }
    item { Heading(R.string.daily_missed) }
    item { MissedCard(report.missed, report.undecided) }
    item { Heading(R.string.daily_claim) }
    report.check?.let { check -> item { CheckCard(check, report.demo) } }
    // An open check already shows the claim that goes on, with how far it is.
    if (report.check?.state != HypothesisState.OPEN) item { ClaimCard(report.hypothesis, report.demo) }
    item {
        ReportNote(
            stringResource(R.string.daily_claim_note),
            Modifier.padding(horizontal = Space.page, vertical = Space.xs),
        )
    }
}

/** The shared header uppercases without a language; Turkish needs its dotted İ first. */
@Composable
private fun Heading(title: Int) = CockpitSection(stringResource(title).uppercase(Locale.getDefault()))

@Composable
private fun SectionCard(
    s: DaySection,
    demo: Boolean,
) = CardColumn {
    Text(
        stringResource(
            when {
                s.kind == Kind.REAL && demo -> R.string.daily_section_demo
                s.kind == Kind.REAL -> R.string.daily_section_real
                s.kind == Kind.EXPERIMENT -> R.string.daily_section_experiment
                else -> R.string.daily_section_paper
            },
        ),
        style = MaterialTheme.typography.titleSmall,
        color = Cp.colors.labelPrimary,
    )
    val net = s.net
    if (net != null) {
        Text(reportUsdt(net), style = MaterialTheme.typography.headlineSmall, color = reportSign(net))
        val mean = s.avgR?.let { fmtR(it) } ?: stringResource(R.string.daily_unknown)
        ReportBody(stringResource(R.string.daily_results, s.closed, s.wins, s.losses, mean))
    } else {
        ReportBody(stringResource(R.string.daily_no_result))
    }
    ReportNote(stringResource(R.string.daily_activity, s.opened, s.openAtEnd))
    if (s.unknown > 0) ReportNote(stringResource(R.string.daily_unconfirmed, s.unknown), color = Cp.colors.warn)
    if (s.openWithPartial > 0) ReportNote(stringResource(R.string.daily_partial, s.openWithPartial))
    if (s.refused > 0) ReportNote(stringResource(R.string.daily_refused, s.refused, reportUsdt(s.refusedNet ?: 0.0)))
    if (s.closed > 0) CostLines(s)
}

/** Every cost says where it comes from; a missing record is named, never shown as zero. */
@Composable
private fun CostLines(s: DaySection) {
    val c = s.costs
    val none = stringResource(R.string.daily_no_record)
    if (s.kind == Kind.REAL) {
        ReportLine(stringResource(R.string.daily_commission), c.commission?.let { reportUsdt(it) } ?: none)
        c.commissionEstimated?.let { ReportLine(stringResource(R.string.daily_commission_estimated), reportUsdt(it)) }
        ReportLine(stringResource(R.string.daily_funding), c.funding?.let { reportUsdt(it) } ?: none)
        Missing(R.string.daily_commission_missing, c.commissionMissing)
        Missing(R.string.daily_funding_missing, c.fundingMissing)
    } else {
        ReportLine(stringResource(R.string.daily_paper_fees), c.commissionEstimated?.let { reportUsdt(it) } ?: none)
        c.fundingEstimated?.let { ReportLine(stringResource(R.string.daily_paper_funding), reportUsdt(it)) }
        Missing(R.string.daily_paper_fees_missing, c.commissionMissing)
        Missing(R.string.daily_paper_funding_missing, c.fundingMissing)
    }
    ReportNote(stringResource(R.string.daily_costs_inside))
}

/** How many trades have no record of a cost, said only when some have none. */
@Composable
private fun Missing(
    text: Int,
    count: Int,
) {
    if (count > 0) ReportNote(stringResource(text, count), color = Cp.colors.warn)
}

@Composable
private fun FindingsCard(
    rows: List<DayFinding>,
    demo: Boolean,
    none: Int,
) = CardColumn {
    if (rows.isEmpty()) ReportNote(stringResource(none))
    rows.forEach { row ->
        Column {
            ReportLine(
                stringResource(findingRes(row.type)),
                row.net?.let { reportUsdt(it) }.orEmpty(),
                row.net?.let { reportSign(it) },
            )
            val kind = reportKind(row.kind, demo)
            val detail =
                if (row.type == DayFindingType.LOSS_LIMIT) {
                    kind
                } else {
                    stringResource(R.string.daily_finding_detail, kind, row.count, row.symbols.joinToString(", "))
                }
            ReportNote(detail)
        }
    }
}

private fun findingRes(type: DayFindingType): Int =
    when (type) {
        DayFindingType.LOSS_OVER_PLAN -> R.string.daily_find_loss_over_plan
        DayFindingType.WORSE_ENTRY -> R.string.daily_find_worse_entry
        DayFindingType.STOP_UNVERIFIED -> R.string.daily_find_stop_unverified
        DayFindingType.PLAN_STEP_REFUSED -> R.string.daily_find_plan_refused
        DayFindingType.ORDER_FAILED -> R.string.daily_find_order_failed
        DayFindingType.LOSS_LIMIT -> R.string.daily_find_loss_limit
        DayFindingType.QUICK_REENTRY -> R.string.daily_find_reentry
        DayFindingType.COSTS_ATE_GAIN -> R.string.daily_find_costs
        DayFindingType.WARNED_LOSS -> R.string.daily_find_warned
    }

@Composable
private fun WeakeningCard(
    rows: List<Weakening>,
    demo: Boolean,
) = CardColumn {
    if (rows.isEmpty()) ReportNote(stringResource(R.string.daily_weakening_none))
    rows.forEach { row ->
        val kind = row.kind
        Column {
            ReportBody(if (kind == null) row.name else humanSetup(row.name))
            ReportNote(if (kind == null) stringResource(R.string.daily_weak_strategy) else reportKind(kind, demo))
            val earlier = row.earlierR
            val recent = row.recentR
            if (earlier != null && recent != null) {
                ReportNote(
                    stringResource(R.string.daily_weak_change, fmtR(earlier), fmtR(recent)),
                    color = Cp.colors.warn,
                )
            }
            row.step?.let { step ->
                val res =
                    if (step == StrategyStepKind.WEAKENED) R.string.daily_weak_back else R.string.daily_weak_retired
                ReportNote(stringResource(res), color = Cp.colors.warn)
            }
        }
    }
}
