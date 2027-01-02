package dev.clavent.pc

import dev.clavent.settings.ProviderSecrets
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import java.io.IOException
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/** How an order went. [UNSURE]: the line broke; the computer may have done it, and the next look shows it. */
enum class PcWord { DONE, GONE, CHANGED, BUSY, UNSURE }

data class PcState(
    val pair: PcPair? = null,
    /** A square was read and the user has not said yes yet. */
    val offer: PcLink? = null,
    val pairing: Boolean = false,
    val noPair: Boolean = false,
    val view: PcView? = null,
    /** The open job, whole. */
    val work: PcWork? = null,
    /** The last look found nobody. */
    val away: Boolean = false,
    val sending: Boolean = false,
    val word: PcWord? = null,
)

/** The user's computer as this phone knows it (PLAN-PC 15, ADR-0149): its jobs, its questions, and the orders that go back. */
class PcDesk(
    private val secrets: ProviderSecrets,
    private val phoneName: String,
    private val line: PcLine = SocketPcLine(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val now = MutableStateFlow(PcState(pair = read()))
    private val order = Mutex()
    private val answered = AtomicReference("")
    private var newId: Pair<String, String>? = null

    val state: StateFlow<PcState> = now

    val paired: Boolean get() = now.value.pair != null

    /** A link from the camera or the clipboard; nothing is sent before the user says yes. False when it is none of ours. */
    fun offer(link: String?): Boolean {
        val found = PcLink.parse(link) ?: return false
        now.update { it.copy(offer = found, noPair = false) }
        return true
    }

    fun refuse() = now.update { it.copy(offer = null, noPair = false) }

    suspend fun accept() {
        val link = now.value.offer ?: return
        now.update { it.copy(pairing = true, noPair = false) }
        // The same name on a second try, so a pairing whose answer was lost is found again.
        val id = newId?.takeIf { it.first == link.secret }?.second ?: ByteArray(ID_BYTES).also(SecureRandom()::nextBytes).hex()
        newId = link.secret to id
        val pair = PcPair(id, PcSeal.key(link.secret, id), link.at, link.port, link.name)
        val told =
            receipt(
                pair,
                words("pair") {
                    put("name", phoneName)
                },
            )
        if (told?.ok != "done") {
            now.update { it.copy(pairing = false, noPair = true) }
            return
        }
        val kept = pair.copy(name = told.name.ifBlank { link.name })
        keep(kept)
        now.value = PcState(pair = kept)
        look()
    }

    /** Here only; the computer's own list is changed at the computer. */
    fun forget() {
        secrets.putSync(KEY, null)
        now.value = PcState()
    }

    /** Reads the jobs, and the open one whole. */
    suspend fun look(work: Long = now.value.work?.id ?: 0) {
        val pair = now.value.pair ?: return
        val all = view(pair, words("look") {})
        val one = if (work == 0L || all == null) null else view(pair, words("open") { put("work", work) })?.works?.firstOrNull()
        now.update {
            when {
                it.pair?.id != pair.id -> it
                all == null -> it.copy(away = true)
                else -> it.copy(view = all, away = false, work = if (work != 0L && it.work?.id == work) one else it.work)
            }
        }
    }

    suspend fun open(work: PcWork) {
        now.update { it.copy(work = work, word = null) }
        look(work.id)
    }

    fun close() = now.update { it.copy(work = null, word = null) }

    /** A second tap on the same question is one answer, not a second order about a question that is over. */
    suspend fun answer(
        ask: PcAsk,
        yes: Boolean,
        work: Long,
    ): PcWord? {
        val asked = ask.kind + ask.id + ask.print
        if (answered.getAndSet(asked) == asked) return null
        val word =
            if (ask.kind == "plan") {
                send("plan") {
                    put("work", work)
                    put("yes", yes)
                    put("print", ask.print)
                }
            } else {
                send("card") {
                    put("id", ask.id)
                    put("yes", yes)
                }
            }
        // Nobody knows that it was heard, so the user may say it again.
        if (word == PcWord.UNSURE || word == PcWord.BUSY) answered.set("")
        return word
    }

    suspend fun tell(
        ask: PcAsk,
        answers: List<PcAnswer>,
    ) = send("quest") {
        put("id", ask.id)
        put("answers", pcJson.encodeToJsonElement(answers))
    }

    suspend fun say(
        work: Long,
        text: String,
    ) = send("say") {
        put("work", work)
        put("text", text)
    }

    /** 0 stops everything there. */
    suspend fun stop(work: Long) = send("stop") { put("work", work) }

    suspend fun begin(
        folder: PcFolder,
        text: String,
    ) = send("job") {
        put("folder", folder.path)
        put("text", text)
    }

    suspend fun trial(
        id: String,
        yes: Boolean,
    ) = send("trial") {
        put("id", id)
        put("yes", yes)
    }

    suspend fun shot(
        id: String,
        well: Boolean,
        words: String,
        png: String,
    ) = send("shot") {
        put("id", id)
        put("well", well)
        put("words", words)
        put("png", png)
    }

    /** A piece of the app, in base64; null when it could not be had. */
    suspend fun piece(
        id: String,
        at: Long,
    ): String? {
        val pair = now.value.pair ?: return null
        return receipt(
            pair,
            words("piece") {
                put("id", id)
                put("at", at)
            },
        )?.takeIf { it.ok == "done" }?.data
    }

    /**
     * One order at a time. Its number is on the disk before it leaves, and the same number is asked again when no receipt
     * came, so the computer does it once however often the line breaks. Later it is never sent again: what it was about may
     * have passed.
     */
    private suspend fun send(
        what: String,
        fill: JsonObjectBuilder.() -> Unit,
    ): PcWord =
        order.withLock {
            val pair = now.value.pair?.let { it.copy(n = it.n + 1) } ?: return PcWord.GONE
            keep(pair)
            now.update { it.copy(pair = pair, sending = true, word = null) }
            val words =
                words(what) {
                    put("n", pair.n)
                    fill()
                }
            var told: PcReceipt? = null
            repeat(TRIES) { if (told == null) told = receipt(pair, words) }
            val word =
                when (told?.ok) {
                    null -> PcWord.UNSURE
                    "done" -> PcWord.DONE
                    "changed" -> PcWord.CHANGED
                    "busy" -> PcWord.BUSY
                    else -> PcWord.GONE
                }
            now.update { it.copy(sending = false, word = word) }
            look()
            word
        }

    private fun words(
        what: String,
        fill: JsonObjectBuilder.() -> Unit,
    ) = buildJsonObject {
        put("do", what)
        put("lang", if (Locale.getDefault().language == "tr") "tr" else "en")
        fill()
    }.toString()

    private suspend fun receipt(
        pair: PcPair,
        words: String,
    ): PcReceipt? = asked(pair, words)?.let { decoded { pcJson.decodeFromString<PcReceipt>(it) } }

    private suspend fun view(
        pair: PcPair,
        words: String,
    ): PcView? = asked(pair, words)?.let { decoded { pcJson.decodeFromString<PcView>(it) } }?.takeIf { it.ok == "done" }

    private suspend fun asked(
        pair: PcPair,
        words: String,
    ): String? =
        withContext(io) {
            try {
                line.ask(pair, words)
            } catch (_: IOException) {
                null
            }
        }

    private inline fun <T> decoded(read: () -> T): T? =
        try {
            read()
        } catch (_: SerializationException) {
            null
        }

    private fun read(): PcPair? = secrets.get(KEY)?.let { decoded { pcJson.decodeFromString<PcPair>(it) } }

    private suspend fun keep(pair: PcPair) = withContext(io) { secrets.putSync(KEY, pcJson.encodeToString(pair)) }

    private companion object {
        const val KEY = "pc_pair"
        const val ID_BYTES = 8
        const val TRIES = 3
    }
}
