package dev.clavent.owntool

import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolRegistry
import dev.clavent.mcp.ToolResult
import dev.clavent.memory.PendingOpen
import dev.clavent.tools.own.OwnInput
import dev.clavent.tools.own.OwnPhone
import dev.clavent.tools.own.OwnTool
import dev.clavent.tools.own.OwnToolRunner
import dev.clavent.tools.own.OwnToolStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.io.File

/** The agent's own tools (ADR-0109) on this phone: their shelves, the runner, and the ones that come with the app. */
class OwnTools(private val context: ClaventApp) {
    val store = OwnToolStore(File(context.filesDir, "own-tools"))
    val runner = OwnToolRunner(store, AndroidOwnSandbox(context), LivePhone)

    /** Writes a tool while the phone charges at night. */
    val night by lazy { OwnToolNight(context, store, runner) }

    /** A tool that works, shown to the night's writer as a model for the form. */
    internal fun example(): String = SEEDS.first().let { s -> listOf("tool.json", "run.js", "check.js").joinToString("\n\n") { file(s, it) } }

    /** The version of one of its tools a card, a notice or a line points at. */
    val open = PendingOpen()

    /** Puts the tools that come with the app in front of the user, once; they need the same yes as any other. */
    fun offerSeeds() {
        store.all()
        store.offer(SEEDS.map(::seed))
    }

    private fun seed(seed: Seed): OwnTool {
        return seedTool(file(seed, "tool.json"), file(seed, "run.js"), file(seed, "check.js"), context.getString(seed.name), context.getString(seed.about))
    }

    private fun file(
        seed: Seed,
        name: String,
    ) = context.assets.open("own-tools/${seed.id}/$name").bufferedReader().use { it.readText() }

    private class Seed(
        val id: String,
        val name: Int,
        val about: Int,
    )

    /** Every call goes the way the chat's own calls go: the handler, the policy engine, the audit log. */
    private object LivePhone : OwnPhone {
        override fun risk(tool: String): Risk? = ToolRegistry.liveHandler?.riskOf(tool)

        override suspend fun call(
            tool: String,
            args: JsonObject,
        ): ToolResult = ToolRegistry.liveHandler?.call(tool, args) ?: ToolResult("the phone tools are not ready", Effect.FAILED)
    }

    private companion object {
        val SEEDS =
            listOf(
                Seed("fis-bolen", R.string.own_seed_bill, R.string.own_seed_bill_about),
                Seed("bos-saatler", R.string.own_seed_free, R.string.own_seed_free_about),
            )
    }
}

internal fun seedTool(
    json: String,
    code: String,
    check: String,
    name: String,
    about: String,
): OwnTool {
    val o = Json.parseToJsonElement(json) as JsonObject

    fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
    return OwnTool(
        id = o.text("id"),
        name = name,
        about = about,
        inputs =
            (o["inputs"] as JsonArray).map { it as JsonObject }.map {
                OwnInput(it.text("name"), it.text("about"), it.text("type"), (it["needed"] as? JsonPrimitive)?.booleanOrNull ?: true)
            },
        may = (o["may"] as JsonArray).map { (it as JsonPrimitive).content },
        code = code,
        check = check,
    )
}
