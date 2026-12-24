package dev.clavent.ui

import dev.clavent.R
import dev.clavent.engine.FailoverReason
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/**
 * A recorded route key as the chain names it now: the main route's own label, else its backup
 * position, else the key itself (the chain has been re-picked since the switch was recorded).
 */
internal fun failoverRouteLabel(
    key: String,
    primaryKey: String,
    backupKeys: List<String>,
    primaryLabel: String,
    backupLabel: (Int) -> String,
): String =
    when {
        key == primaryKey -> primaryLabel
        else -> backupKeys.indexOf(key).takeIf { it >= 0 }?.let { backupLabel(it + 1) } ?: key
    }

/** The event's clock time ("14:02" in tr), in [locale]. */
internal fun failoverTimeLabel(
    atMillis: Long,
    locale: Locale,
): String = DateFormat.getTimeInstance(DateFormat.SHORT, locale).format(Date(atMillis))

/** The event's day label: [todayLabel] on [nowMillis]'s local day, else its short date in [locale]. */
internal fun failoverDayLabel(
    atMillis: Long,
    nowMillis: Long,
    locale: Locale,
    todayLabel: String,
): String =
    if (sameLocalDay(atMillis, nowMillis)) {
        todayLabel
    } else {
        DateFormat.getDateInstance(DateFormat.SHORT, locale).format(Date(atMillis))
    }

private fun sameLocalDay(
    a: Long,
    b: Long,
): Boolean =
    Instant.ofEpochMilli(a).atZone(ZoneId.systemDefault()).toLocalDate() ==
        Instant.ofEpochMilli(b).atZone(ZoneId.systemDefault()).toLocalDate()

/** The short reason word of a recorded switch (the chat's backup_reason_* strings, reused). */
internal fun failoverReasonRes(reason: FailoverReason): Int =
    when (reason) {
        FailoverReason.RATE_LIMIT -> R.string.backup_reason_rate_limit
        FailoverReason.OVERLOADED -> R.string.backup_reason_overloaded
        FailoverReason.TIMEOUT_BEFORE_OUTPUT -> R.string.backup_reason_timeout
        FailoverReason.AUTH -> R.string.backup_reason_auth
    }
