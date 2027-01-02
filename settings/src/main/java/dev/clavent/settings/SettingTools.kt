package dev.clavent.settings

import dev.clavent.engine.Crew
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.serialization.json.JsonObject
import java.time.Instant

/** What the chat may do to a whole agent; the app answers, because Vadeli keeps its own rules. */
interface CrewHand {
    /** Null = done, else why not. */
    fun lock(owner: String): String?

    fun pause(owner: String): String?

    /** Puts the newest change of the agent's area back. */
    fun undo(owner: String): String?

    /** Lines about changes kept elsewhere (Vadeli). */
    fun more(owner: String): List<String> = emptyList()
}

/** ADR-0131: the agents' own settings in the chat. [ask] is a card only the user can answer, whatever approval mode is on. */
fun settingTools(
    book: SettingBook,
    hand: CrewHand,
    ask: suspend (String) -> Boolean,
): List<PhoneTool> = listOf(ReadSettings(book, hand), ChangeSetting(book, ask), ControlCrew(book, hand, ask))

private const val GROUP = "crew"

/** ADR-0154: which change a step of the chat made; the card reads the rest from the book, never from the words. */
object SettingChanged {
    // The letter keeps an id of digits alone from being masked as a code.
    private const val MARK = "SETTING_CHANGE n"

    internal fun line(change: SettingChange) = MARK + change.id

    fun read(
        tool: String,
        result: String?,
    ): String? =
        if (tool.substringAfterLast("__") != ChangeSetting.NAME) {
            null
        } else {
            result?.lineSequence()?.firstOrNull { it.startsWith(MARK) }?.removePrefix(MARK)?.trim()?.takeIf { it.matches(Regex("[0-9a-f]{8}")) }
        }
}

private class ReadSettings(
    private val book: SettingBook,
    private val hand: CrewHand,
) : SimpleTool(
        "crew_settings",
        GROUP,
        Risk.READ,
        "The technical settings each agent of the crew looks after: value, allowed values, lock, and who changed it last, " +
            "when and why. Use it to answer \"why did you set it like this?\". What is not listed belongs to the user.\nPolicy: runs directly.",
        { string("agent", "Only this agent's settings, by id", enum = Crew.all.map { it.id }) },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val agent = args.str("agent")
        val lines =
            book.settings.filter { agent == null || it.owner == agent }.map { s ->
                val last = book.last(s.key)
                listOfNotNull(
                    "${s.key} = ${s.read()} (${s.owner}) ${s.about}",
                    "allowed: ${s.allowed}",
                    "only lower without the user's card".takeIf { s.reach == SettingReach.LESS },
                    "only when the user asks".takeIf { s.reach == SettingReach.ASKED },
                    "LOCKED by the user".takeIf { book.locked(s.key) },
                    last?.let {
                        "last: ${it.old} -> ${it.new} by ${it.by} at ${Instant.ofEpochMilli(it.at)}, because: ${it.reason}" + (
                            it.until?.let {
                                    u ->
                                ", until ${Instant.ofEpochMilli(u)}"
                            } ?: ""
                        )
                    },
                ).joinToString("; ")
            } + agent?.let(hand::more).orEmpty()
        val bad = if (book.readable()) emptyList() else listOf("The record is unreadable: nothing can be changed until the user resets it.")
        return ToolResult((bad + lines).joinToString("\n").ifEmpty { "This agent has no settings of its own." }, Effect.NO_CHANGE)
    }
}

private class ChangeSetting(
    private val book: SettingBook,
    private val ask: suspend (String) -> Boolean,
) : SimpleTool(
        NAME,
        GROUP,
        Risk.WRITE,
        "Change one setting of Clavent from crew_settings on behalf of the agent it belongs to: summaries, notifications, goals, " +
            "theme, tone, reading aloud and the like. It is in force at once, kept with " +
            "its reason, and can be put back. Give hours when it is only for a time. The user sees the old and the new value with a button " +
            "to take it back. It never touches accounts, permissions, approval rules, spending limits or the user's locks.\nPolicy: may ask.",
        {
            string("key", "Exact key from crew_settings", required = true)
            string("value", "New value, one of the allowed ones", required = true)
            string("reason", "One short sentence in the user's language: why this is better", required = true)
            integer("hours", "Give the old value back by itself after this many hours (1 to 720)")
            boolean("asked_by_user", "true only when the user asked for this very change in this chat")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val key = args.reqStr("key")
        val value = args.reqStr("value").trim()
        val reason = args.reqStr("reason")
        val hours = args.int("hours")
        val asked = args.bool("asked_by_user") == true
        var out = book.set(key, value, reason, hours, asked)
        if (out is SettingBook.Outcome.Refused && out.needsUser) {
            val now = book.setting(key)?.read()
            if (!ask("$key: $now → $value\n$reason")) return ToolResult("The user did not allow $key = $value.", Effect.NEEDS_USER)
            out = book.set(key, value, reason, hours, asked, allowed = true)
        }
        return when (out) {
            is SettingBook.Outcome.Done -> ToolResult("${out.change.key}: ${out.change.old} -> ${out.change.new}, read back and in force.\n${SettingChanged.line(out.change)}", Effect.CHANGED)
            is SettingBook.Outcome.Refused -> ToolResult("REFUSED: ${out.why}", if (out.why.endsWith("(no change)")) Effect.NO_CHANGE else Effect.FAILED)
        }
    }

    companion object {
        const val NAME = "crew_setting_change"
    }
}

private class ControlCrew(
    private val book: SettingBook,
    private val hand: CrewHand,
    private val ask: suspend (String) -> Boolean,
) : SimpleTool(
        "crew_control",
        GROUP,
        Risk.WRITE,
        "What the user says about an agent's own work: undo (\"go back to how it was\"), lock (\"do not change this\"), pause " +
            "(\"stop this job\"). With key it is about that one setting, otherwise about the whole agent. unlock shows the user a " +
            "card. Only on the user's word, never on your own. What already left the phone cannot be undone here.\nPolicy: may ask.",
        {
            string("action", "What the user wants", required = true, enum = listOf("undo", "lock", "unlock", "pause"))
            string("agent", "The agent's id; not needed with key", enum = Crew.all.map { it.id })
            string("key", "One setting from crew_settings")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val action = args.reqStr("action")
        val key = args.str("key")
        val owner = key?.let { book.setting(it)?.owner ?: return failed("there is no setting $it") } ?: args.str("agent") ?: return failed("name the agent or the setting")
        val wrong =
            when (action) {
                "undo" -> if (key == null) hand.undo(owner) else undo(key)
                "lock" -> if (key == null) hand.lock(owner) else "the lock could not be kept".takeUnless { book.lock(key, true) }
                "pause" -> hand.pause(owner)
                else ->
                    when {
                        key == null -> "only the user opens a whole agent: on its card, or with /agent $owner unlock"
                        !ask("$key: unlock") -> return ToolResult("The user kept $key locked.", Effect.NEEDS_USER)
                        else -> "the lock could not be changed".takeUnless { book.lock(key, false) }
                    }
            }
        return if (wrong == null) ToolResult("Done: $action ${key ?: owner}.", Effect.CHANGED) else failed(wrong)
    }

    private fun undo(key: String): String? {
        val last = book.last(key) ?: return "nothing was changed here"
        return (book.undo(last) as? SettingBook.Outcome.Refused)?.why
    }

    private fun failed(why: String) = ToolResult("REFUSED: $why", Effect.FAILED)
}

/**
 * An older tool that writes settings of the book in its own way ([tool]), held to the same locks and written down.
 * [owner]'s lock refuses it before it starts; a setting locked alone goes back to what it was.
 */
class BookedTool(
    private val tool: PhoneTool,
    private val book: SettingBook,
    private val owner: String,
    private val keys: () -> List<String>,
    private val ownerLocked: () -> Boolean,
    private val reads: (JsonObject) -> Boolean = { false },
) : PhoneTool by tool {
    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        if (reads(args)) return tool.execute(args, ctx)
        if (ownerLocked()) return ToolResult("REFUSED: the user locked $owner; only the user unlocks it", Effect.FAILED)
        val (out, back) = book.watch(tool.name, keys()) { tool.execute(args, ctx) }
        return if (back.isEmpty()) out else out.copy(text = out.text + "\nPut back, because the user locked it or chose less: ${back.joinToString()}. crew_setting_change can ask the user for more.")
    }
}
