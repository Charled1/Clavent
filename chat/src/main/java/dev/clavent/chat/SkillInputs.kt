package dev.clavent.chat

/** Declarative slots only. No scripts or live tools run during a compatibility check. */
object SkillInputs {
    private val slot = Regex("""\{\{input:([a-zA-Z][a-zA-Z0-9_]{0,39}(?:\|[a-zA-Z][a-zA-Z0-9_]{0,39})*)}}""")

    private fun groups(text: String) = slot.findAll(text).map { it.groupValues[1].split('|') }.distinct().toList()

    fun render(
        text: String,
        values: Map<String, String>,
        wrap: (String) -> String,
    ): String? {
        if ("{{input:" !in text) return text
        if ("{{input:" in slot.replace(text, "") || values.size > 32 || values.values.any { it.length > 512 }) return null
        if (slot.findAll(text).take(65).count() > 64) return null
        val keys = groups(text)
        if (keys.any { names -> names.count { it in values } != 1 }) return null
        return slot.replace(text) { match ->
            val key = match.groupValues[1].split('|').single { it in values }
            wrap(values.getValue(key))
        }
    }

    /** Simulate old and new call signatures, including every retained alias. */
    fun compatible(
        old: String,
        proposed: String,
    ): Boolean {
        val before = groups(old)
        val after = groups(proposed)
        if (before.isEmpty() && after.isEmpty()) return "{{input:" !in proposed
        if (before.size > 32 || after.size > 32 || after.flatten().distinct().size != after.flatten().size) return false
        if (before.isNotEmpty() && (before.size != after.size || before.any { prior -> after.none { it.containsAll(prior) } })) return false
        return listOf(before, after).filter { it.isNotEmpty() }.all { schema ->
            val examples = schema.map { it.first() }.associateWith { "sample_$it" }
            val rendered = render(proposed, examples) { it }
            rendered != null && examples.values.all { it in rendered }
        }
    }
}
