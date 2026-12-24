package dev.clavent.automation

/** Pure input model for a small sequential batch. Each non-blank line is one item. */
data class BatchDraft(
    val name: String,
    val prompt: String,
    val itemsText: String,
    val allowedTools: List<String> = emptyList(),
) {
    fun items(): List<String> = itemsText.lineSequence().map(String::trim).filter(String::isNotEmpty).take(BatchLimits.MAX_ITEMS).toList()

    fun valid(): Boolean =
        name.isNotBlank() && prompt.isNotBlank() && items().isNotEmpty() &&
            items().all { it.length <= BatchLimits.MAX_ITEM_CHARS } && prompt.length <= BatchLimits.MAX_PROMPT_CHARS
}

fun buildBatchPrompt(
    template: String,
    item: String,
): String = if (template.contains("{item}")) template.replace("{item}", item) else "$template\n\n$item"

object BatchLimits {
    const val MAX_ITEMS = 50
    const val MAX_ITEM_CHARS = 2_000
    const val MAX_PROMPT_CHARS = 20_000
}
