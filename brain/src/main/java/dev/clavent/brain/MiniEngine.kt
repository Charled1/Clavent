package dev.clavent.brain

import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.ZoneOffset

/** One thing a mini app put on its page, in order; [MiniEvent.Touch] names it by its place and its words. */
sealed interface MiniPart {
    data class Title(val text: String) : MiniPart

    data class Text(val text: String) : MiniPart

    data class Big(val text: String) : MiniPart

    data class Bar(
        val value: Double,
        val of: Double,
    ) : MiniPart

    data class Button(val text: String) : MiniPart

    data class Check(
        val text: String,
        val on: Boolean,
    ) : MiniPart

    data class Field(
        val text: String,
        val value: String,
    ) : MiniPart

    /** Drawn only where a game is played. */
    data object Draw : MiniPart
}

/** A phone tool the mini app wants; the shell decides, and [then] hears the answer (0: nobody waits for it). */
data class MiniWant(
    val tool: String,
    val then: Int,
    val args: Map<String, Any?>,
)

sealed interface MiniEvent {
    data object Open : MiniEvent

    data object Tick : MiniEvent

    data class Touch(
        val at: Int,
        val label: String,
        val typed: String = "",
    ) : MiniEvent

    data class Answer(
        val then: Int,
        val text: String,
    ) : MiniEvent
}

sealed interface MiniAnswer {
    data class Page(
        /** What the app remembers; given back with the next event. */
        val state: String,
        val ticks: Boolean,
        val game: Boolean,
        val parts: List<MiniPart>,
        val wants: List<MiniWant>,
    ) : MiniAnswer

    /** The words are for whoever wrote the app: the line and what is wrong there. */
    data class Broken(val why: String) : MiniAnswer
}

/**
 * The mini app engine in Blood (native/beyin/mini). It takes the app's source, what the app remembered and one event, and
 * gives the page. It keeps nothing, reaches no file, no network and no clock, and stops an app that runs too long.
 */
object MiniEngine {
    const val MAX_SOURCE = 64 * 1024
    private const val STACK = 8L shl 20

    val available: Boolean get() = BrainNative.available

    private external fun ask(question: ByteArray): ByteArray?

    /** Runs on a thread of its own with room for deep calls; call it off the main thread. */
    fun run(
        source: String,
        state: String,
        event: MiniEvent,
        now: LocalDateTime = LocalDateTime.now(),
        seed: Long = System.nanoTime(),
    ): MiniAnswer {
        if (!available) return MiniAnswer.Broken("the mini app engine is missing")
        val touch = event as? MiniEvent.Touch
        val answer = event as? MiniEvent.Answer
        val name =
            when (event) {
                MiniEvent.Open -> ""
                MiniEvent.Tick -> "tick"
                is MiniEvent.Touch -> "touch"
                is MiniEvent.Answer -> "answer"
            }
        val question =
            listOf(
                source,
                state,
                now.toLocalDate().toString(),
                "%02d:%02d".format(java.util.Locale.ROOT, now.hour, now.minute),
                now.toEpochSecond(ZoneOffset.UTC).toString(),
                (seed and Long.MAX_VALUE).toString(),
                name,
                (touch?.at ?: answer?.then ?: 0).toString(),
                touch?.label.orEmpty(),
                touch?.typed ?: answer?.text.orEmpty(),
            )
        var out: ByteArray? = null
        Thread(null, { out = ask(pack(question)) }, "mini-app", STACK).apply {
            start()
            join()
        }
        return out?.let(::read) ?: MiniAnswer.Broken("the mini app engine stopped")
    }

    private fun pack(parts: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        for (p in parts) {
            val b = p.toByteArray()
            out.write("${b.size} ".toByteArray())
            out.write(b)
        }
        return out.toByteArray()
    }

    private fun read(b: ByteArray): MiniAnswer {
        val r = Parts(b)
        if (r.next() != "tamam") return MiniAnswer.Broken(r.next())
        return MiniAnswer.Page(
            state = r.next(),
            ticks = r.next() == "1",
            game = r.next() == "1",
            parts = List(r.next().toInt()) { part(r) },
            wants = List(r.next().toInt()) { MiniWant(r.next(), r.next().toInt(), args(r)) },
        )
    }

    private fun part(r: Parts): MiniPart =
        when (r.next()) {
            "title" -> MiniPart.Title(r.next())
            "text" -> MiniPart.Text(r.next())
            "big" -> MiniPart.Big(r.next())
            "bar" -> MiniPart.Bar(r.next().toDouble(), r.next().toDouble())
            "button" -> MiniPart.Button(r.next())
            "check" -> MiniPart.Check(r.next(), r.next() == "1")
            "field" -> MiniPart.Field(r.next(), r.next())
            else -> MiniPart.Draw
        }

    private fun args(r: Parts): Map<String, Any?> =
        buildMap {
            repeat(r.next().toInt()) {
                val key = r.next()
                val kind = r.next()
                val value = r.next()
                put(
                    key,
                    when (kind) {
                        "n" -> value.toDouble().let { if (it == Math.rint(it) && Math.abs(it) < WHOLE) it.toLong() else it }
                        "b" -> value == "true"
                        "s" -> value
                        else -> null
                    },
                )
            }
        }

    private const val WHOLE = 1e15

    private class Parts(private val b: ByteArray) {
        private var at = 0

        fun next(): String {
            var n = 0
            while (b[at] != ' '.code.toByte()) n = n * 10 + (b[at++] - '0'.code)
            at += 1
            return String(b, at, n).also { at += n }
        }
    }
}
