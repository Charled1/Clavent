package dev.clavent.automation

/**
 * Tasarım 5 · şablon "Dene": a trial run of a template. Its phone tools are cut to the reading ones, so the task's
 * own allow-list (TaskCalls.verdict) refuses every changing call without a card; each step is also told it is a trial
 * and should say what it would have done. The stored template is not changed.
 */
object TemplateTry {
    const val PREFIX =
        "[DENEME — kuru çalıştırma] Yalnız okuyan işleri yap. Bir şey değiştirecek (mesaj, alarm, emir, dosya, ayar) " +
            "her adımda onu YAPMA; \"şunu yapardım: …\" diye tek satırla yaz.\n"

    fun of(
        t: TaskTemplate,
        readOnly: (String) -> Boolean,
    ): TaskTemplate =
        t.copy(
            id = "try:" + t.id,
            steps = t.steps.map { it.copy(prompt = PREFIX + it.prompt) },
            allowedTools = t.allowedTools.filter { readOnly(it.removePrefix("mcp__phone__")) },
        )
}
