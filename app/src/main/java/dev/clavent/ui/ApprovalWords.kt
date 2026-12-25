package dev.clavent.ui

import dev.clavent.R
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.GrantSpan
import dev.clavent.ui.chat.StepText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** An approval as a person would ask it: one question, and either the exact text that goes out or what it is about. */
internal data class ApprovalWords(
    /** The asker's own question; null when [ask] has to say it. */
    val title: String?,
    val ask: Int,
    val arg: String?,
    /** What the other side will see, exactly. */
    val outgoing: String?,
    /** What the step is about when nothing is sent. */
    val about: String?,
    /** The request's own fields, name and value, when it came as data. */
    val given: List<Pair<String, String>>,
    /** The request as it came, when it is data rather than words. */
    val raw: String?,
)

/** A title the policy built from the tool's name; it says nothing to a person. */
private val named = Regex("""^(Orion|Clavent): """)
private const val GIVEN_MAX = 6

/** The place of a thing on the screen, an id of the app's own: never the word that is tapped or typed. */
internal const val NODE = "node"

internal fun approvalToolName(tool: String): String = tool.substringAfterLast("__").removePrefix("dsh_").lowercase()

/** Whether a yes sends something to somebody. Reading messages or a call log is not sending. */
internal fun approvalSends(
    tool: String,
    action: String?,
): Boolean = approvalToolName(tool).let { "reply" in it || "send" in it || (action == "SEND" && it == "screen_type") }

internal fun approvalWords(p: ApprovalCenter.Pending): ApprovalWords {
    val name = approvalToolName(p.tool)
    val body = p.detail.trim().let { if (it.startsWith(p.tool)) it.removePrefix(p.tool).trim() else it.removePrefix(name).trim() }
    val data = if (body.startsWith("{")) runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() else null
    val structured = data != null || ApprovalLook.looksLikeData(body)
    val sends = approvalSends(p.tool, p.scope?.action)
    val outgoing = if (sends) data?.text("text") ?: data?.text("message") ?: body.takeUnless { structured || it.isBlank() } else null
    val own = p.title.takeUnless { it.isBlank() || named.containsMatchIn(it) }
    val app = (p.scope?.pkgLabel ?: p.scope?.pkg)?.takeIf { it.isNotBlank() }
    val (ask, arg) = question(name, ApprovalLook.kind(p.tool), sends, app, data?.let { StepText.arg(JsonObject(it - NODE).toString()) })
    val about =
        when {
            outgoing != null -> null
            structured -> null
            else -> body
        }
    val given = if (data == null || outgoing != null) emptyList() else data.fields(except = arg.takeIf { own == null })
    return ApprovalWords(own, ask, arg, outgoing, about?.takeIf { it.isNotBlank() }, given, p.detail.takeIf { structured })
}

private fun question(
    name: String,
    kind: ApprovalKind,
    sends: Boolean,
    app: String?,
    arg: String?,
): Pair<Int, String?> {
    val word = arg?.takeIf { it.any(Char::isLetter) }

    fun either(
        with: Int,
        without: Int,
    ) = if (word == null) without to null else with to word
    return when {
        sends -> if (app == null) R.string.ask_send to null else R.string.ask_send_on to app
        name == "screen_tap" -> either(R.string.ask_tap_of, R.string.ask_tap)
        name == "screen_type" -> either(R.string.ask_type_of, R.string.ask_type)
        name == "app_open" -> either(R.string.ask_open_of, R.string.ask_open)
        name == "screen_do" -> R.string.ask_series to null
        kind == ApprovalKind.MONEY -> R.string.ask_money to null
        kind == ApprovalKind.LOCK -> R.string.ask_lock to null
        kind == ApprovalKind.SYSTEM -> R.string.ask_shell to null
        name.startsWith("calendar_") -> R.string.ask_calendar to null
        name.startsWith("file_") -> R.string.ask_files to null
        else -> R.string.ask_other to null
    }
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.fields(except: String?): List<Pair<String, String>> =
    entries.mapNotNull { (key, value) -> (value as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != except }?.let { key to it } }.take(GIVEN_MAX)

/** The word for a field most requests carry; any other field keeps its own name on the sheet, so nothing is hidden. */
internal fun givenLabel(key: String): Int? =
    when (key.lowercase()) {
        "name" -> R.string.ask_key_name
        "amount", "price", "total" -> R.string.ask_key_amount
        "title" -> R.string.ask_key_title
        "date", "day" -> R.string.ask_key_date
        "time", "at", "at_time" -> R.string.ask_key_time
        "start" -> R.string.ask_key_start
        "end" -> R.string.ask_key_end
        "path", "file" -> R.string.ask_key_file
        "count", "quantity" -> R.string.ask_key_count
        "url", "address" -> R.string.ask_key_address
        "number", "phone" -> R.string.ask_key_number
        "note", "description" -> R.string.ask_key_note
        else -> null
    }

/** What happens the next time: ask again, or one of the ways the card may offer to stop asking. */
internal data class NextTime(
    val span: GrantSpan = GrantSpan.ONCE,
    val quiet: Boolean = false,
)

internal fun nextTimes(card: ApprovalPresentation): List<NextTime> =
    if (card.biometric) {
        emptyList()
    } else {
        (card.options.map { NextTime(it) } + if (card.quietable) listOf(NextTime(quiet = true)) else emptyList()).takeIf { it.size > 1 }.orEmpty()
    }

internal fun nextTimeRes(next: NextTime): Int =
    when {
        next.quiet -> R.string.ask_next_quiet
        next.span == GrantSpan.ONCE -> R.string.ask_next_once
        next.span == GrantSpan.TASK -> R.string.ask_next_task
        next.span == GrantSpan.HOUR -> R.string.ask_next_hour
        else -> R.string.ask_next_always
    }
