package dev.clavent.automation

/**
 * Fill-in fields of a task prompt: `{name}` is replaced with a value the user gives before the task runs (M-5).
 *
 * The pattern is plain text only — no inline Unicode-class flags (they compile on the JVM but crash Android's
 * ICU engine). Turkish letters are listed explicitly, both cases, instead of relying on `\p{L}` behaving the
 * same on the two engines.
 */
private val FIELD = Regex("[{]([A-Za-z0-9_çğıöşüÇĞİÖŞÜ ]+)[}]")

/** Extracts the {fill-in} field names of a task prompt, in order, deduplicated; empty when there are none. */
fun fillInFields(prompt: String): List<String> =
    FIELD.findAll(prompt)
        .map { it.groupValues[1].trim() }
        .filter { it.isNotEmpty() }
        .toSet() // LinkedHashSet: keeps first-occurrence order.
        .toList()

/** Substitutes each {name} with the value the user gave. A blank name or a missing value leaves the field as-is. */
fun fillIn(
    prompt: String,
    values: Map<String, String>,
): String =
    FIELD.replace(prompt) { match ->
        val name = match.groupValues[1].trim()
        if (name.isEmpty()) match.value else (values[name] ?: match.value)
    }
