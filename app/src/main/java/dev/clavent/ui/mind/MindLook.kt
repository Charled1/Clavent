package dev.clavent.ui.mind

import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.ui.MainMoneyLabels
import dev.clavent.signal.Area
import dev.clavent.signal.Finding
import dev.clavent.signal.FindingKind
import dev.clavent.signal.Measure
import dev.clavent.signal.MindMemory
import dev.clavent.signal.MindWords
import dev.clavent.signal.Prediction
import dev.clavent.signal.Stats
import dev.clavent.signal.Track
import java.time.LocalDate

/** The suggestion as it stands on a screen: the model's checked words where there are any, the fixed ones otherwise. */
internal data class MindSaying(
    val id: String,
    val title: String,
    val why: String,
    val action: String,
    val request: String,
    val byModel: Boolean,
)

/** Turns a [Finding] and its numbers into screen text; "Tutarları gizle" masks money in every sentence, the model's too. */
internal class MindLook(
    val words: MindWords,
    private val hidden: Boolean,
) {
    fun show(text: String): String = if (hidden) MONEY.replace(text) { "${MainMoneyLabels.MASK} ${it.groupValues[1]}" } else text

    fun amount(
        v: Double,
        m: Measure?,
    ): String = show(words.amount(v, m))

    /** [request] is never masked: it is what the agent is asked to do. */
    fun saying(
        f: Finding,
        memory: MindMemory,
    ): MindSaying {
        val said = memory.wording?.takeIf { it.id == f.id }
        return MindSaying(
            f.id,
            show(said?.title ?: words.title(f)),
            show(said?.why ?: words.why(f)),
            words.action(f),
            said?.request ?: words.request(f),
            byModel = said != null || f.kind == FindingKind.THOUGHT,
        )
    }

    companion object {
        private val MONEY = Regex("""[-−+]?\d(?:[\d.,]*\d)?[\s\u00A0]?(₺|TL|USDT|lira)""")
    }
}

/** "Tahminlerim tuttu mu?": the last marks, the area that does worst, and when the first result comes if none has. */
internal data class HitView(
    val marks: List<Boolean>,
    val weak: Area?,
    val firstDue: LocalDate?,
) {
    companion object {
        private const val SHOWN = 14
        private const val WEAK_FROM = 3
        private const val WEAK = 0.85

        fun of(all: List<Prediction>): HitView {
            val track = Track(all)
            val judged = track.judged().sortedBy { it.due }.takeLast(SHOWN)
            val weak =
                Area.entries.filter { track.judged(it.setting).size >= WEAK_FROM }.map { it to track.trust(it.setting) }
                    .filter { it.second < WEAK }.minByOrNull { it.second }?.first
            return HitView(judged.map { it.hit == true }, weak, all.filter { it.actual == null }.minOfOrNull { it.due })
        }
    }
}

/** Where [v] sits between the ends of [all], 0..1; everything in the middle when they are all the same. */
internal fun along(
    v: Double,
    all: List<Double>,
): Float {
    val low = all.min()
    val high = all.max()
    return if (high - low < 1e-9) 0.5f else axis(v, high - low, 1f, origin = low)
}

internal fun middle(values: List<Double>): Double = Stats.median(values)
