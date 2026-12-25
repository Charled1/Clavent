package dev.clavent.live

import dev.clavent.assistant.Narration
import dev.clavent.assistant.SpokenTurn
import dev.clavent.assistant.VoiceNarration
import dev.clavent.chat.ChatItem
import dev.clavent.mcp.AgentStatus
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PauseGate
import dev.clavent.policy.ApprovalCenter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The chat one request of the talk is written into. */
interface LiveChat {
    val items: StateFlow<List<ChatItem>>
    val busy: StateFlow<Boolean>

    fun session(): String?

    fun send(text: String)

    fun stop()
}

/** Holds every agent of the app at the pause gate while the user has the phone. */
class PhoneHold(private val gate: PauseGate = PauseGate.shared) {
    /** The user may have paused the agent before the takeover; that pause is not ours to lift. */
    private var ours = false

    fun hold() {
        if (gate.paused.value) return
        gate.pause()
        ours = true
    }

    fun release() {
        if (ours) gate.resume()
        ours = false
    }
}

/**
 * Hands of a talk whose requests Clavent itself carries out: one call is one turn of the open chat, with everything a
 * chat turn has (policy, cards, loop guard, memory). The talk adds nothing of its own to what a turn may do.
 */
class ClaventHands(
    private val chat: () -> LiveChat,
    private val cards: StateFlow<List<ApprovalCenter.Pending>>,
    private val narration: () -> Narration,
    private val onShow: () -> Unit = {},
    private val hold: PhoneHold = PhoneHold(),
    private val status: Flow<String?> = AgentStatus.status,
    /** Said once when a request has been quiet for a while; blank: nothing. */
    private val patience: String = "",
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    /** Times only, never words. */
    private val log: (String) -> Unit = {},
) : LiveHands {
    private class Running(val chat: LiveChat, val report: (LiveStep) -> Unit, var title: String)

    /** The turn a further sentence may still join. */
    private var running: Running? = null

    /**
     * "Bir de ayran" while the work goes on: the running turn gets it at its next step, instead of a turn of its own
     * after everything else is done.
     */
    fun join(
        text: String,
        others: List<String>,
    ): Boolean {
        val run = running?.takeIf { it.chat.busy.value } ?: return false
        run.chat.send(VoiceNarration.livePrefix(text, others))
        run.title = "${run.title} · $text".take(TITLE_CHARS)
        run.report(LiveStep.About(run.title))
        log("words joined the running request")
        return true
    }

    override suspend fun run(
        call: LiveCall,
        report: (LiveStep) -> Unit,
    ): LiveOutcome {
        val text = (call.args[PhoneVoice.TEXT] as? JsonPrimitive)?.contentOrNull.orEmpty()
        report(LiveStep.About(text.take(TITLE_CHARS)))
        val others = (call.args[PhoneVoice.OTHERS] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val chat = chat()
        chat.busy.first { !it }
        return try {
            coroutineScope {
                val watch = launch { watch(chat, report) }
                follow(chat, text, others, report).also { watch.cancel() }
            }
        } catch (e: CancellationException) {
            chat.stop()
            // The next request must not meet the turn that was just stopped.
            withContext(NonCancellable) { withTimeoutOrNull(STOP_MS) { chat.busy.first { !it } } }
            throw e
        } finally {
            running = null
        }
    }

    private suspend fun watch(
        chat: LiveChat,
        report: (LiveStep) -> Unit,
    ) = coroutineScope {
        launch {
            cards.map { list -> list.any { it.session == chat.session() } }
                .distinctUntilChanged()
                .dropWhile { !it }
                .collect { report(if (it) LiveStep.NeedsYou else LiveStep.Answered) }
        }
        launch { status.filterNotNull().collect { report(LiveStep.Doing(it)) } }
    }

    private suspend fun follow(
        chat: LiveChat,
        text: String,
        others: List<String>,
        report: (LiveStep) -> Unit,
    ): LiveOutcome =
        coroutineScope {
            val before = chat.items.value.mapTo(HashSet()) { it.key }
            val began = now()
            chat.send(VoiceNarration.livePrefix(text, others))
            val mine =
                withTimeoutOrNull(SEND_MS) {
                    chat.items.mapNotNull { list -> list.firstOrNull { it is ChatItem.User && it.key !in before } }.first().key
                } ?: return@coroutineScope LiveOutcome(LiveText.FAILED, Effect.FAILED)
            running = Running(chat, report, text.take(TITLE_CHARS))
            var quiet = true
            var spoke = false
            var step: String? = null
            val waiting =
                launch {
                    delay(PATIENCE_MS)
                    if (quiet && patience.isNotBlank()) report(LiveStep.Line(patience))
                    var told: String? = null
                    while (true) {
                        spoke = false
                        delay(NEWS_MS)
                        val news = step?.takeIf { !spoke && it != told && cards.value.none { card -> card.session == chat.session() } } ?: continue
                        told = news
                        report(LiveStep.Line(news))
                    }
                }
            val act =
                launch {
                    status.filterNotNull().collect {
                        if (step == null) log("first step after ${now() - began} ms")
                        step = it
                    }
                }
            val turn = SpokenTurn()
            var worked = false
            var end: LiveOutcome? = null
            combine(chat.items, chat.busy) { items, busy -> items to busy }.first { (items, busy) ->
                worked = worked || busy
                val reply = if (busy) null else VoiceNarration.reply(items, mine)
                val failure = if (busy) null else VoiceNarration.failure(items, mine)
                val over = !busy && (worked || reply != null || failure != null)
                turn.next(items, mine, narration(), finished = over && failure == null).forEach {
                    if (quiet) log("first words after ${now() - began} ms")
                    quiet = false
                    spoke = true
                    report(LiveStep.Line(it))
                }
                if (over) {
                    failure?.let { report(LiveStep.Line(it)) }
                    end =
                        when {
                            failure != null -> LiveOutcome(failure, Effect.FAILED)
                            reply != null -> LiveOutcome(reply, Effect.CHANGED)
                            else -> LiveOutcome(LiveText.STOPPED, Effect.UNKNOWN)
                        }
                }
                over
            }
            waiting.cancel()
            act.cancel()
            log("request took ${now() - began} ms")
            checkNotNull(end)
        }

    override fun hold() = hold.hold()

    override fun release() = hold.release()

    /** Cutting the call stops the chat's turn, and with it the turn's cards and permissions. */
    override fun renew() = Unit

    override fun end() = Unit

    override fun show() = onShow()

    private companion object {
        const val TITLE_CHARS = 120
        const val SEND_MS = 20_000L
        const val PATIENCE_MS = 2_500L

        /** After this long without a word the current step is said, each step once. */
        const val NEWS_MS = 12_000L
        const val STOP_MS = 5_000L
    }
}
