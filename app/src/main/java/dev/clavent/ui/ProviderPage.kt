package dev.clavent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.tools.media.MediaEnd
import dev.clavent.tools.media.MediaProviderHealth
import dev.clavent.ui.settings.compactCount
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space

/** How a service stands, in the order the page would rather say it. */
internal enum class ProviderStand { BUSY, ACCOUNT, NO_KEY, CONNECTED, OPEN }

/** Everything a service's page says; the host resolves every line from real settings. */
internal data class ProviderPageUi(
    val name: String,
    val stand: ProviderStand,
    /** The DeepSeek account signs in instead of taking a key. */
    val isAccount: Boolean,
    val maskedKey: String?,
    val canTest: Boolean,
    /** What the last test or fetch said, as long as the page is open. */
    val lastLine: String?,
    val models: List<String>,
    val canFetch: Boolean,
    val requestsUsed: Long,
    val requestsLimit: Long,
    val tokensUsed: Long,
    val tokensLimit: Long,
    val limitOpen: Boolean,
    val usages: List<ProviderUsageUi>,
    val canDelete: Boolean,
    /** The picture and video addresses the agent learned for this service (ADR-0114). */
    val learned: List<MediaEnd> = emptyList(),
)

/** One place a service answers: the main role, another role, a backup or another kind of work. */
internal data class ProviderUsageUi(
    val label: String,
    val target: PickerTarget,
)

internal data class ProviderPageActs(
    val onBack: () -> Unit = {},
    val onKey: () -> Unit = {},
    val onTest: () -> Unit = {},
    val onFetch: () -> Unit = {},
    val onLimit: () -> Unit = {},
    val onUsage: (PickerTarget) -> Unit = {},
    /** Opens what one model can do; null for the account, which has a single model of its own. */
    val onModel: ((String) -> Unit)? = null,
    val onDelete: () -> Unit = {},
    val onForget: (MediaEnd) -> Unit = {},
)

/** One service: whether it works, where it is used, its key, its models and what it may use a day. */
@Composable
internal fun ProviderPage(
    ui: ProviderPageUi,
    acts: ProviderPageActs,
    limitEditor: @Composable () -> Unit = {},
    account: @Composable () -> Unit = {},
) {
    var deleting by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        CpTopBar(ui.name, leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.provider_detail_back), acts.onBack) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Space.xxl)) {
            MoneyHeadline(
                stringResource(
                    when (ui.stand) {
                        ProviderStand.BUSY -> R.string.provider_say_busy
                        ProviderStand.ACCOUNT -> R.string.provider_say_account
                        ProviderStand.NO_KEY -> R.string.provider_say_no_key
                        ProviderStand.CONNECTED -> R.string.provider_say_connected
                        ProviderStand.OPEN -> R.string.provider_say_open
                    },
                ),
            )
            if (ui.isAccount) account() else TheKey(ui, acts)
            if (ui.usages.isNotEmpty()) {
                MoneySection(stringResource(R.string.provider_detail_usage_section)) {
                    ui.usages.forEachIndexed { i, u ->
                        MoneyLine(u.label, action = stringResource(R.string.model_services_change), onAction = { acts.onUsage(u.target) }, last = i == ui.usages.lastIndex)
                    }
                }
            }
            if (!ui.isAccount) DailyLimit(ui, acts, limitEditor)
            Models(ui, acts)
            if (ui.learned.isNotEmpty()) Learned(ui.learned, acts.onForget)
            if (ui.canDelete) MoneyGo(stringResource(R.string.dsh_delete_provider), Modifier.padding(top = Space.xl), Cp.colors.error) { deleting = true }
        }
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.provider_delete_ask, ui.name)) },
            text = { Text(stringResource(R.string.provider_detail_delete_note)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    acts.onDelete()
                }) { Text(stringResource(R.string.dsh_delete_provider)) }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.dialog_cancel)) } },
        )
    }
}

@Composable
private fun TheKey(
    ui: ProviderPageUi,
    acts: ProviderPageActs,
) {
    val busy = ui.stand == ProviderStand.BUSY
    MoneyLine(
        stringResource(R.string.provider_detail_key_section),
        ui.maskedKey ?: stringResource(if (ui.stand == ProviderStand.NO_KEY) R.string.dsh_no_key else R.string.model_services_key_not_required),
        action = stringResource(if (ui.maskedKey == null) R.string.dsh_add_key else R.string.model_services_change).takeUnless { busy },
        onAction = acts.onKey,
        last = true,
    )
    if (ui.canTest && !busy) CpButton(stringResource(R.string.model_test), acts.onTest, primary = false)
    ui.lastLine?.let { MoneyNote(it) }
}

@Composable
private fun DailyLimit(
    ui: ProviderPageUi,
    acts: ProviderPageActs,
    editor: @Composable () -> Unit,
) {
    val limited = ui.requestsLimit > 0L || ui.tokensLimit > 0L
    MoneySection(stringResource(R.string.provider_limit)) {
        MoneyText(stringResource(if (limited) R.string.provider_limit_set else R.string.provider_limit_none))
        if (ui.requestsLimit > 0L) Used(R.plurals.budget_requests_used, ui.requestsUsed, ui.requestsLimit)
        if (ui.tokensLimit > 0L) Used(R.plurals.budget_tokens_used, ui.tokensUsed, ui.tokensLimit)
        MoneyGo(
            stringResource(
                when {
                    ui.limitOpen -> R.string.model_services_done
                    limited -> R.string.provider_limit_change
                    else -> R.string.provider_limit_add
                },
            ),
            Modifier,
            onClick = acts.onLimit,
        )
        if (ui.limitOpen) editor()
    }
}

/** What is gone of a daily limit: the words, and the same as a line. */
@Composable
private fun Used(
    words: Int,
    used: Long,
    limit: Long,
) {
    val c = Cp.colors
    val percent = usagePercent(used, limit)
    val color = if (percent >= PERCENT_WARN) c.warn else c.accent
    Row(Modifier.fillMaxWidth().padding(top = Space.md), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(pluralStringResource(words, if (limit == 1L) 1 else 2, compactCount(used), compactCount(limit)), style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
        Text(stringResource(R.string.provider_detail_percent, percent), style = MaterialTheme.typography.bodyMedium, color = if (percent >= PERCENT_WARN) c.warn else c.labelTertiary)
    }
    Row(
        Modifier.fillMaxWidth().height(12.dp).drawBehind {
            val y = center.y
            val r = 3.dp.toPx()
            drawLine(c.borderStrong, Offset(r, y), Offset(size.width - r, y), 2.dp.toPx(), StrokeCap.Round)
            if (used > 0) drawLine(color, Offset(r, y), Offset(r + (size.width - 2 * r) * (percent / 100f).coerceIn(0f, 1f), y), 6.dp.toPx(), StrokeCap.Round)
        },
    ) {}
}

@Composable
private fun Models(
    ui: ProviderPageUi,
    acts: ProviderPageActs,
) {
    var all by remember(ui.name, ui.models) { mutableStateOf(false) }
    MoneySection(pluralStringResource(R.plurals.model_services_models_count, ui.models.size, ui.models.size)) {
        (if (all) ui.models else ui.models.take(MODELS_FIRST)).forEach {
            if (acts.onModel == null) MoneyText(it, Modifier.padding(vertical = Space.xs)) else MoneyLine(it, onClick = { acts.onModel.invoke(it) })
        }
        if (!all && ui.models.size > MODELS_FIRST) MoneyGo(stringResource(R.string.provider_detail_show_all), Modifier) { all = true }
        if (ui.canFetch && ui.stand != ProviderStand.BUSY) MoneyGo(stringResource(R.string.provider_detail_refresh_models), Modifier, onClick = acts.onFetch)
    }
}

/** Where the agent found out this service makes pictures and videos; taking one away brings the built-in one back. */
@Composable
private fun Learned(
    ends: List<MediaEnd>,
    onForget: (MediaEnd) -> Unit,
) = MoneySection(stringResource(R.string.provider_learned_title)) {
    ends.forEachIndexed { i, end ->
        val kind = stringResource(if (end.kind == MediaProviderHealth.KIND_VIDEO) R.string.capability_video_title else R.string.capability_image_title)
        val state = stringResource(if (end.provenAt == null) R.string.provider_learned_trying else R.string.provider_learned_works)
        MoneyLine(
            kind,
            end.models.joinToString(", ") + "\n" + state,
            action = stringResource(R.string.dsh_backup_remove),
            onAction = { onForget(end) },
            last = i == ends.lastIndex,
        )
    }
    MoneyNote(stringResource(R.string.provider_learned_note))
}

private const val MODELS_FIRST = 6
private const val PERCENT_WARN = 80
