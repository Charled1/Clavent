package dev.clavent.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.chat.ChatItem
import dev.clavent.chat.NoticeAction
import dev.clavent.chat.Source
import dev.clavent.chat.branchActions
import dev.clavent.health.HealthCard
import dev.clavent.health.ui.HealthChatCard
import dev.clavent.memory.UserMemory
import dev.clavent.ui.chat.KeyReceipt
import dev.clavent.ui.chat.OwnCardView
import dev.clavent.ui.chat.ReplyMemory
import dev.clavent.ui.chat.SettingChangeCard
import dev.clavent.ui.home.AreaChatCard
import dev.clavent.ui.home.openArea
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.settings.SettingsPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One message of the talk with what belongs under it: health cards, the memories it used, the button of a notice. */
@Composable
internal fun ChatMessage(
    app: ClaventApp,
    /** The screen's: a retry must outlive this row. */
    scope: CoroutineScope,
    row: ChatItem,
    busy: Boolean,
    /** The newest answer: it may still be written, and only it can be asked again. */
    last: Boolean,
    sources: List<Source>,
    health: List<HealthCard.Ref>,
    /** The areas this answer dealt with, each with its card. */
    areas: dev.clavent.ui.chat.TurnCards?,
    memories: List<UserMemory>?,
    onFill: (String) -> Unit,
    onBranch: (id: String, text: String) -> Unit,
    onAgain: () -> Unit,
    onTrace: () -> Unit,
    onNavigate: (Destination) -> Unit,
    onOpenSettings: (SettingsPage) -> Unit,
) {
    val taskFallbackName = stringResource(R.string.msg_task_name)
    val context = LocalContext.current
    ChatRow(
        row,
        app = app,
        onEdit = onFill,
        onUnqueue = { key -> app.chat.unqueue(key, onFill) },
        branch =
            (row as? ChatItem.User)?.let { u ->
                branchActions(
                    u,
                    app.chat.isLastUser(u),
                    busy,
                    app.chat.current.value.isDsh,
                )
            },
        onBranchEdit = onBranch,
        onBranchRetry = { id, text ->
            // The original pictures go again (restored from their saved names), not only the text.
            val names = (row as? ChatItem.User)?.attachments.orEmpty()
            scope.launch {
                val images =
                    withContext(Dispatchers.IO) {
                        runCatching {
                            app.attachments.restore(names).mapNotNull { it.image }
                        }.getOrDefault(emptyList())
                    }
                app.chat.branch(id, text, images)
            }
        },
        onSaveChecklist = { text ->
            app.checklistDraft.offer(text)
            onNavigate(Destination.CHECKLISTS)
        },
        settled = !(busy && last),
        sources = sources,
        onOpenTrace = onTrace,
        onSendText = if (!busy && last) ({ t: String -> app.chat.send(t) }) else null,
        onSaveTask = { text ->
            app.automationDraft.offer(
                AgentTask.fromMessage(
                    text,
                    taskFallbackName,
                    app.chat.currentSession(),
                ),
            )
            onNavigate(Destination.AUTOMATION)
        },
        // The finished last reply can be asked again; a reply still being written cannot.
        onRetry = onAgain.takeIf { !busy && last },
    )
    if (!(busy && last)) {
        health.forEach { card ->
            HealthChatCard(app, card) { metric ->
                app.healthDesk.metricOpen.value = metric
                onNavigate(Destination.HEALTH)
            }
        }
    }
    if (!(busy && last)) {
        areas?.let { a ->
            a.draft?.let { id -> dev.clavent.ui.home.BudgetDraftCard(app, id, if (busy) null else ({ t: String -> app.chat.send(t) })) }
            a.own?.let { card ->
                OwnCardView(card, if (busy || !last) null else ({ t: String -> app.chat.send(t) }), onFill) { openArea(context, it, onNavigate) }
            }
            a.settings.forEach { SettingChangeCard(app, it) }
            a.keys.forEach { KeyReceipt(app, it) }
            a.areas.forEach { AreaChatCard(app, it, a.work, onNavigate) }
        }
    }
    memories?.let {
        ReplyMemory(it) { id ->
            app.memoryItemOpen.offer(id)
            onNavigate(Destination.MEMORY)
        }
    }

    if (row is ChatItem.Notice) row.action?.let { NoticeButton(app, it, row.actionArg.orEmpty(), onAgain, onOpenSettings) }
}

/** UX bulguları 1/5: the action button under a notice (retry, fix the key, ask again). */
@Composable
private fun NoticeButton(
    app: ClaventApp,
    action: NoticeAction,
    arg: String,
    onAgain: () -> Unit,
    onOpenSettings: (SettingsPage) -> Unit,
) {
    val label =
        stringResource(
            when (action) {
                NoticeAction.RETRY_LAST -> R.string.msg_retry
                NoticeAction.OPEN_MODELS -> R.string.settings_model_services
                NoticeAction.CHANGE_MODEL -> R.string.chat_change_model
                NoticeAction.REQUEST_AGAIN -> R.string.approval_expired_again
                NoticeAction.OPEN_SKILL_DRAFT -> R.string.skill_draft_open
                NoticeAction.OPEN_GAP -> R.string.gap_notice_open
                NoticeAction.OPEN_TOOL -> R.string.own_notice_open
            },
        )
    val ctx = LocalContext.current
    TextButton(
        onClick = {
            when (action) {
                NoticeAction.RETRY_LAST -> onAgain()
                NoticeAction.OPEN_MODELS, NoticeAction.CHANGE_MODEL ->
                    onOpenSettings(SettingsPage.MODELS)
                NoticeAction.REQUEST_AGAIN ->
                    app.chat.send(ctx.getString(R.string.approval_expired_retry_prompt, arg))
                NoticeAction.OPEN_SKILL_DRAFT ->
                    openSkillDraft(app, arg, onOpenSettings)
                NoticeAction.OPEN_GAP -> {
                    app.gapOpen.offer(arg)
                    onOpenSettings(SettingsPage.GAPS)
                }
                NoticeAction.OPEN_TOOL -> {
                    app.ownTools.open.offer(arg)
                    onOpenSettings(SettingsPage.OWN_TOOLS)
                }
            }
        },
    ) { Text(label) }
}
