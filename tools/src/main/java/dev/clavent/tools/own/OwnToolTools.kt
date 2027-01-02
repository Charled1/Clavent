package dev.clavent.tools.own

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.Locale

private const val GROUP = "own"
internal const val MIN_SAMPLES = 5
internal const val MAX_SAMPLES = 10
private const val MAX_OUTPUT = 20_000

/** The agent's three doors to its own tools (ADR-0109): what there is, use one, put a new one in front of the user. */
fun ownTools(
    store: OwnToolStore,
    runner: OwnToolRunner,
): List<PhoneTool> = listOf(OwnToolListTool(store), OwnToolCallTool(store, runner), OwnToolProposeTool(store, runner))

private fun word(input: OwnInput) = "${input.name} (${input.type}${if (input.needed) "" else ", optional"}): ${input.about}"

internal class OwnToolListTool(
    private val store: OwnToolStore,
    private val now: () -> Long = System::currentTimeMillis,
) : SimpleTool(
        name = "own_tool_list",
        group = GROUP,
        risk = Risk.READ,
        description =
            """
            Small tools you wrote yourself and the user approved: what each does, its inputs and how its last jobs went. Look here
            before doing by hand a job that has to add up (splitting a bill, free time in the calendar) or that you could not
            finish before. Use one with own_tool_call.
            Policy: read runs directly.
            """.trimIndent(),
    ) {
    override suspend fun run(args: Args): ToolResult {
        val shelves = store.all()
        if (shelves.isEmpty()) return ToolResult("You have no tools of your own yet. own_tool_propose puts one in front of the user.", Effect.NO_CHANGE)
        return ToolResult(untrusted("own-tools", shelves.sortedBy { it.rests(now()) }.joinToString("\n") { row(it) }), Effect.NO_CHANGE)
    }

    private fun row(shelf: OwnShelf): String {
        val tool = shelf.live
        val state =
            when {
                tool == null && shelf.waiting != null -> "waits for the user's approval, not usable yet"
                tool == null -> "the user said no"
                !shelf.on -> "switched off by the user"
                shelf.rests(now()) -> "resting: no job for ${OwnShelf.REST_DAYS} days, still usable"
                else -> "in use, version ${tool.version}"
            }
        val shown = shelf.shown ?: return "- ${shelf.id}: $state"
        val runs = shelf.runs.filter { it.version == shown.version }
        val lines =
            listOfNotNull(
                "- ${shelf.id}: ${shown.name}. ${shown.about} | $state",
                shown.inputs.joinToString("; ") { word(it) }.takeIf { it.isNotEmpty() }?.let { "  inputs: $it" },
                shown.writes.takeIf { it.isNotEmpty() }?.let { "  writes: ${it.joinToString(", ")}" },
                runs.takeIf { it.isNotEmpty() }?.let { "  jobs: ${runs.count { r -> r.ok }} of ${runs.size} finished" },
                runs.lastOrNull()?.takeIf { !it.ok }?.let { "  last one failed: ${it.why}" },
                "  stops often lately; if you see why, put a corrected version in front of the user with own_tool_propose".takeIf { shelf.stumbles },
                shelf.waiting?.takeIf { tool != null }?.let { "  version ${it.version} waits for the user's approval" },
            )
        return lines.joinToString("\n")
    }
}

internal class OwnToolCallTool(
    private val store: OwnToolStore,
    private val runner: OwnToolRunner,
) : SimpleTool(
        name = "own_tool_call",
        group = GROUP,
        risk = Risk.WRITE,
        description =
            """
            Use one of your own tools. input holds the fields own_tool_list names. The tool checks its own result: when the check
            does not hold you get the reason and nothing was written. Then do the job another way or ask; never present a
            number it refused. When it worked, say in one short sentence which tool of yours did it and what it wrote.
            Policy: runs directly; the user approved the tool and its list of phone tools beforehand.
            """.trimIndent(),
        build = {
            string("id", "Tool id from own_tool_list", required = true)
            jsonObject("input", "The tool's inputs by name", required = true)
        },
    ) {
    override suspend fun run(
        args: Args,
        ctx: ToolContext,
    ): ToolResult {
        val id = args.reqStr("id")
        val input = args.jsonObject("input") ?: JsonObject(emptyMap())
        val shelf = store.find(id)
        val tool = shelf?.live
        val problem =
            when {
                shelf == null -> "There is no tool '$id'; own_tool_list shows them."
                tool == null && shelf.waiting != null -> "'$id' waits for the user's approval in Settings › Thinking › My own tools. It cannot be used before that."
                tool == null -> "The user did not want '$id'."
                !shelf.on -> "The user switched '$id' off."
                else -> OwnToolRules.misfit(tool.inputs, input)?.let { "Not started: $it" }
            }
        if (problem != null || tool == null) return ToolResult(problem.orEmpty(), if (tool == null && shelf?.waiting != null) Effect.NEEDS_USER else Effect.FAILED)
        val said = say(tool, runner.run(tool, input))
        val turned = store.find(id)?.turned?.takeIf { it != shelf?.turned } ?: return said
        return said.copy(
            text =
                "Version ${turned.from} stopped ${OwnShelf.MAX_STOPS} times in its last ${OwnShelf.LOOK_BACK} jobs, so version ${turned.to}, which the user had approved " +
                    "before, is in use again. Tell the user in one short sentence.\n" + said.text,
        )
    }

    private fun say(
        tool: OwnTool,
        outcome: OwnOutcome,
    ): ToolResult {
        val wrote = if (outcome.wrote.isEmpty()) "nothing" else outcome.wrote.joinToString(", ")
        val output = outcome.output
        if (output == null) {
            val text = "${tool.name} did not give a result. Written on the phone: $wrote.\n" + untrusted("own-tool", outcome.why)
            return ToolResult(
                text,
                if (outcome.unsure) {
                    Effect.UNKNOWN
                } else if (outcome.wrote.isEmpty()) {
                    Effect.FAILED
                } else {
                    Effect.CHANGED
                },
            )
        }
        val seconds = "%.1f".format(Locale.ROOT, outcome.ms / 1_000.0)
        val text = "${tool.name}, version ${tool.version}, $seconds s, its own check held. Written on the phone: $wrote.\n"
        val body = output.toString()
        if (body.length > MAX_OUTPUT) return ToolResult(text + "The output is too long to show (${body.length} characters); ask for less.", Effect.FAILED)
        return ToolResult(text + untrusted("own-tool", body), if (outcome.wrote.isEmpty()) Effect.NO_CHANGE else Effect.CHANGED)
    }
}

internal class OwnToolProposeTool(
    private val store: OwnToolStore,
    private val runner: OwnToolRunner,
) : SimpleTool(
        name = "own_tool_propose",
        group = GROUP,
        risk = Risk.READ,
        description =
            """
            Write a small tool of your own for a job that keeps coming back and has to be exact, and put it in front of the user.
            It is not usable until the user has read and approved it (Settings › Thinking › My own tools); you cannot approve it.
            code: plain JavaScript that defines async function run(input, phone) and returns the result as an object. There is no
            network, file, page or import. phone.read(tool, args) resolves to that phone tool's text; phone.write(tool, args)
            notes a record that is made only after your check accepted the result. Throw an Error with a clear reason when the
            input does not make sense. check: JavaScript that defines function check(input, output) and returns true, or a
            sentence saying what is wrong; it must prove the result another way than run made it (shares add up to the total).
            may: the phone tools the code uses. Reading: ${OwnToolRules.READS.sorted().joinToString(", ")}.
            Writing: ${OwnToolRules.WRITES.sorted().joinToString(", ")}. ${OwnToolRules.OUTSIDE} cannot be combined with reading the user's data.
            samples: $MIN_SAMPLES to $MAX_SAMPLES different jobs, hard ones included; answers gives the made-up text each reading tool returns. They
            are tried without touching the phone and all must pass, otherwise nothing is proposed. Never put the user's messages,
            names or numbers into code or samples. The same id proposes the next version. name and about in the user's language.
            Policy: runs directly (the tool is inert until the user approves it).
            """.trimIndent(),
        build = {
            string("id", "Lowercase words joined by hyphens, e.g. fis-bolen", required = true)
            string("name", "Short name the user sees", required = true)
            string("about", "One sentence: what it does for the user", required = true)
            objectArray("inputs", "What the caller hands in", required = true) {
                string("name", "Lowercase name", required = true)
                string("about", "What it is", required = true)
                string("type", "Its kind", required = true, enum = OwnToolRules.TYPES.toList())
                boolean("needed", "false when it may be left out")
            }
            stringArray("may", "Phone tools the code uses; empty when it only calculates", required = true)
            string("code", "Defines run(input, phone)", required = true)
            string("check", "Defines check(input, output)", required = true)
            objectArray("samples", "Trial jobs", required = true) {
                string("name", "What kind of job it is, in a few general words", required = true)
                jsonObject("input", "The inputs of this job", required = true)
                jsonObject("answers", "By reading tool: the text it answers in this trial")
            }
        },
    ) {
    override suspend fun run(
        args: Args,
        ctx: ToolContext,
    ): ToolResult {
        val tool =
            OwnTool(
                id = args.reqStr("id"),
                name = args.reqStr("name").trim(),
                about = args.reqStr("about").trim(),
                inputs = args.jsonArray("inputs").orEmpty().map { OwnToolForm.input(it) },
                may = args.jsonArray("may").orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
                code = args.reqStr("code"),
                check = args.reqStr("check"),
            )
        val samples = args.jsonArray("samples").orEmpty().map { OwnToolForm.sample(it) }
        val problem =
            OwnToolRules.problem(tool)
                ?: "give $MIN_SAMPLES to $MAX_SAMPLES samples".takeIf { samples.size !in MIN_SAMPLES..MAX_SAMPLES }
        if (problem != null) return ToolResult("Not proposed: $problem.", Effect.FAILED)
        val original = store.find(tool.id)?.live
        val previous = original?.examples.orEmpty()
        val cases = (previous + samples).distinctBy { it.input to it.answers }
        val tries = runner.tryOut(tool, if (previous.isEmpty()) samples else cases)
        val failed = tries.filter { !it.ok }
        if (failed.isNotEmpty()) {
            val rows = failed.joinToString("\n") { "- ${it.name}: ${it.why}" }
            return ToolResult("Not proposed: ${failed.size} of ${tries.size} samples failed. Nothing on the phone was touched.\n$rows", Effect.FAILED)
        }
        if (store.find(tool.id)?.live != original) return ToolResult("Active version changed during trials. Try again.", Effect.FAILED)
        store.propose(tool.copy(tries = tries, examples = samples))?.let { return ToolResult("Not proposed: $it.", Effect.FAILED) }
        return ToolResult(
            "All ${tries.size} samples passed. \"${tool.name}\" (id ${tool.id}) now waits for the user's approval on a card the app shows in the chat " +
                "(also in Settings › Thinking › My own tools); it cannot be used before that. Say in one sentence what it does and end your turn; " +
                "once the user says yes you are told to go on.",
            Effect.CHANGED,
        )
    }
}
