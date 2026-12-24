package dev.clavent.ui.settings

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.notify.NotificationChannels
import dev.clavent.notify.NotifyKind
import dev.clavent.ui.theme.searchAnchor

internal const val DEFAULT_FROM = "22:00"
internal const val DEFAULT_TO = "08:00"

/**
 * Bütün bildirimler (spec 2026-11-28-notify-kinds-design): what the helper reports on its own, every kind with its system
 * state (a tap opens the channel's system page, where Android lets only the user change it), the status notification and
 * reading. [resumed] re-reads system state on return from a system page. When it keeps quiet stands on [TellPage].
 */
@Composable
fun NotificationsPage(
    app: ClaventApp,
    resumed: Int,
) {
    val ctx = LocalContext.current
    val on = remember(resumed) { NotificationChannels.kinds.associate { it.id to NotificationChannels.isOn(ctx, it) } }
    Column {
        OwnNewsBlock(app)
        PlainSection(stringResource(R.string.notify_channels), stringResource(R.string.notify_system_note)) {
            KindsFold(R.string.notify_group_task, NotificationChannels.kinds.filter { it.task }, on)
            KindsFold(R.string.notify_group_other, NotificationChannels.kinds.filterNot { it.task }, on, last = true)
        }
        StatusDashBlock(app.dashPrefs)
        ReadingBlock(resumed)
    }
}

/** What the helper tells without being asked. */
@Composable
private fun OwnNewsBlock(app: ClaventApp) {
    val notify by app.settings.suggestionNotifications.collectAsState()
    val investAlerts by app.settings.investAlerts.collectAsState()
    val night by app.settings.nightShift.collectAsState()
    PlainSection(stringResource(R.string.talk_own_news)) {
        PlainSwitch(stringResource(R.string.settings_sugg_notify), stringResource(R.string.settings_sugg_notify_desc), notify) {
            app.settings.setSuggestionNotifications(it)
        }
        PlainSwitch(stringResource(R.string.invest_alerts), stringResource(R.string.invest_alerts_desc), investAlerts) {
            app.settings.setInvestAlerts(it)
        }
        PlainSwitch(stringResource(R.string.night_setting), stringResource(R.string.night_setting_hint), night) {
            app.settings.setNightShift(it)
        }
        WrittenDigestBlock(app)
        PlainAsk(
            stringResource(R.string.settings_sugg_reset),
            stringResource(R.string.settings_sugg_reset_desc),
            stringResource(R.string.talk_reset),
            detail = stringResource(R.string.talk_learned_detail),
            last = true,
            onConfirm = app.suggestions::resetLearning,
        )
    }
}

/** One group of kinds, folded: the ones the user has switched off are named without opening it. */
@Composable
internal fun KindsFold(
    title: Int,
    kinds: List<NotifyKind>,
    on: Map<String, Boolean>,
    last: Boolean = false,
) {
    val ctx = LocalContext.current
    val off = kinds.filter { on[it.id] != true }.map { stringResource(it.name) }
    Column(Modifier.searchAnchor(stringResource(title))) {
        DiagFold(
            stringResource(title),
            if (off.isEmpty()) stringResource(R.string.talk_kinds_on) else stringResource(R.string.talk_kinds_off, off.joinToString()),
            last,
        ) {
            kinds.forEachIndexed { i, k -> KindRow(k, on[k.id] == true, i == kinds.lastIndex) { openChannel(ctx, k.id) } }
        }
    }
}

/** Gece tasarımı B: which lines the one status notification shows, and hiding amounts while locked. */
@Composable
private fun StatusDashBlock(store: dev.clavent.keepalive.DashPrefsStore) {
    val version by store.changes.collectAsState()
    val p = remember(version) { store.get() }
    val lines =
        listOf(
            Triple(R.string.dash_show_match, p.match, dev.clavent.keepalive.DashPrefsStore.MATCH),
            Triple(R.string.dash_show_health, p.health, dev.clavent.keepalive.DashPrefsStore.HEALTH),
            Triple(R.string.dash_show_spend, p.spend, dev.clavent.keepalive.DashPrefsStore.SPEND),
            Triple(R.string.dash_show_money, p.money, dev.clavent.keepalive.DashPrefsStore.MONEY),
            Triple(R.string.dash_show_futures, p.futures, dev.clavent.keepalive.DashPrefsStore.FUTURES),
        )
    PlainFold(stringResource(R.string.dash_settings_title), stringResource(R.string.dash_settings_hint)) {
        lines.forEach { (title, on, key) -> PlainSwitch(stringResource(title), null, on) { store.set(key, it) } }
        PlainSwitch(stringResource(R.string.dash_hide_locked), stringResource(R.string.dash_hide_locked_hint), p.hideLocked, last = true) {
            store.set(dev.clavent.keepalive.DashPrefsStore.HIDE_LOCKED, it)
        }
    }
}

/**
 * Okuma: whether the app may read incoming notifications at all (the listener permission, also on the Phone control
 * page). Only Android can change it, so the line shows the state and opens the system page. The text read there is
 * untrusted content and never starts an action on its own.
 */
@Composable
private fun ReadingBlock(resumed: Int) {
    val ctx = LocalContext.current
    val granted =
        remember(resumed) {
            androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
        }
    PlainLine(
        stringResource(R.string.notify_read_title),
        stringResource(R.string.notify_read_desc),
        stringResource(if (granted) R.string.notify_on else R.string.notify_off),
        last = true,
    ) { runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } }
}

internal fun openNotificationSettings(ctx: Context) {
    runCatching {
        ctx.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName),
        )
    }
}

private fun openChannel(
    ctx: Context,
    id: String,
) {
    // The channel may not exist yet if ensure failed; the app page is the fallback.
    runCatching {
        NotificationChannels.ensure(ctx)
        ctx.startActivity(
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, id),
        )
    }.onFailure { openNotificationSettings(ctx) }
}
