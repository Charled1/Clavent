package dev.clavent.ui

import android.content.res.Resources
import dev.clavent.R
import dev.clavent.ui.settings.compactCount

/** Which daily limit a budget row counts against: the token limit when set, else the request limit. */
internal enum class BudgetRowKind { TOKENS, REQUESTS }

/** How close a budget row is to its limit: fine below eighty percent, near from there, over at the limit. */
internal enum class BudgetTone { OK, WARN, ERROR }

/** One provider's daily budget: how much of it is used and how close that is. */
internal data class ProviderBudgetRowUi(
    val used: Long,
    val limit: Long,
    val kind: BudgetRowKind,
    val tone: BudgetTone,
)

/**
 * One provider's daily budget: the token limit when one is set, else the request
 * limit; null when the provider is unlimited. The tone warns from eighty percent and errors at the
 * limit, compared in whole units so the thresholds never depend on float rounding.
 */
internal fun dailyBudgetRow(
    tokenLimit: Long,
    requestLimit: Int,
    tokensUsed: Long,
    requestsUsed: Int,
): ProviderBudgetRowUi? {
    val (kind, used, limit) =
        when {
            tokenLimit > 0 -> Triple(BudgetRowKind.TOKENS, tokensUsed.coerceAtLeast(0), tokenLimit)
            requestLimit > 0 -> Triple(BudgetRowKind.REQUESTS, requestsUsed.toLong(), requestLimit.toLong())
            else -> return null
        }
    val tone =
        when {
            used >= limit -> BudgetTone.ERROR
            used * BUDGET_FULL_PARTS >= limit * BUDGET_WARN_PARTS -> BudgetTone.WARN
            else -> BudgetTone.OK
        }
    return ProviderBudgetRowUi(
        used = used,
        limit = limit,
        kind = kind,
        tone = tone,
    )
}

/** "bugün 182K / 500K token", with a word when it is close or over. */
internal fun budgetUsageText(
    res: Resources,
    row: ProviderBudgetRowUi,
): String {
    val words = if (row.kind == BudgetRowKind.TOKENS) R.plurals.budget_tokens_used else R.plurals.budget_requests_used
    val used = res.getQuantityString(words, if (row.limit == 1L) 1 else 2, compactCount(row.used), compactCount(row.limit))
    return res.getString(
        when (row.tone) {
            BudgetTone.OK -> R.string.provider_row_limit
            BudgetTone.WARN -> R.string.provider_row_near
            BudgetTone.ERROR -> R.string.provider_row_over
        },
        used,
    )
}

private const val BUDGET_FULL_PARTS = 5L
private const val BUDGET_WARN_PARTS = 4L
