package dev.clavent.health

/**
 * ADR-0045: the Health composer's short forms, done on the phone without the model: "şeker 104", "2 bardak su",
 * "D3'ü aldım". Anything else (null) goes to Clavent as a chat message.
 */
sealed interface QuickEntry {
    data class Record(
        val metric: HealthMetric,
        val value: String,
    ) : QuickEntry

    data class Water(
        val glasses: Int,
    ) : QuickEntry

    data class Dose(
        val name: String,
    ) : QuickEntry

    companion object {
        private val WORDS =
            mapOf(
                HealthMetric.GLUCOSE to listOf("şeker", "seker", "glukoz", "kan şekeri", "glucose", "sugar"),
                HealthMetric.BLOOD_PRESSURE to listOf("tansiyon", "bp", "blood pressure"),
                HealthMetric.PULSE to listOf("nabız", "nabiz", "pulse"),
                HealthMetric.SPO2 to listOf("oksijen", "spo2", "sp02"),
                HealthMetric.WEIGHT to listOf("kilo", "ağırlık", "weight"),
                HealthMetric.HEIGHT to listOf("boy", "height"),
                HealthMetric.STEPS to listOf("adım", "adim", "steps"),
                HealthMetric.SLEEP to listOf("uyku", "sleep"),
                HealthMetric.WATER to listOf("su ml", "water ml"),
            )
        private val NUMBER_WORDS = mapOf("bir" to 1, "iki" to 2, "üç" to 3, "dört" to 4, "beş" to 5, "one" to 1, "two" to 2, "three" to 3)
        private val VALUE = Regex("""^(\d+(?:[.,]\d+)?(?:[/:]\d+)?)$""")
        private val WATER = Regex("""^(\d+|[\p{L}]+)\s+(bardak|glass|glasses)\s+(su|water)$""")
        private val DOSE = Regex("""^(.+?)(?:'[\p{L}]{0,3})?\s+(aldım|aldim|içtim|ictim|took)$""")

        fun parse(text: String): QuickEntry? {
            val t = text.trim().replace(Regex("\\s+"), " ")
            if (t.isEmpty()) return null
            val lower = t.lowercase()
            WATER.matchEntire(lower)?.let { m ->
                val n = m.groupValues[1].toIntOrNull() ?: NUMBER_WORDS[m.groupValues[1]] ?: return null
                return if (n in 1..20) Water(n) else null
            }
            DOSE.matchEntire(t)?.let { m -> return Dose(m.groupValues[1].trim()) }
            for ((metric, words) in WORDS) {
                val word = words.firstOrNull { lower.startsWith("$it ") } ?: continue
                val rest = t.substring(word.length).trim()
                if (VALUE.matches(rest)) return Record(metric, rest.replace(',', '.'))
            }
            return null
        }
    }
}
