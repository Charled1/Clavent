package dev.clavent.health

import java.text.Normalizer
import java.util.Locale

/** One test over the years: every numeric result of the same test in the same unit, oldest first. */
data class LabLine(
    val key: String,
    /** As the newest sheet writes it. */
    val name: String,
    val unit: String,
    val results: List<LabResult>,
) {
    val last: LabResult get() = results.last()

    /** Two sheets with two ranges: each result is held against its own. */
    val ranges: Int get() = results.filter { it.low != null || it.high != null }.map { it.low to it.high }.distinct().size
    val outside: Boolean get() = last.side().let { it != null && it != 0 }
}

/** Two names the phone cannot tell apart or together by itself. */
data class LabQuestion(
    val a: LabLine,
    val b: LabLine,
)

/** The user's answers about names, by [LabNames.fold]ed name. */
data class LabAnswers(
    val same: Map<String, String> = emptyMap(),
    val apart: Set<Pair<String, String>> = emptySet(),
)

object LabNames {
    /**
     * Short on purpose (ADR-0113): only names that mean exactly the same number. A fasting sugar is not a random one, a
     * calculated LDL is not a direct one, urea is not BUN; those stay apart and the user is asked.
     */
    private val KNOWN =
        listOf(
            listOf(VITAMIN_D, "vitamin d", "25 oh vitamin d", "25 oh d vitamini", "d vitamini 25 oh", "vitamin d 25 oh", "25 hidroksi vitamin d", "25 hydroxy vitamin d", "25 oh vitamin d total"),
            listOf("b12 vitamini", "vitamin b12", "b12", "vitamin b 12"),
            listOf("folat", "folik asit", "folate", "folic acid"),
            listOf("ferritin"),
            listOf("demir", "serum demiri", "iron", "serum iron"),
            listOf("glukoz", "glucose", "kan sekeri"),
            listOf("aclik glukozu", "aclik kan sekeri", "glukoz aclik", "aclik glukoz", "fasting glucose"),
            listOf("hba1c", "hemoglobin a1c", "glikozile hemoglobin", "a1c"),
            listOf("total kolesterol", "kolesterol", "kolesterol total", "total cholesterol", "cholesterol"),
            listOf("ldl kolesterol", "ldl", "ldl cholesterol"),
            listOf("hdl kolesterol", "hdl", "hdl cholesterol"),
            listOf("trigliserid", "trigliserit", "triglyceride", "triglycerides"),
            listOf("tsh", "tiroid uyarici hormon", "thyroid stimulating hormone"),
            listOf("serbest t4", "ft4", "free t4", "t4 serbest"),
            listOf("serbest t3", "ft3", "free t3", "t3 serbest"),
            listOf("kreatinin", "creatinine", "serum kreatinin"),
            listOf("ure", "urea"),
            listOf("urik asit", "uric acid"),
            listOf("alt", "alt sgpt", "sgpt", "alanin aminotransferaz"),
            listOf("ast", "ast sgot", "sgot", "aspartat aminotransferaz"),
            listOf("ggt", "gama glutamil transferaz"),
            listOf("hemoglobin", "hgb", "hb"),
            listOf("crp", "c reaktif protein", "c reactive protein"),
        ).flatMap { names -> names.map { it to names.first() } }.toMap()

    const val VITAMIN_D = "d vitamini"

    private val MARKS = Regex("\\p{M}+")
    private val OTHER = Regex("[^\\p{L}\\p{N}]+")

    /** Lower case, plain letters, single spaces: the same name however a sheet prints it. */
    fun fold(name: String): String {
        val plain = Normalizer.normalize(name.replace('İ', 'i').replace('ı', 'i').replace('I', 'i'), Normalizer.Form.NFD).replace(MARKS, "")
        return plain.lowercase(Locale.ROOT).replace(OTHER, " ").trim()
    }

    fun unit(unit: String): String = unit.replace('µ', 'u').replace('μ', 'u').lowercase(Locale.ROOT).replace(" ", "")

    fun known(folded: String) = folded in KNOWN

    fun key(
        folded: String,
        answers: LabAnswers = LabAnswers(),
    ): String {
        val named = answers.same[folded] ?: folded
        return KNOWN[named] ?: named
    }
}

object LabHistory {
    /** Newest result first; a result without a number has no line. */
    fun lines(
        labs: List<LabResult>,
        answers: LabAnswers = LabAnswers(),
    ): List<LabLine> =
        labs.filter { it.value != null }
            .groupBy { LabNames.key(LabNames.fold(it.test), answers) to LabNames.unit(it.unit) }
            .map { (k, rows) ->
                val sorted = rows.sortedBy { it.takenAt }
                LabLine(k.first, sorted.last().test, sorted.last().unit, sorted)
            }.sortedWith(compareByDescending<LabLine> { it.last.takenAt }.thenBy { it.name })

    /** One pair at a time: same unit, one of the names not in the list, and the names nearly the same. */
    fun question(
        lines: List<LabLine>,
        answers: LabAnswers = LabAnswers(),
    ): LabQuestion? {
        for ((i, a) in lines.withIndex()) {
            for (b in lines.drop(i + 1)) {
                val open = !LabNames.known(a.key) || !LabNames.known(b.key)
                val asked = (a.key to b.key) in answers.apart || (b.key to a.key) in answers.apart
                if (open && !asked && a.key != b.key && LabNames.unit(a.unit) == LabNames.unit(b.unit) && alike(a.key, b.key)) return LabQuestion(a, b)
            }
        }
        return null
    }

    fun answer(
        q: LabQuestion,
        same: Boolean,
        answers: LabAnswers,
    ): LabAnswers {
        if (!same) return answers.copy(apart = answers.apart + (q.a.key to q.b.key))
        // The listed name stays; the other one joins it, together with everything that had joined that one.
        val (stays, joins) = if (LabNames.known(q.a.key)) q.a.key to q.b.key else q.b.key to q.a.key
        return answers.copy(same = answers.same.mapValues { (_, to) -> if (to == joins) stays else to } + (joins to stays))
    }

    private const val EACH = 2
    private val WINTER = setOf(11, 12, 1, 2, 3)

    fun winter(month: Int) = month in WINTER

    /** Vitamin D only: every winter result lies below every summer one, with at least two of each. */
    fun winterLower(
        line: LabLine,
        month: (Long) -> Int,
    ): Boolean {
        if (line.key != LabNames.VITAMIN_D) return false
        val (cold, warm) = line.results.partition { winter(month(it.takenAt)) }
        return cold.size >= EACH && warm.size >= EACH && cold.maxOf { it.value ?: 0.0 } < warm.minOf { it.value ?: 0.0 }
    }

    private fun alike(
        a: String,
        b: String,
    ): Boolean {
        val (x, y) = a.split(' ').toSet() to b.split(' ').toSet()
        return x.containsAll(y) || y.containsAll(x) || (minOf(a.length, b.length) >= LEAST_LETTERS && oneLetter(a, b))
    }

    /** One letter wrong, missing or too much: what a misread sheet looks like. */
    private fun oneLetter(
        a: String,
        b: String,
    ): Boolean {
        val (short, long) = if (a.length <= b.length) a to b else b to a
        if (long.length - short.length > 1) return false
        val same = short.zip(long).takeWhile { (p, q) -> p == q }.size
        val rest = if (short.length == long.length) short.drop(same + 1) else short.drop(same)
        return rest == long.drop(same + 1)
    }

    private const val LEAST_LETTERS = 5
}
