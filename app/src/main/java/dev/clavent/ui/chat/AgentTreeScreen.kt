package dev.clavent.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.chat.AgentKind
import dev.clavent.chat.AgentStatus
import dev.clavent.chat.AgentTree
import dev.clavent.chat.AgentTreeNode
import dev.clavent.chat.ChatItem
import dev.clavent.chat.ChatSession
import dev.clavent.chat.JobInfo
import dev.clavent.chat.buildAgentTree
import dev.clavent.engine.AgentLimits
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space
import java.text.NumberFormat

/** What the helpers page asks of its host, bundled so the page stays stateless. */
data class AgentTreeCallbacks(
    val onClose: () -> Unit = {},
    val onStopJob: (String) -> Unit = {},
    val onStopSubagent: (String) -> Unit = {},
    val onStopAll: () -> Unit = {},
    val onJobOutput: (JobInfo) -> Unit = {},
)

/** The open chat's helpers: its background jobs and subagents. [limits] says how many may work at once; null hides it. */
@Composable
fun AgentTreeDialog(
    chat: ChatSession,
    onClose: () -> Unit,
    limits: AgentLimits? = null,
) {
    val items by chat.items.collectAsState()
    val rows by chat.subagentRows.collectAsState()
    val stopped by chat.stoppedSubagentIds.collectAsState()
    val jobs = remember(items) { items.filterIsInstance<ChatItem.Job>().map { it.info } }
    val tree = remember(jobs, rows, stopped) { buildAgentTree(jobs, rows, stopped) }
    var output by remember { mutableStateOf<JobInfo?>(null) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Cp.colors.bgBase, contentColor = Cp.colors.labelPrimary) {
            AgentTreeContent(
                tree = tree,
                now = jobClock(tree.runningCount > 0),
                limits = limits,
                callbacks =
                    AgentTreeCallbacks(
                        onClose = onClose,
                        onStopJob = { chat.killJob(it) },
                        onStopSubagent = { chat.stopSubagent(it) },
                        onStopAll = {
                            jobs.filter { it.status == JobInfo.RUNNING }.forEach { chat.killJob(it.id) }
                            rows
                                .filter { it.depth == 1 && it.running && it.id !in stopped }
                                .forEach { chat.stopSubagent(it.id) }
                        },
                        onJobOutput = { output = it },
                    ),
            )
        }
    }
    output?.let { JobOutputDialog(chat, it) { output = null } }
}

/**
 * Yardımcılar (maketler-8): who works and who is done in one sentence, everyone on one line of time, the newest result,
 * and under them what each did and how to stop it.
 */
@Composable
fun AgentTreeContent(
    tree: AgentTree,
    now: Long,
    callbacks: AgentTreeCallbacks = AgentTreeCallbacks(),
    limits: AgentLimits? = null,
) {
    var confirm by remember { mutableStateOf<AgentTreeNode?>(null) }
    var confirmAll by remember { mutableStateOf(false) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val nodes = remember(tree) { helperRows(tree).mapNotNull { it.node } }
    Column(Modifier.fillMaxSize()) {
        CpTopBar(
            stringResource(R.string.agent_tree_title),
            leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.money_back), callbacks.onClose) },
            actions = {
                if (tree.runningCount > 1) {
                    MoneyGo(stringResource(R.string.agent_tree_stop_all), Modifier.padding(horizontal = Space.md), Cp.colors.warn) { confirmAll = true }
                }
            },
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xxl)) {
            MoneyHeadline(helpersSentence(nodes))
            MoneyText(helpersNext(tree))
            if (nodes.isNotEmpty()) {
                HelpersDrawing(tree, now, Modifier.padding(top = Space.lg))
                tree.latestResult()?.let { node ->
                    MoneySection(stringResource(R.string.helpers_result, node.label)) { MoneyText(node.resultText.orEmpty()) }
                }
                MoneySection(stringResource(R.string.helpers_each)) {
                    nodes.forEachIndexed { i, node ->
                        HelperLine(
                            node,
                            open = openId == node.id,
                            last = i == nodes.lastIndex,
                            onOpen = { openId = node.id.takeIf { it != openId } },
                            onStop = { if (node.kind == AgentKind.JOB) callbacks.onStopJob(node.id) else confirm = node },
                            onOutput = callbacks.onJobOutput,
                        )
                    }
                }
                if (limits != null) MoneyNote(stringResource(R.string.helpers_limits, limits.subagentMaxParallel, limits.subagentMaxDepth))
            }
        }
    }
    confirm?.let { node ->
        StopDialog(stringResource(R.string.subagent_stop_title, node.label), R.string.subagent_stop_body, R.string.subagent_stop, { confirm = null }) {
            callbacks.onStopSubagent(node.id)
        }
    }
    if (confirmAll) {
        StopDialog(
            stringResource(R.string.agent_tree_stop_all_title),
            R.string.agent_tree_stop_all_body,
            R.string.agent_tree_stop_all,
            { confirmAll = false },
            callbacks.onStopAll,
        )
    }
}

/** How many work, how many are done, how many were cut short. */
internal data class HelperCount(
    val working: Int,
    val done: Int,
    val cut: Int,
)

internal fun helperCount(nodes: List<AgentTreeNode>): HelperCount {
    val working = nodes.count { it.running }
    val done = nodes.count { it.status == AgentStatus.COMPLETED }
    return HelperCount(working, done, nodes.size - working - done)
}

@Composable
private fun helpersSentence(nodes: List<AgentTreeNode>): String {
    val (working, done, cut) = helperCount(nodes)
    return when {
        nodes.isEmpty() -> stringResource(R.string.helpers_none)
        working > 0 && done > 0 -> pluralStringResource(R.plurals.helpers_working_done, working, working, done)
        working > 0 -> pluralStringResource(R.plurals.helpers_working, working, working)
        cut > 0 -> pluralStringResource(R.plurals.helpers_cut, cut, cut)
        else -> pluralStringResource(R.plurals.helpers_done, done, done)
    }
}

/** What comes next while they work; what they used once they are through and all of them said it. */
@Composable
private fun helpersNext(tree: AgentTree): String {
    val tokens = tree.totalTokens
    return when {
        tree.children.isEmpty() -> stringResource(R.string.helpers_none_desc)
        tree.runningCount > 0 -> stringResource(R.string.helpers_next)
        tokens != null -> stringResource(R.string.helpers_used, grouped(tokens))
        else -> stringResource(R.string.helpers_over)
    }
}

/** One helper: its name, what it did so far, and stopping it; a finished one opens what it brought back. */
@Composable
private fun HelperLine(
    node: AgentTreeNode,
    open: Boolean,
    last: Boolean,
    onOpen: () -> Unit,
    onStop: () -> Unit,
    onOutput: (JobInfo) -> Unit,
) {
    val job = node.job
    val result = node.resultText?.takeIf { it.isNotBlank() }
    MoneyLine(
        node.label,
        if (open && result != null) result else helperUse(node),
        action =
            when {
                node.status == AgentStatus.RUNNING -> stringResource(R.string.subagent_stop)
                job != null -> stringResource(R.string.job_output)
                result != null -> stringResource(if (open) R.string.helpers_close else R.string.helpers_open)
                else -> null
            },
        onAction = {
            when {
                node.status == AgentStatus.RUNNING -> onStop()
                job != null -> onOutput(job)
                else -> onOpen()
            }
        },
        // A job at work shows its output so far; stopping it stays the one thing on the right.
        onClick = job?.takeIf { node.running }?.let { { onOutput(it) } },
        last = last,
    )
}

/** What a helper used, only as far as the engine said it. */
@Composable
private fun helperUse(node: AgentTreeNode): String {
    val steps = node.toolCount?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.helpers_steps, it, it) }
    val tokens = node.tokens?.let { stringResource(R.string.agent_tree_tokens_value, grouped(it)) }
    val told = listOfNotNull(node.detail?.takeIf { it.isNotBlank() }, steps, tokens)
    return if (told.isEmpty()) helperState(node) else told.joinToString(", ")
}

/** A count as the phone's language groups it. */
@Composable
private fun grouped(n: Long): String = NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0]).format(n)

@Composable
private fun StopDialog(
    title: String,
    body: Int,
    yes: Int,
    onDismiss: () -> Unit,
    onYes: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(stringResource(body)) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onYes()
            }) { Text(stringResource(yes)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.subagent_keep)) } },
    )
}
