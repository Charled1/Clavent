package dev.clavent.ui.chat

import dev.clavent.chat.StreamParser
import dev.clavent.ui.Markdown
import dev.clavent.ui.MdBlock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** What a tool call was about, for the sentences of [StepVoice]: never raw data, never more of an address than its site. */
object StepText {
    private val address = Regex("""https?://(?:www\.)?([^/\s"'?#:]+)""")

    /** Only the site of an address: the rest of it may say too much. */
    fun site(summary: String): String? = if ("<untrusted" in summary) null else address.find(summary)?.groupValues?.get(1)

    /** The site of a page: from its address, or from a summary that already is only the site. */
    fun page(summary: String): String? = site(summary) ?: arg(summary)?.takeIf { '.' in it && ' ' !in it }

    fun arg(summary: String): String? {
        if ("<untrusted" in summary) return null
        val input = summary.trim().removePrefixIfLabelled()
        val value =
            if (input.startsWith("{")) {
                val obj = runCatching { Json.parseToJsonElement(input) as? JsonObject }.getOrNull()
                StreamParser.summarize(obj).substringAfter(": ")
            } else {
                input
            }
        return value.trim().takeUnless { it.isBlank() || it.contains('{') || it.contains('[') }?.take(48)
    }

    private fun String.removePrefixIfLabelled(): String {
        if (startsWith("{") || startsWith("[")) return this
        return substringAfter(": ").trim()
    }
}

/** A long reply opens with its first paragraph as the result; the rest folds under "Details". */
object ResultFirst {
    private const val MIN_LENGTH = 300
    private const val NUMBERS = 3
    private val number = Regex("""\d+""")

    fun split(text: String): Pair<String, String>? {
        val t = text.trim()
        if (t.length < MIN_LENGTH) return null
        val blocks = Markdown.blocks(t)
        if (blocks.size < 3) return null
        val first = blocks.first() as? MdBlock.Para ?: return null
        if (first.text.trimEnd().endsWith(':')) return null
        val rest = t.substringAfter("\n\n", "").trim()
        if (rest.isEmpty()) return null
        // "Nothing was written." above a list of sums is not the answer: what was asked for stays in sight.
        if (!number.containsMatchIn(first.text) && number.findAll(rest).take(NUMBERS).count() == NUMBERS) return null
        return first.text to rest
    }
}

/** The offer a reply ends with ("…değiştirmek ya da … açmak istersen söyle") as tap-to-send buttons. */
object NextSteps {
    private val tr = Regex("""(?i)(?:^|[.!?]\s+)([^.!?]+?)\s+(?:istersen|isterseniz|ister misin)""")
    private val en = Regex("""(?i)if you(?:'d)? (?:want|like)(?: me)? to ([^,.!?]+)""")
    private val splitTr = Regex("""\s*(?:,|\s+ya da\s+|\s+veya\s+|\s+yahut\s+)\s*""")
    private val splitEn = Regex("""\s*(?:,|\s+or\s+)\s*""")
    private const val MAX = 3

    fun from(text: String): List<String> {
        val last = text.trim().lines().lastOrNull { it.isNotBlank() }?.trim() ?: return emptyList()
        tr.find(last)?.let { m ->
            return m.groupValues[1].split(splitTr).mapNotNull { part ->
                val p = part.trim()
                val verb = Regex("""(m[ae]k)$""").find(p) ?: return@mapNotNull null
                p.removeRange(verb.range).trim().replaceFirstChar { it.uppercase() }.takeIf { it.length in 2..40 }
            }.take(MAX)
        }
        en.find(last)?.let { m ->
            return m.groupValues[1].split(splitEn).map { it.trim().replaceFirstChar { c -> c.uppercase() } }
                .filter { it.length in 2..40 }.take(MAX)
        }
        return emptyList()
    }
}

/** Typing hint: a message that leaves the phone (call, text, mail) will ask before it goes. */
object ComposePreview {
    private val outward =
        Regex("""(?i)\b(gönder|gönderir|mesaj|mail|e-posta|eposta|sms|call|send|email|message)\b""")

    /** "Ara" calls somebody, unless the sentence says where to look: "webde hava durumunu ara". */
    private val calling = Regex("""(?i)\b(ara|arayıp|arasana)\b""")
    private val searched =
        Regex("""(?i)\b(web|internet|google|youtube|vikipedi|wikipedia|site|harita|mağaza|dosya|klasör|galeri|fotoğraf|belge|not|sohbet|takvim)(\p{L}*[dt][ae]|\p{L}*[ıiuü]n[ıiuü]?)?\b""")

    /** Said to the agent itself just as often ("kısa yaz", "sonucu söyle"): these need someone it goes to. */
    private val saying = Regex("""(?i)\b(yaz|yazsana|söyle|de|text|tell(?! me\b))\b""")
    private val someone =
        Regex(
            """(?i)(\p{L}['’](y?[ae]|n[ae])\b|\b(ann|baba|abla|abi|ağabey|kardeş|eşim|sevgili|karı|koca|hala|teyze|amca|dayı|dede|nine|arkadaş|patron|müdür|hoca)\p{L}*[ae]\b|""" +
                """\b(ona|onlara|whatsapp|telegram|instagram|mom|dad|him|her|them)\b)""",
        )
    private val question = Regex("""\?\s*$""")
    private val sentence = Regex("""[.!?;\n]+\s*""")

    fun outward(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || question.containsMatchIn(t)) return false
        val plain = t.replace("'", " ").replace("’", " ")
        // Sentence by sentence: the person in one has nothing to do with the verb of another.
        val sentences = t.split(sentence)
        if (outward.containsMatchIn(plain) || sentences.any { calling.containsMatchIn(it) && !searched.containsMatchIn(it) }) return true
        return sentences.any { someone.containsMatchIn(it) && saying.containsMatchIn(it.replace("'", " ").replace("’", " ")) }
    }
}
