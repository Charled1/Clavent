package dev.clavent.mcp

/**
 * The live phone-tool registry's risk by name, published by [ToolRegistry] once it builds its tools.
 * Settings (the skill library preview) reads it to grade a skill by the tools it names; until a handler
 * exists every name is ungraded (null), which fails closed rather than guessing a risk.
 */
object ToolRisks {
    @Volatile
    var provider: (String) -> Risk? = { null }

    fun riskOf(name: String): Risk? = provider(name)
}
