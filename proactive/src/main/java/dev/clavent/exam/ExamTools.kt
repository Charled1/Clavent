package dev.clavent.exam

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.currentCoroutineContext

fun examTools(
    read: () -> ExamDoc,
    start: () -> Unit,
    stop: () -> Unit,
    auto: (Boolean) -> Unit,
): List<PhoneTool> = listOf(ExamListTool(read), ExamSetTool(read, start, stop, auto))

private class ExamListTool(private val read: () -> ExamDoc) : SimpleTool(
    "exam_list",
    "assistant",
    Risk.READ,
    "Your own exam (Gerçek işte sınav): ten small jobs whose answers the phone knows, how many you got right in the last sittings, which got worse since the one " +
        "before, and what each cost. The phone judged them, not you; say the numbers as they stand and do not excuse a wrong one.",
    {},
) {
    override suspend fun run(args: Args): ToolResult {
        val doc = read()
        val text =
            buildString {
                doc.now?.let { appendLine("Running now: ${it.marks.size} of ${Subject.entries.size} jobs are judged.") }
                if (doc.done.isEmpty()) appendLine("No finished sitting yet; exam_set with action=start begins one when the user wants it.")
                doc.done.asReversed().forEach { s -> appendLine(line(s, doc.done)) }
                append("By night after every new version: ${if (doc.auto) "on" else "off"}. The page is under Defterim.")
            }
        return ToolResult(text, Effect.NO_CHANGE)
    }

    private fun line(
        s: Sitting,
        done: List<Sitting>,
    ) = buildString {
        append("version ${s.version}, model ${s.model}: ${s.good} of ${s.counted} right, ${s.seconds} s, ${s.tokens} tokens")

        fun names(
            what: String,
            of: List<Subject>,
        ) = if (of.isEmpty()) "" else "; $what: " + of.joinToString { it.name.lowercase() }
        append(names("only at the second try", s.marks.filter { it.grade == Grade.SECOND }.map { it.subject }))
        append(names("wrong", s.marks.filter { it.grade == Grade.WRONG }.map { it.subject }))
        append(names("no answer came", s.marks.filter { it.grade == Grade.NONE }.map { it.subject }))
        ExamRules.change(done, s)?.let { c ->
            append(names("worse than before", c.fell) + names("better than before", c.rose))
            if (!c.sameModel) append("; the sitting before was another model")
        }
    }
}

private class ExamSetTool(
    private val read: () -> ExamDoc,
    private val start: () -> Unit,
    private val stop: () -> Unit,
    private val auto: (Boolean) -> Unit,
) : SimpleTool(
        "exam_set",
        "assistant",
        Risk.WRITE,
        "Starts or stops your exam, or turns the sitting by night after every new version on or off. Only when the user asks for it: a sitting is ten to thirty model " +
            "runs on the user's account. It runs in the background once this chat is quiet; the result comes as a notification and in exam_list.",
        { string("action", "What the user asked for", required = true, enum = ACTIONS) },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val action = args.reqOneOf("action", ACTIONS)
        // A job of the exam that starts an exam would never end.
        if (currentCoroutineContext()[TaskCalls.Grant] != null) return ToolResult("NOT_HERE: only the user in the chat asks for an exam.", Effect.FAILED)
        val doc = read()
        val said =
            when (action) {
                START -> if (doc.now?.byUser == true) null else "The exam starts as soon as this chat is quiet.".also { start() }
                STOP -> if (doc.now == null) null else "The exam is stopped; what was not finished counts for nothing.".also { stop() }
                else -> if (doc.auto == (action == NIGHT_ON)) null else "The sitting by night is ${if (action == NIGHT_ON) "on" else "off"}.".also { auto(action == NIGHT_ON) }
            }
        return if (said == null) ToolResult("It is so already.", Effect.NO_CHANGE) else ToolResult(said, Effect.CHANGED, verification = Verification.UNVERIFIED)
    }

    private companion object {
        const val START = "start"
        const val STOP = "stop"
        const val NIGHT_ON = "night_on"
        val ACTIONS = listOf(START, STOP, NIGHT_ON, "night_off")
    }
}
