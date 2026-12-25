package dev.clavent.live

import dev.clavent.assistant.VoiceNarration
import java.util.Locale

/** Short spoken orders the phone obeys by itself, without asking a model. Only a take that is nothing else counts. */
enum class LiveWord { STOP, TAKE, GIVE, SHOW }

object LiveWords {
    private val TAKE = setOf("devral", "ben devralıyorum", "devralıyorum", "bana ver", "telefonu bana ver", "take over")
    private val GIVE = setOf("geri ver", "geri veriyorum", "al telefonu", "telefon sende", "sende", "give it back", "it is yours")
    private val GO_ON = setOf("devam et", "devam", "sürdür", "go on")
    private val SHOW = setOf("göster", "bana göster", "öne al", "ekranı göster", "show me")

    /** "Devam et" gives the phone back only while the user has it ([taken]); otherwise it is a request like any other. */
    fun of(
        heard: String,
        taken: Boolean,
    ): LiveWord? {
        val words =
            heard
                .lowercase(Locale.forLanguageTag("tr"))
                .replace(Regex("[^\\p{L}\\s]"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
        return when {
            VoiceNarration.isStop(heard) -> LiveWord.STOP
            words in TAKE -> LiveWord.TAKE
            words in GIVE || (taken && words in GO_ON) -> LiveWord.GIVE
            words in SHOW -> LiveWord.SHOW
            else -> null
        }
    }
}
