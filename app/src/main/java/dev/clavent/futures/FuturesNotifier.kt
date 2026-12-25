package dev.clavent.futures

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.notify.QuietHours
import dev.clavent.ui.futures.fmt2
import dev.clavent.ui.futures.ruleChangeName
import dev.clavent.ui.futures.ruleChangeReason
import dev.clavent.ui.futures.ruleChangeValues
import dev.clavent.ui.futures.strategyStepTitle
import dev.clavent.ui.futures.strategyStepWhy
import dev.clavent.ui.futures.worthANotice

class FuturesNotifier(
    private val context: Context,
    private val appVisible: () -> Boolean = { false },
) {
    fun proposal(proposal: Proposal) {
        if (!ProposalNotice.alerts(proposal, appVisible())) return
        post(proposal, context.getString(R.string.futures_notification_waiting, proposal.symbol))
        schedule(proposal)
    }

    /** Near the end, only while it still waits; [now] decides, since an alarm can run late. */
    fun remind(
        proposal: Proposal?,
        now: Long,
    ) {
        if (proposal == null) return
        if (!ProposalNotice.reminds(proposal, now)) return clear(proposal.id)
        post(proposal, context.getString(R.string.futures_notification_ending, proposal.symbol))
    }

    /** The proposal was approved, skipped or blocked: nothing left to answer. */
    fun clear(proposalId: String) {
        context.getSystemService(NotificationManager::class.java).cancel(proposalId.hashCode())
        context.getSystemService(AlarmManager::class.java)?.cancel(reminder(proposalId))
    }

    private fun post(
        proposal: Proposal,
        title: String,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(APPROVAL_CHANNEL, context.getString(R.string.futures_approval_channel), NotificationManager.IMPORTANCE_HIGH)
                .apply { enableVibration(true) },
        )
        val open =
            PendingIntent.getActivity(
                context,
                proposal.id.hashCode(),
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_TAB, dev.clavent.ui.nav.Destination.FUTURES.name)
                    .putExtra(MainActivity.EXTRA_PROPOSAL, proposal.id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val sizing = proposal.gate.sizing
        val text =
            context.getString(
                R.string.futures_notification_levels,
                context.getString(if (proposal.side == Side.LONG) R.string.futures_long else R.string.futures_short),
                fmt2(sizing?.risk ?: 0.0),
                fmt2(sizing?.netRr ?: 0.0),
            )
        manager.notify(
            proposal.id.hashCode(),
            NotificationCompat.Builder(context, APPROVAL_CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setWhen(proposal.expiresAt)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setTimeoutAfter((proposal.expiresAt - System.currentTimeMillis()).coerceAtLeast(1L))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    private fun schedule(proposal: Proposal) {
        context.getSystemService(AlarmManager::class.java)
            ?.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ProposalNotice.remindAt(proposal), reminder(proposal.id))
    }

    private fun reminder(proposalId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            proposalId.hashCode(),
            Intent(context, ProposalReminderReceiver::class.java).putExtra(ProposalReminderReceiver.EXTRA_PROPOSAL, proposalId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** A4: a stop-tighten or partial-close card for a real position waits on the futures screen. */
    fun stopAdvice(
        symbol: String,
        card: Card.StopAdvice,
    ) {
        val text =
            card.newStop?.let { context.getString(R.string.futures_notification_stop_card_tighten, fmt2(it)) }
                ?: context.getString(R.string.futures_notification_stop_card_partial, ((card.partialFraction ?: 0.0) * 100).toInt())
        notice(card.id.hashCode(), context.getString(R.string.futures_notification_stop_card_title, symbol), text, high = true)
    }

    /** ADR-0043: a close / take-profit / cancel card waits on the futures screen. */
    fun actionAdvice(
        symbol: String,
        card: Card.PositionAction,
    ) {
        notice(
            card.id.hashCode(),
            context.getString(R.string.futures_notification_action_card_title, symbol),
            context.getString(R.string.futures_notification_action_card_text),
            high = true,
        )
    }

    /** A3: the scan's analysis run failed; posted once per failure streak (see [Scanner]). */
    /** A price alert reached its level (PriceAlerts.kt); high importance, the user asked for it. */
    fun priceAlert(
        alert: PriceAlert,
        price: Double,
    ) {
        val plain = { v: Double -> java.math.BigDecimal.valueOf(v).stripTrailingZeros().toPlainString() }
        val text = context.getString(R.string.price_alert_text, plain(price)) + (alert.note?.let { "\n$it" } ?: "")
        notice(PRICE_ALERT_BASE + (alert.id.hashCode() and 0xFFFF), context.getString(R.string.price_alert_title, alert.symbol, plain(alert.level)), text, high = true)
    }

    fun scanFailed(reason: String) {
        notice(SCAN_FAILED_ID, context.getString(R.string.futures_notification_scan_failed_title), reason.ifBlank { context.getString(R.string.futures_notification_scan_failed_title) }, high = false)
    }

    /** ADR-0079: the agent changed a rule. What, why, and a way back without opening the app. */
    fun ruleChanged(change: RuleChange) {
        val title = listOfNotNull(ruleChangeName(context, change), ruleChangeValues(context, change)).joinToString(" ")
        val text = context.getString(R.string.rule_change_notice, ruleChangeReason(context, change).orEmpty()).trim()
        val undo =
            PendingIntent.getBroadcast(
                context,
                ruleNoticeId(change),
                Intent(context, RuleUndoReceiver::class.java).putExtra(RuleUndoReceiver.EXTRA_CHANGE, change.id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val action =
            NotificationCompat.Action.Builder(0, context.getString(R.string.futures_revert), undo)
                .setAuthenticationRequired(true)
                .build()
        ruleNotice(change, title, text) { addAction(action) }
    }

    /** The answer to a tap on "undo": the value that is back, or why it could not go back. */
    fun ruleUndone(
        change: RuleChange,
        outcome: AgentRules.Outcome,
    ) {
        if (outcome is AgentRules.Outcome.Refused) {
            ruleNotice(
                change,
                context.getString(R.string.rule_change_undo_late_title),
                context.getString(R.string.rule_change_undo_late),
            )
            return
        }
        val back = (outcome as AgentRules.Outcome.Done).change
        val values = ruleChangeValues(context, back)
        val text =
            if (values == null) {
                ruleChangeName(context, back)
            } else {
                context.getString(R.string.rule_change_back, ruleChangeName(context, back), values.substringAfter(" → "))
            }
        ruleNotice(change, context.getString(R.string.rule_change_undone_title), text) { setTimeoutAfter(UNDONE_NOTICE_MS) }
    }

    /** ADR-0080: one of the agent's strategies passed, was proven, weakened or was given up. Silent in quiet hours. */
    fun strategyStep(
        strategy: Strategy,
        step: StrategyStep,
    ) {
        if (!step.kind.worthANotice()) return
        val id = STRATEGY_BASE + (strategy.id.hashCode() and 0xFFFF)
        val quiet = QuietHours.active(context.getSharedPreferences(QuietHours.PREFS, Context.MODE_PRIVATE))
        val open =
            PendingIntent.getActivity(
                context,
                id,
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_TAB, dev.clavent.ui.nav.Destination.FUTURES.name)
                    .putExtra(MainActivity.EXTRA_STRATEGY, strategy.id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        rulesNotice(id, strategyStepTitle(context, strategy.name, step), strategyStepWhy(context, step), open) { setSilent(quiet) }
    }

    fun clearRuleChange(change: RuleChange) {
        context.getSystemService(NotificationManager::class.java).cancel(ruleNoticeId(change))
    }

    /** One notice per rule: a newer change to the same rule replaces the older one. */
    private fun ruleNoticeId(change: RuleChange): Int = RULE_CHANGE_BASE + ((change.ruleKey ?: change.key).hashCode() and 0xFFFF)

    private fun ruleNotice(
        change: RuleChange,
        title: String,
        text: String,
        extra: NotificationCompat.Builder.() -> Unit = {},
    ) {
        val id = ruleNoticeId(change)
        val open =
            PendingIntent.getActivity(
                context,
                id,
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_TAB, dev.clavent.ui.nav.Destination.FUTURES.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        rulesNotice(id, title, text, open, extra)
    }

    /** What the agent decided on its own, on a channel the user can turn down without losing order notices. */
    private fun rulesNotice(
        id: Int,
        title: String,
        text: String,
        open: PendingIntent,
        extra: NotificationCompat.Builder.() -> Unit,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                RULES_CHANNEL,
                context.getString(R.string.rule_changes_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        manager.notify(
            id,
            NotificationCompat.Builder(context, RULES_CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(open)
                .setAutoCancel(true)
                .apply(extra)
                .build(),
        )
    }

    private fun notice(
        id: Int,
        title: String,
        text: String,
        high: Boolean,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = if (high) APPROVAL_CHANNEL else CHANNEL
        manager.createNotificationChannel(
            if (high) {
                NotificationChannel(APPROVAL_CHANNEL, context.getString(R.string.futures_approval_channel), NotificationManager.IMPORTANCE_HIGH)
                    .apply { enableVibration(true) }
            } else {
                NotificationChannel(CHANNEL, context.getString(R.string.futures_channel), NotificationManager.IMPORTANCE_DEFAULT)
            },
        )
        val open =
            PendingIntent.getActivity(
                context,
                id,
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_TAB, dev.clavent.ui.nav.Destination.FUTURES.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        manager.notify(
            id,
            NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(if (high) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    fun opened(position: Position, message: String) {
        notice(
            position.id.hashCode(),
            message,
            context.getString(R.string.futures_opened_detail, position.entry.toString()),
            high = false,
        )
    }

    fun order(event: OrderEvent) {
        val (titleRes, textRes) =
            when (event) {
                OrderEvent.AutomaticEntryPending, is OrderEvent.OrderPlaced -> return
                is OrderEvent.EntryCancelled -> R.string.futures_notification_entry_cancelled_title to R.string.futures_notification_entry_cancelled_body
                is OrderEvent.StopFailed ->
                    R.string.futures_notification_stop_failed_title to R.string.futures_notification_stop_failed_body
                is OrderEvent.EmergencyStopped ->
                    R.string.futures_notification_emergency_title to R.string.futures_notification_emergency_body
                is OrderEvent.EmergencyFailed ->
                    R.string.futures_notification_emergency_failed_title to R.string.futures_notification_emergency_failed_body
            }
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.futures_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open =
            PendingIntent.getActivity(
                context,
                titleRes,
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_TAB, dev.clavent.ui.nav.Destination.FUTURES.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        manager.notify(
            titleRes,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(titleRes))
                .setContentText(context.getString(textRes))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    /** Binance rejected the active key; posted once per rejection streak and address (see [KeyHealth]). */
    fun keyRejected(alert: KeyAlert) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.futures_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val text = alert.noticeText(context)
        val open =
            PendingIntent.getActivity(
                context,
                KEY_ALERT_ID,
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_TAB, dev.clavent.ui.nav.Destination.FUTURES.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val notice =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(R.string.futures_key_alert_title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
        alert.ip?.let { ip ->
            val copy =
                PendingIntent.getBroadcast(
                    context,
                    KEY_ALERT_ID,
                    Intent(context, CopyIpReceiver::class.java).putExtra(CopyIpReceiver.EXTRA_IP, ip),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            notice.addAction(0, context.getString(R.string.futures_key_alert_copy), copy)
        }
        manager.notify(KEY_ALERT_ID, notice.build())
    }

    private companion object {
        private const val SCAN_FAILED_ID = 0x5CA4F
        const val KEY_ALERT_ID = 0x4B45
        const val CHANNEL = "futures"
        private const val PRICE_ALERT_BASE = 0x50000
        private const val RULE_CHANGE_BASE = 0x60000
        private const val STRATEGY_BASE = 0x70000
        private const val RULES_CHANNEL = "futures_rules"
        private const val UNDONE_NOTICE_MS = 8_000L
        const val APPROVAL_CHANNEL = "futures_approval"
    }
}
