package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.policy.ApprovalGrantsStore
import dev.clavent.policy.GrantRecord
import dev.clavent.policy.GrantSpan
import dev.clavent.policy.MiniGrant
import dev.clavent.ui.toolName

/** Milliseconds in a minute, for a grant's remaining time on the list row. */
private const val GRANT_MINUTE_MS = 60_000L

/**
 * ADR-0064 §8 (Ayarlar → Onay): every active scoped grant with a one-tap revoke; "always" grants stay
 * here until revoked, hour grants until they expire. TASK grants appear only while their turn runs.
 */
@Composable
fun approvalGrantsPage(
    app: ClaventApp,
    resumed: Int,
) {
    val context = LocalContext.current
    val store = remember { ApprovalGrantsStore.shared(context) }
    val actives by store.actives.collectAsState()
    val miniActives by store.miniActives.collectAsState()
    LaunchedEffect(resumed) { store.refresh() }
    val count = actives.size + miniActives.size
    Column {
        MoneyHeadline(if (count == 0) stringResource(R.string.grants_none) else pluralStringResource(R.plurals.rights_grants, count, count))
        if (count > 0) grantsCards(store, actives)
        PlainSection(stringResource(R.string.ask_short)) { QuietWindowCard(app) }
    }
}

@Composable
private fun grantsCards(
    store: ApprovalGrantsStore,
    actives: List<GrantRecord>,
) {
    val miniActives by store.miniActives.collectAsState()
    Column {
        actives.forEach { rec -> GrantCard(rec) { store.revoke(rec.id) } }
        miniActives.forEach { rec -> MiniGrantCard(rec) { store.revokeMini(rec.appId, rec.tool) } }
        MoneyGo(stringResource(R.string.grants_revoke_all), Modifier) { store.revokeAll() }
    }
}

@Composable
internal fun GrantCard(
    rec: GrantRecord,
    onRevoke: () -> Unit,
) {
    MoneyLine(
        grantLine(rec),
        listOf(stringResource(spanRes(rec.span)), grantSubLine(rec)).joinToString(" · "),
        action = stringResource(R.string.grants_revoke),
        onAction = onRevoke,
    )
}

@Composable
internal fun MiniGrantCard(
    rec: MiniGrant,
    onRevoke: () -> Unit,
) {
    MoneyLine(
        "${toolName(rec.tool)} · ${rec.appId}",
        stringResource(R.string.grants_never),
        action = stringResource(R.string.grants_revoke),
        onAction = onRevoke,
    )
}

private fun spanRes(span: GrantSpan): Int =
    when (span) {
        GrantSpan.TASK -> R.string.grant_scope_task
        GrantSpan.HOUR -> R.string.grant_scope_hour
        GrantSpan.ALWAYS -> R.string.grant_scope_always
        GrantSpan.ONCE -> R.string.grant_scope_once
    }

@Composable
internal fun grantLine(rec: GrantRecord): String {
    val parts = mutableListOf(toolName(rec.tool))
    (rec.pkgLabel ?: rec.pkg).takeIf { it.isNotBlank() }?.let { parts += it }
    val target = listOfNotNull(rec.targetLabel, rec.targetMasked?.let { "($it)" }).joinToString(" ")
    if (target.isNotBlank()) parts += target
    return parts.joinToString(" · ")
}

@Composable
internal fun grantSubLine(rec: GrantRecord): String {
    val left = rec.expiresAt?.let { ((it - System.currentTimeMillis()) / GRANT_MINUTE_MS).coerceAtLeast(1L) }
    val rest =
        if (left == null) {
            stringResource(R.string.grants_never)
        } else {
            stringResource(R.string.grants_remaining_min, left.toInt())
        }
    val origin = rec.origin.takeIf { it.isNotBlank() }?.let { stringResource(R.string.grants_origin, it) }
    return listOfNotNull(rest, origin).joinToString(" · ")
}
