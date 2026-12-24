package dev.clavent.signal

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import java.time.LocalDate
import kotlin.math.pow

/** What the user did with earlier suggestions of one area. */
data class Feedback(
    val used: Int,
    val passed: Int,
)

/**
 * Why one finding goes before another; each side is 0..1 and shown as it is under "Neden?". The value is their geometric
 * mean, so a finding that is large but uncertain, or certain but useless, does not climb.
 */
@Serializable
data class Priority(
    val impact: Double,
    val confidence: Double,
    val timing: Double,
    val usefulness: Double,
) {
    val value: Double
        get() {
            val sides = listOf(impact, confidence, timing, usefulness)
            return sides.fold(1.0) { a, b -> a * b.coerceIn(FLOOR, 1.0) }.pow(1.0 / sides.size)
        }

    companion object {
        private const val FLOOR = 0.01
        private const val PRIOR = 2.0
        private const val WEEK = 7.0
        private const val NO_DATE = 0.5
        private const val WORST_P = 0.2
        private const val DAYS_HALF = 5.0

        /** Half way at [scale]; more never quite reaches 1. */
        fun impact(
            amount: Double,
            scale: Double,
        ): Double = if (amount <= 0 || scale <= 0) 0.0 else amount / (amount + scale)

        fun confidence(
            p: Double,
            days: Int,
        ): Double = (1 - p / WORST_P).coerceIn(0.0, 1.0) * days / (days + DAYS_HALF)

        /** 1 today, half in a week; without a date it neither helps nor hurts. */
        fun timing(daysLeft: Int?): Double = if (daysLeft == null) NO_DATE else 0.5.pow(daysLeft.coerceAtLeast(0) / WEEK)

        /** Starts at even odds and moves with the user's choices. */
        fun usefulness(f: Feedback): Double = (f.used + PRIOR) / (f.used + f.passed + 2 * PRIOR)
    }
}

data class Ranked(
    val key: String,
    val area: String,
    val priority: Priority,
    /** From [Track.trust]: an area whose predictions missed steps back. */
    val trust: Double = 1.0,
) {
    val value: Double get() = priority.value * trust
}

object Ranking {
    /** Below this, silence is better than a suggestion. */
    const val WORTH = 0.55

    /** The one suggestion on top, or none; [settled] are the ones the user already answered. */
    fun pick(
        all: List<Ranked>,
        settled: Set<String>,
    ): Ranked? = all.filter { it.key !in settled && it.value >= WORTH }.maxByOrNull { it.value }
}

/** A range said out loud before the fact; [actual] is filled in once [due] is over. */
@Serializable
data class Prediction(
    val key: String,
    val area: String,
    val low: Double,
    val high: Double,
    @Serializable(with = DateText::class) val due: LocalDate,
    @Serializable(with = DateText::class) val made: LocalDate,
    val actual: Double? = null,
) {
    val hit: Boolean? get() = actual?.let { it in low..high }
}

/** "Tahminlerim tuttu mu?": every prediction and how it came out. The first word counts: a prediction is never rewritten. */
data class Track(
    val all: List<Prediction>,
) {
    fun add(p: Prediction): Track = if (all.any { it.key == p.key }) this else Track((all + p).takeLast(MAX))

    /** Fills in what is over; [actual] answers null while the real number is not known. */
    fun settle(
        today: LocalDate,
        actual: (Prediction) -> Double?,
    ): Track = Track(all.map { if (it.actual != null || !it.due.isBefore(today)) it else it.copy(actual = actual(it)) })

    fun judged(area: String? = null): List<Prediction> = all.filter { it.hit != null && (area == null || it.area == area) }

    /** 1 while an area's ranges hold as promised (eight of ten), falling with the misses beyond that. */
    fun trust(area: String): Double {
        val own = judged(area)
        val rate = (own.count { it.hit == true } + PROMISE * PRIOR) / (own.size + PRIOR)
        return (rate / PROMISE).coerceAtMost(1.0)
    }

    fun encode(): String = JSON.encodeToString(LIST, all)

    companion object {
        const val MAX = 200
        private const val PROMISE = 0.8
        private const val PRIOR = 3.0
        private val JSON = Json { ignoreUnknownKeys = true }
        private val LIST = ListSerializer(Prediction.serializer())

        fun decode(text: String?): Track =
            Track(runCatching { JSON.decodeFromString(LIST, text.orEmpty()) }.getOrDefault(emptyList()))
    }
}

internal object DateText : KSerializer<LocalDate> {
    override val descriptor = PrimitiveSerialDescriptor("LocalDate", PrimitiveKind.STRING)

    override fun serialize(
        encoder: Encoder,
        value: LocalDate,
    ) = encoder.encodeString(value.toString())

    override fun deserialize(decoder: Decoder): LocalDate = LocalDate.parse(decoder.decodeString())
}
