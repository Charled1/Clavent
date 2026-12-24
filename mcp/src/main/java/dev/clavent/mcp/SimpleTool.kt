package dev.clavent.mcp

import kotlinx.serialization.json.JsonObject

/** A tool whose arguments are checked against its own schema before [run]; saves each new tool the same boilerplate. */
abstract class SimpleTool(
    override val name: String,
    override val group: String,
    override val risk: Risk,
    override val description: String,
    build: SchemaBuilder.() -> Unit = {},
    override val needsUnlock: Boolean = false,
) : PhoneTool {
    private val built = schema(build)
    override val inputSchema: JsonObject = built.first

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult = run(Args(args, built.second), ctx)

    /** Override this one when the tool needs the call context (approval on the phone). */
    open suspend fun run(
        args: Args,
        ctx: ToolContext,
    ): ToolResult = run(args)

    open suspend fun run(args: Args): ToolResult = throw UnsupportedOperationException("$name implements neither run")
}
