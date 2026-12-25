package dev.clavent.ui.chat

import android.content.pm.ApplicationInfo
import java.util.Locale

/**
 * Turkish-aware typing match (COMPOSE-SPEC §7): the text is lowered with tr-TR rules, the longest
 * matching alias wins (ties go to the first app), and when nothing matches directly the search is
 * retried on ASCII-folded text so "fotograf" still finds "Fotoğraflar". Production aliases are the
 * app's own label, its first word and the prototype intent aliases.
 */
object AtlasMatch {
    // Ordered by the design's fallback ranking. Only installed apps participate.
    private val categories =
        listOf(
            listOf("Mesajlar", "Messages", "mesaj"),
            listOf("Fotoğraflar", "Photos", "fotoğraf", "foto"),
            listOf("Takvim", "Calendar", "takvim", "toplantı"),
            listOf("Notlar", "Notes", "notlar", "alışveriş listesi"),
            listOf("Müzik", "Music", "müzik", "çalma listesi"),
            listOf("Haritalar", "Maps", "harita", "yol"),
            listOf("Posta", "Mail", "posta", "gelen kutu"),
            listOf("Dosyalar", "Files", "dosya", "fatura"),
            listOf("Saat", "Clock", "saat", "alarm"),
            listOf("Kamera", "Camera", "kamera", "belge tara"),
            listOf("Hava Durumu", "Weather", "hava", "yağmur"),
            listOf("Hesap Makinesi", "Calculator", "hesap makinesi", "hesap", "kdv"),
            listOf("Kişiler", "Contacts", "kişiler", "elif", "numara"),
            listOf("Tarayıcı", "Browser", "tarayıcı", "tren bileti"),
            listOf("Video", "Video", "video", "maç"),
            listOf("Ses Kaydı", "Recorder", "ses kaydı", "ses"),
            listOf("Telefon", "Phone", "telefon", "annemi ara"),
            listOf("Sağlık", "Health", "sağlık", "adım", "nabız"),
            listOf("Çeviri", "Translate", "çeviri", "çevir", "ingilizce"),
            listOf("Podcast", "Podcast", "podcast", "bülten"),
            listOf("Ev", "Home", "salon ışığı", "ev"),
            listOf("Oyunlar", "Games", "oyun", "satranç"),
            listOf("Ayarlar", "Settings", "ayarlar", "wi-fi", "wifi"),
            listOf("Ulaşım", "Transit", "ulaşım", "havalimanı", "uçuş"),
        )
    private val byLabel =
        buildMap {
            categories.forEachIndexed { index, aliases ->
                aliases.take(2).forEach { put(fold(it), index) }
            }
        }

    fun fallbackRank(label: String): Int =
        byLabel[fold(label).removePrefix("google ")] ?: Int.MAX_VALUE

    // One for each line of [categories].
    private val emojis =
        listOf(
            "💬", "📷", "📅", "📝", "🎵", "🗺️", "✉️", "📁", "⏰", "📸", "⛅", "🧮",
            "👋", "🌐", "🎬", "🎙️", "📞", "❤️", "🔤", "🎧", "🏠", "🎮", "⚙️", "🚇",
        )

    /** What kind of app it is: by its name, else by the [kind] it tells Android. */
    fun emoji(
        label: String,
        kind: Int,
    ): String =
        emojis.getOrNull(fallbackRank(label))
            ?: when (kind) {
                ApplicationInfo.CATEGORY_GAME -> "🎮"
                ApplicationInfo.CATEGORY_AUDIO -> "🎵"
                ApplicationInfo.CATEGORY_VIDEO -> "🎬"
                ApplicationInfo.CATEGORY_IMAGE -> "🎨"
                ApplicationInfo.CATEGORY_SOCIAL -> "💬"
                ApplicationInfo.CATEGORY_NEWS -> "📰"
                ApplicationInfo.CATEGORY_MAPS -> "🗺️"
                ApplicationInfo.CATEGORY_PRODUCTIVITY -> "📌"
                else -> "✨"
            }

    private const val MIN_PREFIX_WORD = 3
    private val WORDS = Regex("[^\\p{L}\\p{N}]+")

    fun find(
        text: String,
        labels: List<String>,
    ): Int {
        if (text.isBlank() || labels.isEmpty()) return -1
        val direct = bestMatch(trLower(text), labels.map { aliasesOf(it, folded = false) })
        return if (direct >= 0) direct else bestMatch(fold(text), labels.map { aliasesOf(it, folded = true) })
    }

    fun trLower(s: String): String = s.lowercase(Locale("tr", "TR"))

    fun fold(s: String): String =
        trLower(s)
            .replace("ı", "i")
            .replace("ş", "s")
            .replace("ğ", "g")
            .replace("ü", "u")
            .replace("ö", "o")
            .replace("ç", "c")
            .replace("â", "a")
            .replace("î", "i")
            .replace("û", "u")

    private fun aliasesOf(
        label: String,
        folded: Boolean,
    ): List<String> {
        val base = if (folded) fold(label) else trLower(label)
        val first = base.split(WORDS).firstOrNull { it.isNotEmpty() }.orEmpty()
        val category = categories.getOrNull(fallbackRank(label)).orEmpty()
        val aliases = category.map { if (folded) fold(it) else trLower(it) }
        return (listOf(base, first) + aliases).filter { it.isNotEmpty() }.distinct()
    }

    private fun bestMatch(
        text: String,
        aliases: List<List<String>>,
    ): Int {
        var best = -1
        var bestScore = 0
        aliases.forEachIndexed { i, appAliases ->
            val score = score(text, appAliases)
            if (score > bestScore) {
                bestScore = score
                best = i
            }
        }
        return best
    }

    private fun score(
        text: String,
        aliases: List<String>,
    ): Int = aliases.maxOfOrNull { aliasScore(text, it) } ?: 0

    private fun aliasScore(
        text: String,
        alias: String,
    ): Int {
        if (text.contains(alias)) return alias.length
        var best = 0
        for (word in text.split(WORDS)) {
            if (word.length >= MIN_PREFIX_WORD && alias.startsWith(word)) best = maxOf(best, word.length)
        }
        return best
    }
}
