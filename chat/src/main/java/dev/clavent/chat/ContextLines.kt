package dev.clavent.chat

import dev.clavent.memory.MemoryRecall

/** A message without the "[Bağlam: …]" lines the app puts in front of it (project line, app line; any order). */
fun withoutContext(message: String): String {
    var rest = message
    while (rest.startsWith("[Bağlam:") && rest.contains("]\n")) rest = rest.substringAfter("]\n")
    // Spec 2026-12-06: the voice-mode instruction travels to the model but is not the user's words.
    return rest.substringBefore(VOICE_MODE_MARK)
}

/** Where [dev.clavent.assistant.VoiceNarration.prefix] starts its instruction. */
const val VOICE_MODE_MARK = "\n\n(Voice mode:"

/** Older retries wrapped the entire previous turn. Peel only leading recall blocks, never quoted text. */
fun retryPrompt(message: String): String {
    val plan = if (message.startsWith("/plan ")) "/plan " else ""
    var rest = message.removePrefix(plan)
    while (true) {
        // A fresh send reapplies the owner gate. Keep screen context and voice instructions on the request.
        val prefix = withoutContext(rest)
        if (!prefix.startsWith(MemoryRecall.HEADER + "\n- ")) return plan + rest
        // Legacy turns without a boundary cannot be safely replayed.
        val boundary = rest.indexOf("\n\n", rest.indexOf(MemoryRecall.HEADER))
        if (boundary < 0) return ""
        rest = rest.substring(boundary + 2)
    }
}

/** Keep the original prompt on the turn for the model and diagnostics. */
fun displayPrompt(message: String): String {
    val request = retryPrompt(message)
    val plan = if (request.startsWith("/plan ")) "/plan " else ""
    return plan + withoutContext(request.removePrefix(plan))
}
