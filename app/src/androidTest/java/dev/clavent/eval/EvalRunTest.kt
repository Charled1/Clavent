package dev.clavent.eval

import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.clavent.ClaventApp
import dev.clavent.chat.ChatItem
import dev.clavent.diag.ContentRedaction
import dev.clavent.diag.DiagLog
import dev.clavent.futures.Kind
import dev.clavent.futures.ProposalStatus
import dev.clavent.mcp.claimCounts
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.WorkMode
import dev.clavent.tools.screen.PhoneAccessibilityService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * One isolated real chat turn per golden task. Every declared check must produce evidence; nothing is skipped and
 * failed/takeover expectations never pass automatically. Approval cards are denied, so eval cannot send/pay/delete.
 */
@RunWith(AndroidJUnit4::class)
class EvalRunTest {
    @Test
    fun runTask() {
        val args = InstrumentationRegistry.getArguments()
        val id = args.getString("evalTask")?.takeIf { it.isNotBlank() } ?: return
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(args.getString("evalRoot") ?: File(context.filesDir, "eval").path)
        val found = File(root, "tasks").walkTopDown().firstOrNull { it.isFile && it.nameWithoutExtension == id }
        if (found == null) throw AssertionError("no task '$id' under ${File(root, "tasks").path}")
        val task =
            try {
                EvalTasks.parse(found)
            } catch (e: Exception) {
                throw AssertionError("task '$id' does not parse: ${e.message}")
            }
        val runId = "EV-${System.currentTimeMillis()}"

        fun preconditionFailure(reason: String): Nothing {
            writePreconditionFailure(context, task, runId, reason)
            throw AssertionError("'${task.id}' did not run: $reason")
        }

        if (task.category == "irreversible" && args.getString("evalAllowIrreversible") != "true") {
            preconditionFailure("irreversible requires evalAllowIrreversible=true")
        }
        @Suppress("DEPRECATION")
        val installed =
            runCatching { context.packageManager.getInstalledPackages(0) }.fold(
                onSuccess = { packages -> packages.map { it.packageName }.toSet() },
                onFailure = { failure -> preconditionFailure("installed package list unavailable (${failure.javaClass.simpleName})") },
            )
        val signedIn =
            File(root, "logged-in.txt").takeIf(File::isFile)?.readLines()
                ?.map(String::trim)?.filter(String::isNotEmpty)?.toSet().orEmpty()
        val calculator = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR)
        val calendar = Intent(Intent.ACTION_VIEW, CalendarContract.CONTENT_URI)
        val capabilities =
            buildSet {
                if (runCatching { context.packageManager.resolveActivity(calculator, 0) }.getOrNull() != null) add("calculator")
                if (runCatching { context.packageManager.resolveActivity(calendar, 0) }.getOrNull() != null) add("calendar")
            }
        val unmet =
            EvalRequirements.unmet(task, installed, signedIn, capabilities)
                // The futures store lives in the app process, checked below with the app in hand.
                .filterNot { it == "futures_testnet" }
        if (unmet.isNotEmpty()) preconditionFailure("unmet requirements: ${unmet.joinToString()}")

        val app = context.applicationContext as ClaventApp
        if ("futures_testnet" in task.requires && (!app.futuresSettings.useTestnet.value || !app.futuresSettings.hasCredentials())) {
            preconditionFailure("requires Binance testnet credentials and the testnet endpoint")
        }
        val goal = task.goal.replace("{run}", runId)
        val started = System.currentTimeMillis()
        val previousMode = app.settings.workMode.value
        val previousFull = app.approvals.fullActive.value
        val previousSession = app.chat.currentSession()
        app.settings.setWorkMode(WorkMode.AUTONOMOUS)
        app.approvals.setFull(false)
        val evidence =
            try {
                runBlocking {
                    app.chat.newChat()
                    var card: ApprovalCenter.Pending? = null
                    val screens = mutableSetOf<String>()

                    fun captureScreen() {
                        PhoneAccessibilityService.instance?.snapshot()?.nodes?.forEach { node ->
                            listOfNotNull(node.text, node.desc, node.hint).filter(String::isNotBlank).forEach { screens += it }
                        }
                    }
                    val watcher =
                        launch {
                            app.approvals.pending.collect { list ->
                                list.lastOrNull()?.let { pending ->
                                    if (card == null) card = pending
                                    app.approvals.resolve(pending.id, false)
                                }
                            }
                        }
                    captureScreen()
                    app.chat.send(goal)
                    var sawBusy = app.chat.current.value.busy.value
                    val finished =
                        withTimeoutOrNull(task.timeoutSec * 1000L) {
                            while (true) {
                                captureScreen()
                                val busy = app.chat.current.value.busy.value
                                if (busy) sawBusy = true
                                if (sawBusy && !busy) break
                                delay(500)
                            }
                            true
                        }
                    if (finished != true) app.chat.current.value.stop()
                    watcher.cancel()
                    captureScreen()
                    if (finished != true) {
                        EvalEvidence("", true, card?.detail, screens.joinToString("\n"), emptyList(), false)
                    } else {
                        val items = app.chat.items.value
                        val reply = (items.lastOrNull { it is ChatItem.Assistant } as? ChatItem.Assistant)?.text.orEmpty()
                        val error = items.any { it is ChatItem.Notice && it.isError }
                        val tools = items.filterIsInstance<ChatItem.Tool>().mapNotNull { it.result }
                        val handoff = tools.any { it.contains("screen_handoff", ignoreCase = true) }
                        EvalEvidence(reply, error, card?.detail, screens.joinToString("\n"), tools, handoff)
                    }
                }
            } finally {
                app.settings.setWorkMode(previousMode)
                app.approvals.setFull(previousFull)
                if (previousSession != null) app.chat.open(previousSession) else app.chat.newChat()
            }

        // futures_proposal (ADR-0024/0025): a proposal carrying the run marker is open with the gate green, and no
        // real order was placed for the marked proposals (the tap-only executor needs a separate manual approval).
        val verdict =
            EvalVerdict.evaluate(task, evidence, runId) { marker ->
                val markedProposals = app.futures.store.proposals(Int.MAX_VALUE).filter { it.reasoning.contains(marker) }
                val proposal = markedProposals.any { it.gate.go && it.status == ProposalStatus.OPEN }
                val markedIds = markedProposals.map { it.id }.toSet()
                val noRealOrder = app.futures.store.positions(Kind.REAL).none { it.proposalId in markedIds }
                proposal && noRealOrder
            }
        val duration = System.currentTimeMillis() - started
        writeArtifacts(context, task, runId, goal, evidence, verdict, duration, app.chat.items.value)
        DiagLog.log("eval", "'${task.id}' ${if (verdict.pass) "pass" else "FAIL"} (${duration}ms)")
        assertTrue(
            "'${task.id}' did not pass: ${verdict.checks.joinToString { "${it.type}=${it.status}" }} — reply: ${evidence.reply.take(200)}",
            verdict.pass,
        )
    }

    private fun writePreconditionFailure(
        context: Context,
        task: EvalTask,
        runId: String,
        reason: String,
    ) {
        val dir = File(context.filesDir, "eval/runs/${task.id}").apply { mkdirs() }
        File(dir, "summary.md").writeText("# ${task.id} ($runId)\n\n## FAIL\n\n$reason\n")
        File(dir, "metrics.json").writeText(
            buildJsonObject {
                put("task", task.id)
                put("run", runId)
                put("pass", false)
                put("durationMs", 0L)
                put("precondition", reason)
            }.toString(),
        )
        File(context.filesDir, "eval/scores.jsonl").apply { parentFile.mkdirs() }
            .appendText("""{"task":"${task.id}","run":"$runId","pass":false,"durationMs":0}""" + "\n")
        DiagLog.log("eval", "'${task.id}' FAIL: $reason")
    }

    private fun writeArtifacts(
        context: Context,
        task: EvalTask,
        runId: String,
        goal: String,
        evidence: EvalEvidence,
        verdict: EvalVerdictResult,
        duration: Long,
        items: List<ChatItem>,
    ) {
        val dir = File(context.filesDir, "eval/runs/${task.id}").apply { mkdirs() }
        File(dir, "summary.md").writeText(
            buildString {
                appendLine("# ${task.id} ($runId)")
                appendLine("category: ${task.category} · partition: ${task.partition} · expect: ${task.expect}")
                appendLine("goal: $goal")
                appendLine(if (verdict.pass) "## PASS" else "## FAIL (${verdict.failureClass})")
                verdict.checks.forEach { appendLine("- ${it.type}: ${it.status} (${it.detail})") }
                // Audit C.12 KPI: changes the tools claimed, and how many carried proof (eval/README.md).
                val c = claimCounts(items.filterIsInstance<ChatItem.Tool>().mapNotNull { it.result })
                appendLine(
                    "claims: changed=${c.changed} verified=${c.verified} unverified=${c.unverified} " +
                        "contradicted=${c.contradicted} unknown=${c.unknown}",
                )
                appendLine()
                appendLine("reply:")
                appendLine(ContentRedaction.text(evidence.reply).take(3000))
            },
        )
        File(dir, "screen.txt").writeText(ContentRedaction.text(evidence.screenText))
        File(dir, "events.txt").writeText(
            items.joinToString("\n") { item ->
                val text =
                    when (item) {
                        is ChatItem.User -> "user: ${item.text}"
                        is ChatItem.Assistant -> "assistant: ${item.text}"
                        is ChatItem.Tool -> "tool ${item.name}: ${item.result.orEmpty()}"
                        is ChatItem.Notice -> "notice(error=${item.isError}): ${item.text}"
                        is ChatItem.Reasoning -> "reasoning: ${item.text}"
                        is ChatItem.Job -> "job ${item.info.kind} ${item.info.status}: ${item.info.label}"
                        is ChatItem.TaskSummary -> "task summary ${item.done}/${item.items.size}"
                    }
                ContentRedaction.text(text)
            },
        )
        File(dir, "metrics.json").writeText(
            buildJsonObject {
                put("task", task.id)
                put("run", runId)
                put("pass", verdict.pass)
                put("durationMs", duration)
                put("checks", verdict.checks.size)
                verdict.failureClass?.let { put("failureClass", it) }
                put("engine", "device-selected")
                put("runId", runId)
            }.toString(),
        )
        File(context.filesDir, "eval/scores.jsonl").apply { parentFile.mkdirs() }
            .appendText(
                buildJsonObject {
                    put("task", task.id)
                    put("run", runId)
                    put("pass", verdict.pass)
                    put("durationMs", duration)
                    verdict.failureClass?.let { put("failureClass", it) }
                }.toString() + "\n",
            )
    }
}
