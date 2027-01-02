package dev.clavent.setup

import dev.clavent.engine.ProviderSpec

/**
 * The service somebody who has none is led to (ADR-0124): Google's Gemini, which starts free of charge with a Google
 * account. Only the key page's address, the service's own address and the models that were free on 2026-12-26 are known
 * here; which of them the key really opens is asked from the service itself.
 */
object FirstModel {
    const val ID = "google"
    const val KEY_PAGE = "https://aistudio.google.com/apikey"

    /** So many models are tried before giving up. */
    const val TRIES = 4

    private const val BASE = "https://generativelanguage.googleapis.com/v1beta/openai"
    private const val KEY_SHORTEST = 20
    private const val KEY_LONGEST = 300
    private val FREE_FIRST = listOf("gemini-3.8-flash", "gemini-3.6-flash", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-flash-latest")
    private val OTHER_WORK =
        listOf("tts", "image", "banana", "embedding", "live", "audio", "transcribe", "translate", "decision", "robotics", "computer", "veo")

    fun spec(models: List<String> = FREE_FIRST) = ProviderSpec(ID, "Google Gemini", BASE, ProviderSpec.API_CHAT, models.ifEmpty { FREE_FIRST }, vision = true)

    /**
     * What answers when [model] is busy and the user named no backup: the other free models of the same service, with
     * the same key, so nothing goes to a company the user did not choose. Another service gets no such stand-in.
     */
    fun standIns(
        provider: String,
        model: String,
        known: List<String>,
    ): List<String> = if (provider != ID) emptyList() else known.map(::bare).let { k -> FREE_FIRST.filter { it in k && it != bare(model) } }

    /** Google lists its models as "models/…" in places; everywhere else they go by the bare name. */
    fun bare(model: String): String = model.removePrefix("models/")

    /** The models of a list that can hold a talk. */
    fun talkers(listed: List<String>): List<String> = listed.map(::bare).filter { id -> id.startsWith("gemini-") && OTHER_WORK.none { it in id } }.distinct()

    /** Which models to try, the free ones first; what is not known to be free but light comes after them. */
    fun toTry(listed: List<String>): List<String> {
        val talk = talkers(listed)
        return (FREE_FIRST.filter { it in talk } + talk.filter { "flash" in it }.sortedDescending()).distinct().take(TRIES)
    }

    /** The key in what was pasted; null when it is plainly something else (a sentence, a web address, nothing). */
    fun keyIn(pasted: String?): String? =
        pasted?.trim()?.takeIf { text ->
            text.length in KEY_SHORTEST..KEY_LONGEST && text.none { it.isWhitespace() || it.isISOControl() } && "://" !in text
        }
}
