package dev.clavent.memory

import kotlin.math.ln

private val TOKEN_SPLIT = Regex("[^\\p{L}\\p{N}]+")
private const val MIN_TOKEN_LENGTH = 2

/** A word this long may be followed by any ending ("kahve" → "kahveyi"); a shorter one only by [SHORT_ENDINGS]. */
private const val MIN_STEM = 4

/** Two inflected forms share this many letters and differ only in short endings ("arabası" / "arabamın"). */
private const val MIN_SHARED_STEM = 5
private const val MAX_ENDING = 3

private val SHORT_ENDINGS =
    setOf(
        "im", "in", "un", "um", "de", "da", "te", "ta", "den", "dan", "ten", "tan", "ler", "lar",
        "imi", "ime", "ini", "ine", "imde", "imin", "inde", "lerim", "larim", "imiz",
    )

/** Final-consonant softening over folded letters: "kitap" → "kitab…", "köpek" → "köpeğ…" (ğ folds to g). */
private val SOFTENED = mapOf('p' to 'b', 't' to 'd', 'k' to 'g')

/** Folded filler words: they say nothing about a memory's subject, so they never make two texts related. */
private val FILLER =
    (
        "bir ve ile icin ama cok daha gibi ne mi mu da de ki bu su ben sen biz siz bana sana beni seni benim senin " +
            "her en var yok olan olarak kadar sonra once simdi lutfen nasil neden nerede hangi kac zaman veya ya hem " +
            "sey seyi onu ona onun bunu bunun buna misin musun bugun gun artik hala te ta den dan " +
            "kullanici kullanicinin " +
            "user users the an is are was be to of in on at for and or my me you your it this that with " +
            "what how do does " +
            "can please has have his her their they still now when"
    ).split(" ").toSet()

/** Token set for recall/merge matching: folded (Turkish-safe) words of 2+ letters, and every number ("8" ≠ "9"). */
internal fun memoryTokens(text: String): Set<String> =
    VaultStore.fold(text).split(TOKEN_SPLIT)
        .filter { it.length >= MIN_TOKEN_LENGTH || it.singleOrNull()?.isDigit() == true }
        .toSet()

/** The words of [text] that carry its subject. */
internal fun contentTokens(text: String): Set<String> = memoryTokens(text) - FILLER

/** The same word, allowing for Turkish endings; numbers must be equal. */
internal fun sameWord(
    left: String,
    right: String,
): Boolean {
    val short = if (left.length <= right.length) left else right
    val long = if (short === left) right else left
    return when {
        left == right -> true
        (short + long).any(Char::isDigit) -> false
        short.length < MIN_STEM -> long.startsWith(short) && long.removePrefix(short) in SHORT_ENDINGS
        else -> sameStem(short, long)
    }
}

private fun sameStem(
    short: String,
    long: String,
): Boolean {
    val softened = SOFTENED[short.last()]?.let { short.dropLast(1) + it }
    val shared = short.commonPrefixWith(long).length
    return long.startsWith(short) || (softened != null && long.startsWith(softened)) ||
        (shared >= MIN_SHARED_STEM && short.length - shared <= MAX_ENDING && long.length - shared <= MAX_ENDING)
}

/** How much two memories talk about the same thing (0..1), endings and filler words ignored. */
internal fun topicOverlap(
    left: String,
    right: String,
): Double {
    val a = contentTokens(left)
    val b = contentTokens(right)
    val shared = minOf(a.count { x -> b.any { sameWord(x, it) } }, b.count { x -> a.any { sameWord(x, it) } })
    val union = a.size + b.size - shared
    return if (union <= 0) 0.0 else shared.toDouble() / union
}

/** The same sentence with another number ("8'de başlıyor" / "9'da başlıyor"): an updated value, not a second fact. */
internal fun onlyNumbersDiffer(
    left: String,
    right: String,
): Boolean {
    val (leftNumbers, leftWords) = contentTokens(left).partition { it.any(Char::isDigit) }
    val (rightNumbers, rightWords) = contentTokens(right).partition { it.any(Char::isDigit) }
    return leftNumbers.isNotEmpty() && rightNumbers.isNotEmpty() && leftNumbers.toSet() != rightNumbers.toSet() &&
        leftWords.size > 1 && leftWords.toSet() == rightWords.toSet()
}

/** [memories] related to [query], best first: a word few memories contain counts for more; ties go to the newer one. */
internal fun rankByTopic(
    memories: List<UserMemory>,
    query: String,
): List<UserMemory> {
    val words = contentTokens(query)
    val texts = memories.map { contentTokens(it.text) }
    val weight =
        words.associateWith { word ->
            val holders = texts.count { tokens -> tokens.any { sameWord(it, word) } }
            if (holders == 0) 0.0 else ln(1.0 + memories.size.toDouble() / holders)
        }
    return memories
        .mapIndexed { index, memory ->
            val held = words.filter { word -> texts[index].any { sameWord(it, word) } }
            memory to held.sumOf(weight::getValue)
        }.filter { it.second > 0 }
        .sortedWith(compareByDescending<Pair<UserMemory, Double>> { it.second }.thenByDescending { it.first.updatedAt })
        .map { it.first }
}

/** Only reorder topic matches for planning requests. No second-hop expansion to unrelated records. */
internal fun planningContext(
    query: String,
    ranked: List<UserMemory>,
): List<UserMemory> {
    val words = contentTokens(query)
    if (words.none { it.startsWith("plan") || it.startsWith("hedef") || it in setOf("goal", "goals") }) return ranked
    val topic =
        words.filter { word ->
            word.length >= 3 && !word.startsWith("plan") && !word.startsWith("hedef") &&
                word !in setOf("goal", "goals", "yap", "hazirla", "make", "help", "create", "yapalim", "olustur")
        }
    if (topic.isEmpty()) return ranked
    val relevant =
        ranked.filter { memory ->
            contentTokens(memory.text).any { token -> topic.any { sameWord(it, token) } }
        }

    fun UserMemory.mentions(vararg stems: String) = contentTokens(text).any { token -> stems.any { token.startsWith(it) } }
    val priorities =
        listOfNotNull(
            relevant.firstOrNull { it.mentions("hedef", "amacim", "goal", "aiming") },
            relevant.firstOrNull { it.mentions("karar", "vazgec", "decided", "chose") },
            relevant.firstOrNull { it.kind == MemoryKind.PREFERENCE },
        )
    return (priorities + relevant).distinctBy { it.id }
}
