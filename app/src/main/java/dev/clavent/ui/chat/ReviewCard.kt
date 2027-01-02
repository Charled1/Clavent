package dev.clavent.ui.chat

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.chat.NoticeAction
import dev.clavent.chat.SkillDrafts
import dev.clavent.tools.own.OwnShelf
import dev.clavent.tools.own.OwnToolStore
import dev.clavent.ui.openSkillDraft
import dev.clavent.ui.owntools.doorWord
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The word the app gives the model once the user said yes to what it wrote. */
internal const val REVIEW_YES =
    "The user has just said yes to what you wrote; it can be used from now on. If the work they asked for was waiting for it, go on with that now. If not, say in one short sentence that it is ready."

/** ADR-0156: a notice that something the agent wrote waits is drawn as the card that decides it. */
internal fun ChatItem.Notice.asksReview(): Boolean = action == NoticeAction.OPEN_TOOL || action == NoticeAction.OPEN_SKILL_DRAFT

/** What the card says, whatever was written. */
internal class ReviewUi(
    val title: String,
    val about: String,
    /** What it reaches, in the user's words. */
    val doors: String? = null,
    /** What it reaches that the version in use does not. */
    val more: String? = null,
    val lines: List<String> = emptyList(),
    val yes: String,
    /** Its full text, for a skill: a yes is for what could be read here. */
    val body: String? = null,
)

/** The card of one thing that waits, read from where it waits: an old chat and a restart show what is true now. */
@Composable
internal fun ReviewNotice(
    app: ClaventApp,
    row: ChatItem.Notice,
    onOpenSettings: (SettingsPage) -> Unit,
) {
    val id = row.actionArg.orEmpty()
    val items by app.chat.items.collectAsState()
    val busy by app.chat.anyBusy.collectAsState()

    fun goOn() {
        // An old card decides its own matter; it does not start an old question again.
        if (items.dropWhile { it !== row }.none { it is ChatItem.User }) app.chat.goOn(REVIEW_YES)
    }
    if (row.action == NoticeAction.OPEN_TOOL) {
        ToolReview(app, id, busy, ::goOn) {
            app.ownTools.open.offer(id)
            onOpenSettings(SettingsPage.OWN_TOOLS)
        }
    } else {
        SkillReview(app, id, busy, ::goOn) { openSkillDraft(app, id, onOpenSettings) }
    }
}

@Composable
private fun ToolReview(
    app: ClaventApp,
    id: String,
    busy: Boolean,
    onYes: () -> Unit,
    onOpen: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val store = app.ownTools.store
    val shelves by store.shelves.collectAsState()
    var trouble by remember(id) { mutableStateOf<Int?>(null) }
    LaunchedEffect(id) { withContext(Dispatchers.IO) { store.all() } }
    val shelf = shelves.firstOrNull { it.id == id } ?: return
    val tool = shelf.waiting
    if (tool == null) {
        shelf.live?.let { ReviewDone(stringResource(R.string.review_tool_done, it.name)) }
        return
    }
    ReviewCard(
        toolReview(shelf) ?: return,
        trouble,
        enabled = !busy,
        onYes = {
            scope.launch {
                when (withContext(Dispatchers.IO) { store.approve(id, tool.mark) }) {
                    OwnToolStore.Approval.DONE -> onYes()
                    OwnToolStore.Approval.CHANGED -> trouble = R.string.own_changed
                    OwnToolStore.Approval.MISSING -> Unit
                }
            }
        },
        onOpen = onOpen,
        onNo = { scope.launch(Dispatchers.IO) { store.turnDown(id) } },
    )
}

@Composable
internal fun toolReview(shelf: OwnShelf): ReviewUi? {
    val tool = shelf.waiting ?: return null
    val live = shelf.live

    @Composable
    fun names(tools: Collection<String>): String? = tools.map { doorWord(it) }.distinct().map { stringResource(it) }.joinToString(", ").ifEmpty { null }
    return ReviewUi(
        title = if (live == null) stringResource(R.string.review_tool, tool.name) else stringResource(R.string.own_ask_version, tool.name),
        about = tool.about,
        doors = names(tool.may)?.let { stringResource(R.string.review_doors, it) } ?: stringResource(R.string.review_no_doors),
        more = live?.let { names(tool.may - it.may.toSet()) }?.let { stringResource(R.string.own_new_doors, it) },
        lines =
            listOfNotNull(
                tool.tries.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.own_tried, it, it) + "." },
                stringResource(if (tool.writes.isEmpty()) R.string.own_yes_reads else R.string.own_yes_writes),
            ),
        yes = stringResource(R.string.own_yes),
    )
}

/** What the waiting skill is now, or that it is in use; null before it was read and when it is gone. */
private class SkillState(val draft: SkillDrafts.Draft?, val live: Boolean)

@Composable
private fun SkillReview(
    app: ClaventApp,
    name: String,
    busy: Boolean,
    onYes: () -> Unit,
    onOpen: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var round by remember(name) { mutableStateOf(0) }
    var state by remember(name) { mutableStateOf<SkillState?>(null) }
    var trouble by remember(name) { mutableStateOf<Int?>(null) }
    LaunchedEffect(name, round) {
        state =
            withContext(Dispatchers.IO) {
                SkillState(app.mcpSkills.drafts().firstOrNull { it.name == name }, app.mcpSkills.skills().any { it.name == name && it.enabled })
            }
    }
    val now = state ?: return
    val draft = now.draft
    if (draft == null) {
        if (now.live) ReviewDone(stringResource(R.string.review_skill_done, name))
        return
    }
    val replaces = trouble == R.string.review_skill_exists
    ReviewCard(
        ReviewUi(
            title = stringResource(R.string.review_skill, name),
            about = draft.description,
            lines = listOf(stringResource(R.string.review_skill_is)),
            yes = stringResource(if (replaces) R.string.skill_draft_replace_confirm else R.string.own_yes),
            body = draft.body,
        ),
        trouble,
        enabled = !busy,
        onYes = {
            scope.launch {
                val answer = withContext(Dispatchers.IO) { app.mcpSkills.activateDraft(name, overwrite = replaces, read = draft.hash) }
                trouble = skillTrouble(answer)
                round++
                if (answer == SkillDrafts.Activation.DONE) onYes()
            }
        },
        onOpen = onOpen,
        onNo = {
            scope.launch {
                withContext(Dispatchers.IO) { app.mcpSkills.deleteDraft(name) }
                round++
            }
        },
    )
}

@StringRes
internal fun skillTrouble(answer: SkillDrafts.Activation?): Int? =
    when (answer) {
        SkillDrafts.Activation.DONE, SkillDrafts.Activation.MISSING -> null
        SkillDrafts.Activation.EXISTS -> R.string.review_skill_exists
        SkillDrafts.Activation.CHANGED -> R.string.skill_draft_changed
        SkillDrafts.Activation.BLOCKED -> R.string.review_skill_blocked
        null -> R.string.review_busy
    }

@Composable
internal fun ReviewCard(
    ui: ReviewUi,
    @StringRes trouble: Int?,
    enabled: Boolean,
    onYes: () -> Unit,
    onOpen: () -> Unit,
    onNo: () -> Unit,
) {
    var open by remember(ui.body) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.sm).clip(Radius.panel).panelFill().panelLine(Radius.panel)
            .padding(horizontal = Space.page, vertical = Space.lg).testTag("review-card"),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Text(ui.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, color = Cp.colors.labelPrimary)
        Plain(ui.about)
        ui.doors?.let { Plain(it) }
        ui.more?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = Cp.colors.warn) }
        ui.lines.forEach { Plain(it) }
        if (open) ui.body?.let { Text(it, Modifier.testTag("review-body"), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary) }
        trouble?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.warn) }
        CpButton(ui.yes, onYes, Modifier.fillMaxWidth(), enabled = enabled)
        Column {
            if (ui.body == null) {
                WorkGo(stringResource(R.string.review_inside), "review-open", onOpen)
            } else if (!open) {
                WorkGo(stringResource(R.string.review_read), "review-read") { open = true }
            }
            WorkGo(stringResource(R.string.own_no), "review-no", onNo)
        }
    }
}

@Composable
private fun Plain(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelSecondary)

/** What is left of the card after a yes. */
@Composable
internal fun ReviewDone(text: String) = Text(text, Modifier.padding(vertical = Space.sm).testTag("review-done"), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelSecondary)
