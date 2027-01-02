package dev.clavent.github

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException

/** The words of the card the user answers before anything becomes public. */
interface ContributionWords {
    fun title(p: Prepared): String

    fun detail(p: Prepared): String
}

fun contributionTools(
    desk: Contributions,
    words: ContributionWords,
    io: CoroutineDispatcher = Dispatchers.IO,
): List<PhoneTool> =
    listOf(
        object : SimpleTool(
            "contribute_offer",
            "github",
            Risk.SENSITIVE,
            """
            Offers a fix for Clavent itself to the project as a draft pull request from the user's own GitHub account. The user
            sees every line first and only their yes sends it; the owner decides whether it goes in, never you. One fix at a
            time. Never put names, records, keys, screenshots or anything of the user's into it. Files of the version, the
            signature, releases and permissions are refused. Do not say it is ready before contribute_check says green.
            Policy: always asks.
            """.trimIndent(),
            {
                string("title", "One line in English: what it fixes", required = true)
                string("why", "In English: what went wrong, what changes, how it was tried", required = true)
                objectArray("edits", "The changes", required = true) {
                    string("path", "File inside the project", required = true)
                    string("find", "Text that stands there exactly once; leave out for a new file")
                    string("put", "What takes its place", required = true)
                }
                string("not_same_as", "Numbers of similar open work you read and that is something else, e.g. 12,15")
            },
        ) {
            override suspend fun run(
                args: Args,
                ctx: ToolContext,
            ): ToolResult =
                guarded(io) {
                    val edits =
                        args.jsonArray("edits").orEmpty().map { e ->
                            val o = e as? JsonObject ?: throw Refused("edits holds something else than changes")

                            fun s(n: String) = (o[n] as? JsonPrimitive)?.contentOrNull
                            Edit(s("path") ?: throw Refused("a change names no path"), s("find").orEmpty(), s("put") ?: throw Refused("a change says nothing to put"))
                        }
                    val others = Regex("""\d+""").findAll(args.str("not_same_as").orEmpty()).mapNotNull { it.value.toIntOrNull() }.toSet()
                    val ready = desk.prepare(Proposal(args.reqStr("title").trim(), args.reqStr("why").trim(), edits, others))
                    // No mode and no earlier yes answers this one: it becomes public under the user's name.
                    val yes = withContext(TaskCalls.UserOnly()) { ctx.requestApproval(words.title(ready), words.detail(ready)) }
                    if (!yes) return@guarded ToolResult("The user did not send it. Nothing left the phone.", Effect.NEEDS_USER)
                    val sent = desk.send(ready)
                    ToolResult("Draft pull request #${sent.number}: ${sent.url}. The project's tests decide next; ask contribute_check. The owner merges, not you.", Effect.CHANGED)
                }
        },
        object : SimpleTool(
            "contribute_check",
            "github",
            Risk.READ,
            "Says how the project's own tests see a pull request sent with contribute_offer.\nPolicy: runs directly.",
            { integer("number", "Number of the pull request", required = true) },
        ) {
            override suspend fun run(args: Args): ToolResult =
                guarded(io) {
                    val said =
                        when (desk.checks(args.int("number") ?: throw Refused("number is missing"))) {
                            Checks.NONE -> "No test has run on it yet. It is not ready."
                            Checks.RUNNING -> "The tests are still running. It is not ready."
                            Checks.RED -> "A test failed. It is not ready."
                            Checks.GREEN -> "All tests are green. It is ready for the owner to look at."
                        }
                    ToolResult(said, Effect.NO_CHANGE)
                }
        },
    )

private suspend fun guarded(
    io: CoroutineDispatcher,
    body: suspend () -> ToolResult,
): ToolResult =
    try {
        withContext(io) { body() }
    } catch (e: Refused) {
        ToolResult(e.message.orEmpty(), Effect.FAILED)
    } catch (e: IOException) {
        ToolResult("GitHub did not answer as expected: ${e.message}. If a request was being sent, look on GitHub before trying again.", Effect.UNKNOWN)
    }
