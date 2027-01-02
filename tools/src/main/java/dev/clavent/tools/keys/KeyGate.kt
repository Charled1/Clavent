package dev.clavent.tools.keys

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.TaskCalls
import dev.clavent.tools.comms.PermissionDeclines
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.JsonObject

/** Where a key belongs: an account or a service the app knows. Never the key itself. */
data class KeyPlace(val id: String, val name: String, val has: Boolean)

/** What the app keeps keys for. */
interface KeyPlaces {
    suspend fun all(): List<KeyPlace>

    /** The place whose key this call cannot do without; null when nothing is missing. */
    suspend fun missing(
        tool: String,
        args: JsonObject,
    ): KeyPlace?
}

/** ADR-0155: a missing key is asked for in the chat, on a card the app draws; the key goes from that card to the vault and nowhere else. */
object KeyGate {
    private val LINE = Regex("""^KEY_CARD (new )?([a-z_]+(?:\.[a-z0-9_-]+)?):""")

    /** [again]: there is a key, and the user wants another one in its place. */
    data class Ask(val place: String, val again: Boolean)

    /** The card a finished step is waiting for; null for any other result. */
    fun cardOf(result: String): Ask? = LINE.find(result)?.let { Ask(it.groupValues[2], it.groupValues[1].isNotEmpty()) }

    /** The step stopped at a missing key, before it touched anything. */
    fun onlyMissing(result: String): Boolean = cardOf(result) != null || result.startsWith("KEY_DECLINED:") || result.startsWith("KEY_MISSING:")

    fun declineKey(place: String): List<String> = listOf("key:$place")

    fun cardText(
        place: KeyPlace,
        again: Boolean = false,
    ): String =
        "KEY_CARD ${if (again) "new " else ""}${place.id}: ${place.name} ${if (again) "gets a new key" else "has no key yet"}. The app now shows a card in the chat where the user puts it. " +
            "Say in one short sentence what it is for and end your turn. Never ask for a key in the chat and do not send the user to Settings. " +
            "Once it is there you are told to go on. If you work for another agent, tell it to call key_ask with place ${place.id}."

    /** Asked before the user is asked whether the tool may run. Only a chat can draw the card; any other caller gets the tool's own answer. */
    suspend fun lacking(
        places: KeyPlaces,
        declines: PermissionDeclines,
        tool: String,
        args: JsonObject,
    ): String? {
        if (currentCoroutineContext()[TaskCalls.Patient] == null) return null
        val place = places.missing(tool.substringAfterLast("__"), args) ?: return null
        if (declines.declinedToday(declineKey(place.id))) {
            return "KEY_DECLINED: the user did not want to give a key for ${place.name} today. Do not ask again unless they bring it up; say what you cannot do without it."
        }
        return cardText(place)
    }
}

/** The agent's way to bring that card itself, when the user wants something connected or a key no longer works. */
class KeyAskTool(
    private val places: KeyPlaces,
) : SimpleTool(
        NAME,
        "apps",
        Risk.READ,
        "Connect an account or a service that needs a key or password: Binance, a model service (also for pictures and video), an API service, the user's " +
            "mailbox. Shows a card in the chat where the user enters it; you never see it. Without place it lists the places and whether each has a key. " +
            "Use it when the user asks to connect one, when a key is missing, or with again=true when a service refuses the key.\nPolicy: runs directly.",
        {
            string("place", "Id from the list, e.g. binance, mail, model.openai")
            boolean("again", "true to put a new key in the place of the one that is there")
        },
        needsUnlock = false,
    ) {
    override suspend fun run(args: Args): ToolResult {
        val all = places.all()
        val asked = args.str("place")?.trim()?.ifEmpty { null } ?: return ToolResult(list(all), Effect.NO_CHANGE)
        val place = all.firstOrNull { it.id == asked } ?: return ToolResult("There is no place $asked. " + list(all), Effect.FAILED)
        val again = args.bool("again") == true && place.has
        return when {
            currentCoroutineContext()[TaskCalls.Grant] != null ->
                ToolResult("KEY_MISSING: nobody is here to enter a key for ${place.name}. Say what you could not do.", Effect.NEEDS_USER)
            place.has && !again -> ToolResult("${place.name} already has a key. Go on, or call again with again=true if it no longer works.", Effect.NO_CHANGE)
            else -> ToolResult(KeyGate.cardText(place, again), Effect.NEEDS_USER)
        }
    }

    private fun list(all: List<KeyPlace>) = all.joinToString("\n", "Places:\n") { "${it.id}: ${it.name}, ${if (it.has) "has a key" else "no key"}" }

    companion object {
        const val NAME = "key_ask"
    }
}
