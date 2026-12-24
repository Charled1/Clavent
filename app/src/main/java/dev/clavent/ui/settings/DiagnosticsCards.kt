package dev.clavent.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.diag.NanoProbe
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.launch

private const val NANO_LINES_SHOWN = 12
private const val HALF_TURN = 180f

/** How the engine stands, as the page opens: at work, asleep until it is needed, or given up after falling again and again. */
internal enum class EngineStand { WORKING, RESTING, GAVE_UP }

/** The page's conclusion: the engine in one sentence, its stops of the last minutes, and what can be done about it. */
@Composable
internal fun EngineSaid(
    stand: EngineStand,
    /** When it stopped and the short, secret-free reason; the oldest first. */
    crashes: List<Pair<String, String>>,
    giveUpAt: Int,
    auditFailures: Int,
    actions: @Composable () -> Unit,
) {
    MoneyHeadline(
        stringResource(
            when (stand) {
                EngineStand.WORKING -> R.string.diag_say_working
                EngineStand.RESTING -> R.string.diag_say_resting
                EngineStand.GAVE_UP -> R.string.diag_say_gave_up
            },
        ),
    )
    MoneyText(
        when {
            stand == EngineStand.GAVE_UP -> stringResource(R.string.diag_gave_up_text)
            crashes.isEmpty() -> stringResource(R.string.diag_no_recent_crash)
            else -> pluralStringResource(R.plurals.diag_fell, crashes.size, crashes.size, giveUpAt)
        },
    )
    if (auditFailures > 0) {
        Text(
            stringResource(R.string.diag_audit_failures, auditFailures),
            Modifier.padding(top = Space.md),
            style = MaterialTheme.typography.bodyMedium,
            color = Cp.colors.error,
        )
    }
    actions()
    if (crashes.isNotEmpty()) {
        MoneySection(stringResource(R.string.diag_crashes_title)) {
            crashes.forEachIndexed { i, (time, reason) -> MoneyLine(reason, time, last = i == crashes.lastIndex) }
        }
    }
}

/** One way to the phone and how it stands. */
internal class DiagLayer(
    val name: String,
    val status: String,
    val tone: DiagPillTone,
)

/** The ways to the phone: what is missing is said first and written in amber, what works stays quiet. */
@Composable
internal fun LayersSection(layers: List<DiagLayer>) {
    val c = Cp.colors
    val missing = layers.count { it.tone == DiagPillTone.WARN || it.tone == DiagPillTone.ERROR }
    MoneySection(
        stringResource(R.string.diag_layers),
        if (missing == 0) stringResource(R.string.diag_layers_fine) else pluralStringResource(R.plurals.diag_layers_missing, missing, missing),
    ) {
        layers.forEachIndexed { i, layer ->
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = Space.sm)) {
                Text(layer.name, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
                Text(
                    layer.status,
                    style = MaterialTheme.typography.bodySmall,
                    color =
                        when (layer.tone) {
                            DiagPillTone.WARN -> c.warn
                            DiagPillTone.ERROR -> c.error
                            DiagPillTone.SUCCESS, DiagPillTone.NEUTRAL -> c.labelTertiary
                        },
                )
            }
            if (i < layers.lastIndex) HorizontalDivider(color = c.border)
        }
    }
}

/** A part of the page that stays one line until it is asked for, and opens where it stands. */
@Composable
internal fun DiagFold(
    title: String,
    detail: String?,
    last: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Cp.colors
    var open by rememberSaveable(title) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth()
            .semantics {
                if (open) {
                    collapse {
                        open = false
                        true
                    }
                } else {
                    expand {
                        open = true
                        true
                    }
                }
            }.clickable(role = Role.Button) { open = !open }.heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = Space.sm)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
        }
        Icon(CpIcons.ChevronDown, null, Modifier.padding(start = Space.md).size(18.dp).rotate(if (open) HALF_TURN else 0f), tint = c.labelTertiary)
    }
    if (open) Column(Modifier.fillMaxWidth().padding(start = Space.lg, bottom = Space.md), content = content)
    if (!last) HorizontalDivider(color = c.border)
}

/** One log line: when and which part of the app, then what happened, in the log's monospace. */
@Composable
internal fun DiagLogLineView(line: DiagLine) {
    val c = Cp.colors
    val mono = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
    val tagColor = listOf(c.accentText, c.success, c.onWarnSoft, c.info)[diagTagColorIndex(line.tag)]
    Column(Modifier.fillMaxWidth().padding(vertical = Space.xs)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(line.time, style = mono, color = c.labelTertiary)
            Text(line.tag, style = mono, color = tagColor)
        }
        Text(line.message, style = mono, color = c.labelPrimary)
    }
}

/** On-device Gemini Nano (AICore) check, download and speed test. Runs only while this screen is open (AICore rule). */
@Composable
internal fun NanoPanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lines = remember { mutableStateListOf<String>() }
    var working by remember { mutableStateOf(false) }

    fun run(block: suspend () -> Unit) {
        if (working) return
        working = true
        scope.launch {
            try {
                block()
            } finally {
                working = false
            }
        }
    }

    DiagFold(stringResource(R.string.nano_title), stringResource(R.string.diag_nano_text), last = true) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
            DiagGo(stringResource(R.string.nano_check), enabled = !working) {
                run { lines += context.getString(R.string.diag_status_prefix) + NanoProbe.status() }
            }
            DiagGo(stringResource(R.string.nano_download), enabled = !working) {
                run { NanoProbe.download { lines += it } }
            }
            DiagGo(stringResource(R.string.nano_bench), enabled = !working) {
                run {
                    lines += context.getString(R.string.diag_speed_test)
                    NanoProbe.benchmark { lines += it }
                }
            }
        }
        if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (lines.isNotEmpty()) {
            SelectionContainer {
                val text = lines.takeLast(NANO_LINES_SHOWN).joinToString("\n")
                Text(text, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = Cp.colors.labelSecondary)
            }
        }
    }
}
