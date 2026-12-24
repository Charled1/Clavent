package dev.clavent.voice

object VoicePolicy {
    const val MAX_SPEECH_CHARS = 1_200

    /** Plain speech text: keep words, drop Markdown syntax and fenced code the TTS would read aloud. */
    fun spokenText(markdown: String): String =
        markdown
            .replace(Regex("```[\\s\\S]*?```"), " ")
            .replace(Regex("!\\[[^]]*]\\([^)]*\\)"), " ")
            .replace(Regex("\\[([^]]+)]\\([^)]*\\)"), "$1")
            .replace(Regex("[*_`#>~|]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX_SPEECH_CHARS)

    /** Turkish first, then the device default if that voice exists; otherwise the engine's own default stays. */
    fun preferredLanguage(
        available: Set<String>,
        default: String? = null,
    ): String =
        when {
            "tr-TR" in available -> "tr-TR"
            "tr" in available -> "tr"
            else -> default?.trim().orEmpty().takeIf { it.isNotBlank() && it in available } ?: ""
        }
}
