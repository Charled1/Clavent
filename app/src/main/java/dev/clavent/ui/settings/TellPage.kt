package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.NotificationManagerCompat
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyText
import dev.clavent.notify.NotificationChannels
import dev.clavent.proactive.R as PR
import dev.clavent.signal.Share
import dev.clavent.ui.theme.LocalSettingsFocus
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.searchAnchor

/** What the "Ne zaman haber veririm" page says. */
internal class TellUi(
    /** The phone lets the app's notifications through. */
    val allowed: Boolean,
    /** The helper speaks up on its own. */
    val watching: Boolean,
    val quiet: QuietNight,
    val bubble: BubbleStand,
    /** The areas it looks at, by name. */
    val areas: List<String>,
    /** The kinds of news the user has switched off, by name. */
    val off: List<String>,
)

internal class TellActs(
    val system: () -> Unit = {},
    val watch: () -> Unit = {},
    val bubble: (Boolean) -> Unit = {},
    val page: (SettingsPage) -> Unit = {},
)

private enum class TellWord { QUIET, BUBBLE }

/** Ne zaman haber veririm (maketler-13): notifications, the helper's own words, the quiet hours and the bubble in one sentence. */
@Composable
internal fun TellPage(
    app: ClaventApp,
    resumed: Int,
) {
    val context = LocalContext.current
    val nav = LocalSettingsNav.current
    val nights = rememberQuietNight(resumed)
    val watching by app.settings.proactiveEnabled.collectAsState()
    val shares by app.settings.mindShares.collectAsState()
    var consent by remember { mutableStateOf(false) }
    var bubble by remember(resumed) { mutableStateOf(bubbleStand(app.bubble.enabled, app.bubble.canShow())) }
    LaunchedEffect(resumed) { app.bubble.sync() }
    val allowed = remember(resumed) { NotificationManagerCompat.from(context).areNotificationsEnabled() }
    val off = remember(resumed) { NotificationChannels.kinds.filterNot { NotificationChannels.isOn(context, it) } }
    if (consent) ProactiveConsentSheet(app, true) { consent = false }
    TellView(
        TellUi(
            allowed,
            watching,
            nights.value,
            bubble,
            shares.filterValues { it != Share.OFF }.keys.sorted().map { stringResource(areaLabel(it)) },
            off.map { stringResource(it.name) },
        ),
        TellActs(
            system = { openNotificationSettings(context) },
            watch = { if (watching) app.settings.setProactiveEnabled(false) else consent = true },
            bubble = { bubble = showBubble(app, context, it) },
            page = { nav.open(it) },
        ),
    ) { QuietHoursChoice(nights) }
}

/** [hours]: the choice of the quiet hours, shown in the sheet its words open. */
@Composable
internal fun TellView(
    ui: TellUi,
    acts: TellActs,
    hours: @Composable () -> Unit,
) {
    val quietWords = listOf(stringResource(R.string.quiet_hours), stringResource(R.string.notify_quiet_approvals))
    val sought = LocalSettingsFocus.current in quietWords
    var word by rememberSaveable { mutableStateOf(TellWord.QUIET.takeIf { sought }) }
    val locale = LocalConfiguration.current.locales[0]
    Column {
        PageSaid(
            listOf(
                if (ui.allowed) {
                    said(stringResource(R.string.talk_notify), stringResource(R.string.talk_word_notify), acts.system)
                } else {
                    said(stringResource(R.string.talk_notify_off), stringResource(R.string.talk_word_notify_off), acts.system)
                },
                watchSaid(ui.watching, acts.watch),
                quietSaid(ui.quiet) { word = TellWord.QUIET },
                bubbleSaid(ui.bubble) { word = TellWord.BUBBLE },
            ),
            Modifier.searchAnchor(stringResource(R.string.notify_all)).searchAnchor(stringResource(PR.string.proactive_enabled))
                .searchAnchor(stringResource(R.string.bubble_label)),
        )
        PlainDoor(
            stringResource(SettingsPage.PROACTIVE.title),
            when {
                !ui.watching -> stringResource(R.string.tell_not_watching)
                ui.areas.isEmpty() -> stringResource(R.string.tell_no_area)
                else -> ui.areas.joinToString(", ").lowercase(locale).replaceFirstChar { it.titlecase(locale) }
            },
        ) { acts.page(SettingsPage.PROACTIVE) }
        PlainDoor(
            stringResource(SettingsPage.NOTIFICATIONS.title),
            if (ui.off.isEmpty()) stringResource(R.string.talk_kinds_on) else stringResource(R.string.talk_kinds_off, ui.off.joinToString()),
            last = true,
        ) { acts.page(SettingsPage.NOTIFICATIONS) }
    }
    val close = { word = null }
    when (word) {
        TellWord.QUIET -> AskSheet(stringResource(R.string.tell_ask_quiet), close) { hours() }
        TellWord.BUBBLE ->
            AskSheet(stringResource(R.string.tell_ask_bubble), close) {
                BubbleWays(ui.bubble) {
                    close()
                    acts.bubble(it)
                }
            }
        null -> Unit
    }
}

/** Whether the bubble floats, what a touch of it does, and the other ways to the helper. */
@Composable
internal fun BubbleWays(
    stand: BubbleStand,
    onPick: (Boolean) -> Unit,
) = Column {
    AskChoice(
        stringResource(R.string.tell_bubble_on),
        stringResource(if (stand == BubbleStand.NEEDS_LEAVE) R.string.bubble_need_permission else R.string.talk_bubble_what),
        stand != BubbleStand.HIDDEN,
    ) { onPick(true) }
    AskChoice(stringResource(R.string.tell_bubble_off), null, stand == BubbleStand.HIDDEN, last = true) { onPick(false) }
    MoneyText(stringResource(R.string.tell_bubble_touches), Modifier.padding(top = Space.md))
    PlainFold(stringResource(R.string.entry_other_ways), last = true) {
        MoneyLine(stringResource(R.string.entry_tile_title), stringResource(R.string.entry_tile_hint))
        MoneyLine(stringResource(R.string.entry_text_title), stringResource(R.string.entry_text_hint), last = true)
    }
}
