package dev.clavent.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.proactive.HabitDrafts
import dev.clavent.proactive.Kinds
import dev.clavent.proactive.ProactiveCard
import dev.clavent.proactive.groupByDay
import dev.clavent.signal.Finding
import dev.clavent.ui.mind.MindActions
import dev.clavent.ui.mind.MindContent
import dev.clavent.ui.mind.MindLook
import dev.clavent.ui.mind.MindReason
import dev.clavent.ui.mind.MindUi
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.settings.LocalOpenSettingsPage
import dev.clavent.ui.settings.ProactiveConsentSheet
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline
import dev.clavent.ui.theme.panelFill
import java.time.LocalDate
import java.time.ZoneId
import dev.clavent.proactive.R as PR

private const val WAIT_MS = 48 * 3_600_000L
private const val WAITING = 4
private val NEWS = setOf(Kinds.MONTH_SAVING, Kinds.REAL_BALANCE)

private enum class ProactiveStep { MAIN, REASON, HISTORY }

/** Proaktif (ADR-0100): the page itself, the reason behind its suggestion and the history of its cards. */
@Composable
fun ProactiveScreen(
    app: ClaventApp,
    onNavigate: (Destination) -> Unit,
    onOpenSettings: () -> Unit,
    onBack: (() -> Unit)? = null,
    onOpenDrafts: () -> Unit = {},
) {
    val feed = app.proactiveFeed
    val cards by feed.cards.collectAsState()
    val enabled by app.settings.proactiveEnabled.collectAsState()
    val memory by app.mind.store.state.collectAsState()
    val looking by app.mind.looking.collectAsState()
    val goalDoc by app.goals.goals.store.state.collectAsState()
    val goalsMenu by app.settings.goals.menu.collectAsState()
    val shelves by app.ownTools.store.shelves.collectAsState()
    val openPage = LocalOpenSettingsPage.current
    val hidden by app.mainMoneyPrefs.hideAmounts.collectAsState()
    var step by rememberSaveable { mutableStateOf(ProactiveStep.MAIN) }
    var reason by rememberSaveable { mutableStateOf<String?>(null) }
    // E6: switching on goes through the consent sheet.
    var consent by remember { mutableStateOf(false) }
    if (consent) ProactiveConsentSheet(app, turningOn = true) { consent = false }
    LaunchedEffect(cards.size) { feed.markAllSeen() }
    BackHandler(enabled = step != ProactiveStep.MAIN) { step = ProactiveStep.MAIN }

    val look = remember(hidden) { MindLook(app.mind.words, hidden) }
    val cardActions = cardActions(app, LocalContext.current, onNavigate)
    val use = { f: Finding, request: String ->
        app.mind.answer(f.id, used = true)
        app.chat.openMain()
        app.chat.send(request)
        onNavigate(Destination.CHAT)
    }
    val pass = { f: Finding ->
        app.mind.answer(f.id, used = false)
        step = ProactiveStep.MAIN
    }
    val now = System.currentTimeMillis()
    val finding = memory.view?.findings?.firstOrNull { it.id == reason }
    val shown = if (step == ProactiveStep.REASON && finding == null) ProactiveStep.MAIN else step
    Column(Modifier.fillMaxSize()) {
        ProactiveBar(shown, onBack = if (shown == ProactiveStep.MAIN) onBack else ({ step = ProactiveStep.MAIN }), onOpenSettings)
        if (shown == ProactiveStep.MAIN) {
            var asked by remember { mutableStateOf(0) }
            remember(cards, asked) { feed.tired() }?.let { card ->
                TiredAsk(card.title, onStop = {
                    feed.mute(card.kind)
                    asked++
                }) {
                    feed.keep(card.kind)
                    asked++
                }
            }
        }
        when (shown) {
            ProactiveStep.MAIN ->
                MindContent(
                    MindUi(
                        enabled,
                        memory,
                        waitingCards(cards, now),
                        remember(cards) { draftActionsOf(cards).size },
                        looking,
                        now,
                        goals = !goalsMenu,
                        goalQuestion = goalDoc.goals.filter { it.state.open }.mapNotNull { it.question }.minByOrNull { it.askedAt }?.text,
                        tools = shelves.mapNotNull { it.waiting }.map { it.id to it.name },
                    ),
                    look,
                    MindActions(
                        onTurnOn = { consent = true },
                        onLook = app.mind::lookNow,
                        onUse = use,
                        onPass = pass,
                        onWhy = {
                            reason = it.id
                            step = ProactiveStep.REASON
                        },
                        onDrafts = onOpenDrafts,
                        onHistory = { step = ProactiveStep.HISTORY },
                        cards = cardActions,
                        onGoals = { onNavigate(Destination.GOALS) },
                        onTool = {
                            app.ownTools.open.offer(it)
                            openPage(SettingsPage.OWN_TOOLS)
                        },
                    ),
                )
            ProactiveStep.REASON -> finding?.let { MindReason(it, memory, look, use, pass) }
            ProactiveStep.HISTORY -> ProactiveHistory(cards, cardActions, now)
        }
    }
}

/** The setting comes to the user: a kind of suggestion they passed over twice. */
@Composable
internal fun TiredAsk(
    title: String,
    onStop: () -> Unit,
    onKeep: () -> Unit,
) = Column(Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
    Text(stringResource(R.string.tired_ask, title), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelPrimary)
    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        CpButton(stringResource(R.string.tired_stop), onStop)
        CpButton(stringResource(R.string.tired_keep), onKeep, primary = false)
    }
}

/** What waits for the user: fresh cards that ask for something. Balance news is on the page itself and in the history. */
internal fun waitingCards(
    cards: List<ProactiveCard>,
    now: Long,
): List<ProactiveCard> = cards.filter { now - it.createdAt < WAIT_MS && it.kind !in NEWS }.take(WAITING)

@Composable
private fun ProactiveBar(
    step: ProactiveStep,
    onBack: (() -> Unit)?,
    onOpenSettings: () -> Unit,
) {
    val title =
        when (step) {
            ProactiveStep.MAIN -> PR.string.proactive_title
            ProactiveStep.REASON -> PR.string.proactive_why_action
            ProactiveStep.HISTORY -> PR.string.proactive_history
        }
    CpTopBar(
        stringResource(title),
        leading = onBack?.let { back -> { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), back, tint = Cp.colors.labelPrimary) } },
        actions = {
            if (step == ProactiveStep.MAIN) {
                CpIconButton(CpIcons.Sliders, stringResource(PR.string.proactive_settings_link), onOpenSettings)
            }
        },
    )
}

private fun cardActions(
    app: ClaventApp,
    context: Context,
    onNavigate: (Destination) -> Unit,
): ProactiveCardActions {
    val feed = app.proactiveFeed

    fun habit(card: ProactiveCard) = card.kind.removePrefix(Kinds.HABIT_PREFIX)
    return ProactiveCardActions(
        onOpen = { card ->
            card.prompt?.let { prompt ->
                app.chat.openMain()
                app.chat.send(prompt)
                onNavigate(Destination.CHAT)
            }
        },
        onDismiss = { feed.dismiss(it.id, explicit = true) },
        onMute = { card ->
            feed.mute(card.kind)
            feed.dismiss(card.id)
        },
        onCallBack = { card ->
            card.action?.let { action ->
                runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse(action))) }
            }
        },
        onSetupHabit = { card -> setupHabitDraft(app, card).also { onNavigate(Destination.AUTOMATION) } },
        onSnoozeHabit = { card ->
            app.habits.snooze(habit(card))
            feed.dismiss(card.id)
        },
        onNeverHabit = { card ->
            app.habits.never(habit(card))
            feed.mute(card.kind)
            feed.dismiss(card.id)
        },
    )
}

/** Every card still kept, by day. */
@Composable
internal fun ProactiveHistory(
    cards: List<ProactiveCard>,
    actions: ProactiveCardActions,
    now: Long,
) {
    val zone = ZoneId.systemDefault()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = Space.page, vertical = Space.sm),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        if (cards.isEmpty()) {
            item(key = "empty") {
                Text(stringResource(PR.string.proactive_empty), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelSecondary)
            }
        }
        groupByDay(cards, LocalDate.now(zone), zone).forEach { (label, list) ->
            item(key = "day-$label") { HistoryDayHeader(label) }
            items(list, key = { it.id }) { card -> CardRow(card, now, actions) }
        }
    }
}

/** Card actions, shared by every card row. */
internal data class ProactiveCardActions(
    val onOpen: (ProactiveCard) -> Unit,
    val onDismiss: (ProactiveCard) -> Unit,
    val onMute: (ProactiveCard) -> Unit,
    val onCallBack: (ProactiveCard) -> Unit,
    val onSetupHabit: (ProactiveCard) -> Unit = {},
    val onSnoozeHabit: (ProactiveCard) -> Unit = {},
    val onNeverHabit: (ProactiveCard) -> Unit = {},
)

/** One feed card surface (stitch 28): layer background, hairline edge, padded column. */
@Composable
internal fun FeedCard(content: @Composable ColumnScope.() -> Unit) {
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().clip(Radius.xl).panelFill().hairline(Radius.xl, c.border)
            .padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.md),
        content = content,
    )
}

/** Kur on a habit card: the draft opens in the task editor (nothing is created), the pattern counts as accepted. */
private fun setupHabitDraft(
    app: ClaventApp,
    card: ProactiveCard,
) {
    HabitDrafts.taskFromAction(card.action)?.let { app.automationDraft.offer(it) }
    app.habits.accept(card.kind.removePrefix(Kinds.HABIT_PREFIX))
}
