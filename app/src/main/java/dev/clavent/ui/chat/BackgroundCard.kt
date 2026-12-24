package dev.clavent.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.TaskRunState
import dev.clavent.automation.mayRunFromSnapshot
import dev.clavent.proactive.CardSource
import dev.clavent.proactive.ProactiveCard
import dev.clavent.proactive.Route
import dev.clavent.tools.own.OwnShelf
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.settings.LocalOpenSettingsPage
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.theme.GroupCard
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

internal data class BackgroundCard(
    val id: String,
    val time: Long,
    val title: String,
    val body: String,
    val attention: Boolean,
    val fromFeed: Boolean = false,
    val pending: Boolean = false,
    /** The id of a tool the agent wrote (ADR-0109) that waits for the user's yes. */
    val ownTool: String? = null,
)

/** Where a tap on a waiting card leads: a tool to its page, a suggestion to Proaktif, a job to the jobs. */
@Composable
internal fun rememberCardOpener(navigate: (Destination) -> Unit): (BackgroundCard) -> Unit {
    val app = LocalContext.current.applicationContext as? ClaventApp
    val openPage = LocalOpenSettingsPage.current
    return { card ->
        if (card.ownTool != null) {
            app?.ownTools?.open?.offer(card.ownTool)
            openPage(SettingsPage.OWN_TOOLS)
        } else {
            navigate(if (card.fromFeed) Destination.PROACTIVE else Destination.AUTOMATION)
        }
    }
}

/** One card for each tool that waits; a new version is a new card, so "later" is said to one text only. */
internal fun toolCards(
    shelves: List<OwnShelf>,
    title: (String) -> String,
): List<BackgroundCard> =
    shelves.mapNotNull { it.waiting }.map { tool ->
        BackgroundCard("tool:${tool.id}:${tool.writtenAt}", tool.writtenAt, title(tool.name), tool.about, attention = true, pending = true, ownTool = tool.id)
    }

internal fun showsBackground(
    current: String?,
    main: String?,
    writable: Boolean,
): Boolean = writable && current == main

internal fun backgroundCards(
    runs: List<QueuedTaskRun>,
    feed: List<ProactiveCard>,
    tasks: List<AgentTask>? = null,
): List<BackgroundCard> {
    val known = tasks?.mapTo(mutableSetOf()) { it.id }
    val taskCards =
        runs.mapNotNull { run ->
            val end = run.endedAt ?: return@mapNotNull null
            val result = run.result.orEmpty()
            if (run.request.remindOnly) return@mapNotNull null
            // A deleted task's stale result, and a condition that did not hold, never surface here.
            if (isDeletedTaskResult(result) || AgentTask.conditionUnmet(result)) return@mapNotNull null
            if (known != null && run.taskId !in known && !mayRunFromSnapshot(run.request)) return@mapNotNull null
            if (!run.needsAttention && run.state != TaskRunState.SUCCEEDED) return@mapNotNull null
            if (!run.needsAttention && result.isBlank()) return@mapNotNull null
            BackgroundCard(run.id, end, run.request.name, result, run.needsAttention)
        }
    // Feed tasks already have a queue entry. Use the gate's original decision even when sound was suppressed.
    val suggestions =
        feed.filter { it.source != CardSource.TASK && !it.dismissed && it.route != Route.DROP }
            .map {
                BackgroundCard(
                    it.id,
                    it.createdAt,
                    it.title,
                    it.body,
                    it.attention,
                    fromFeed = true,
                    pending = !it.seen,
                )
            }
    return (taskCards + suggestions).sortedBy { it.time }
}

internal fun briefLines(
    cards: List<BackgroundCard>,
    after: Long,
    through: Long,
): String =
    cards.filter { !it.attention && it.time > after && it.time <= through }
        .joinToString("\n") { it.title + " · " + it.body.take(BRIEF_EXCERPT) }

@Composable
internal fun attentionCards(app: ClaventApp): List<BackgroundCard> {
    val res = LocalContext.current.resources
    val cards by produceState(emptyList<BackgroundCard>(), app, res) {
        withContext(Dispatchers.IO) {
            app.ownTools.store.all()
            combine(app.tasks.runHistory, app.proactiveFeed.cards, app.tasks.tasks, app.ownTools.store.shelves) { runs, feed, tasks, tools ->
                (backgroundCards(runs, feed, tasks) + toolCards(tools) { res.getString(R.string.own_card, it) }).sortedBy { it.time }
            }.collect { value = it.filter(BackgroundCard::attention) }
        }
    }
    return cards
}

@Composable
internal fun BackgroundMessage(card: BackgroundCard) {
    GroupCard(Modifier.padding(vertical = Space.xs)) {
        Column(Modifier.padding(Space.lg)) {
            Text(card.title, style = MaterialTheme.typography.titleSmall)
            if (card.body.isNotBlank()) Text(displayResultText(card.body), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private const val BRIEF_EXCERPT = 180
