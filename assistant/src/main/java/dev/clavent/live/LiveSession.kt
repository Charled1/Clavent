package dev.clavent.live

import dev.clavent.mcp.Effect
import dev.clavent.voice.VoiceFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A live talk in which speech and phone work run at the same time (ADR-0105). It knows no service, no screen and no
 * Android: a [LiveProvider] talks, [LiveHands] act through the policy, a [LivePlayer] is the loudspeaker.
 *
 * Speech never stops the hands; only the stop word, a takeover, a pause or the end does. Every public function may be
 * called from any thread: it only queues, and one coroutine owns all state. [log] gets states, never speech or
 * arguments.
 */
@Suppress("TooManyFunctions") // One state machine; its transitions are small and belong together.
class LiveSession(
    private val scope: CoroutineScope,
    private val parts: LiveParts,
    private val setup: LiveSetup,
    private val now: () -> Long,
    private val log: (String) -> Unit = {},
) {
    private val limits = setup.limits
    private val inbox = Channel<() -> Unit>(Channel.UNLIMITED)
    private val started = AtomicBoolean(false)
    private val meter = LiveMeter(setup.rates)
    private val work = LiveWork(scope, parts.hands, setup, now) { post(it) }

    private val _view = MutableStateFlow(LiveView())
    val view: StateFlow<LiveView> = _view

    private var phase = LivePhase.IDLE
    private var voice = LiveVoice.QUIET
    private var paused: LivePause? = null
    private var summary: LiveSummary? = null
    private var heard = ""
    private var said = ""
    private var nearLimit = false
    private var userHasIt = false

    @Volatile private var muted = false

    @Volatile private var link: LiveLink? = null

    /** News of an older link or dial attempt is ignored. */
    private var generation = 0
    private var dialing: Job? = null
    private var attempts = 0
    private var outageSince = 0L
    private var linkSince = 0L
    private var renewBy: Long? = null
    private var wasLive = false
    private var resumeToken: String? = null

    /** Results that ended while nobody was connected. */
    private val outbox = mutableListOf<LiveCommand.Result>()
    private val lastWords = ArrayDeque<String>()

    private val tape = LiveTape()
    private var item = ""
    private var cutItem: String? = null

    /** Sentences of the cut reply that came while it was not yet clear whether anybody spoke. */
    private val heldLines = mutableListOf<LiveEvent.Speech>()

    /** "Tamam Clavent" came with a request: answer it, then close. */
    private var leaving = false
    private var answered = false
    private var activeAt = 0L
    private var phaseAt = 0L

    init {
        work.onResult = ::deliver
        work.onLine = { run, text -> send(LiveCommand.Line(run.call.id, text)) }
        work.onCard = { send(LiveCommand.Progress(it.call.id, LiveText.NEEDS_YOU, aloud = true)) }
    }

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            val ticker =
                launch {
                    while (true) {
                        delay(TICK_MS)
                        post(::tick)
                    }
                }
            try {
                enter(LivePhase.CONNECTING)
                outageSince = now()
                dial(0)
                publish()
                while (phase != LivePhase.ENDED) {
                    inbox.receive()()
                    publish()
                }
            } finally {
                // The app's scope may die first: the phone must not stay held and the link must not stay paid.
                if (phase != LivePhase.ENDED) finish(LiveEnd.STOPPED)
                inbox.close()
                publish()
                ticker.cancel()
            }
        }
    }

    /** Microphone sound; dropped unless the link is open and the user did not mute. */
    fun mic(pcm: ByteArray) {
        if (!muted) link?.send(LiveCommand.Mic(pcm))
    }

    fun mute(on: Boolean) = post { muted = on }

    /** The phone itself heard the user over the reply (ADR-0054); quicker than waiting for the service to say so. */
    fun bargeIn() = post(::userSpeaks)

    fun playerQuiet() =
        post {
            if (voice == LiveVoice.SPEAKING) voice = LiveVoice.QUIET
            activeAt = now()
            if (leaving && answered) finish(LiveEnd.GOODBYE)
        }

    /** The user touched the screen or pressed "Devral": the phone is theirs, the talk goes on. */
    fun takeOver() = post(::take)

    fun handBack() = post(::giveBack)

    private fun take() {
        if (userHasIt || phase == LivePhase.ENDED) return
        userHasIt = true
        log("taken over")
        parts.hands.hold()
        parts.hands.renew()
        work.cut(LiveText.TAKEN)
    }

    private fun giveBack() {
        if (!userHasIt) return
        userHasIt = false
        activeAt = now()
        log("given back")
        parts.hands.release()
        send(LiveCommand.Note(LiveText.GIVEN_BACK))
    }

    fun stopWork() = post(::stopHands)

    /** A phone call, the lock screen, a headset that went away: silence, no paid link, no work until [resume]. */
    fun pause(why: LivePause) = post { hold(why) }

    fun resume() =
        post {
            if (phase != LivePhase.PAUSED) return@post
            paused = null
            enter(if (wasLive) LivePhase.RECONNECTING else LivePhase.CONNECTING)
            outageSince = now()
            attempts = 0
            dial(0)
        }

    fun end(why: LiveEnd = LiveEnd.USER) = post { finish(why) }

    private fun post(action: () -> Unit) {
        inbox.trySend(action)
    }

    // Connection

    private fun dial(afterMs: Long) {
        val mine = ++generation
        dialing =
            scope.launch {
                delay(afterMs)
                post { if (mine == generation) open(mine) }
            }
    }

    private fun open(mine: Int) {
        val start =
            LiveStart(
                instructions = setup.instructions,
                tools = setup.tools,
                resume = resumeToken,
                recap = LiveText.recap(lastWords.toList(), work.done.takeLast(RECAP_CALLS)),
            )
        dialing =
            scope.launch {
                var opened: LiveLink? = null
                val failure =
                    try {
                        withTimeoutOrNull(limits.openMs) { opened = parts.provider.open(start) }
                        LiveFailure.NETWORK
                    } catch (e: LiveRefused) {
                        e.failure
                    } catch (e: CancellationException) {
                        opened?.close()
                        throw e
                    } catch (
                        @Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception,
                    ) {
                        LiveFailure.NETWORK
                    }
                val got = opened
                val told =
                    inbox.trySend {
                        when {
                            got != null -> connected(mine, got)
                            mine == generation -> lost(failure)
                        }
                    }
                if (told.isFailure) got?.close()
            }
    }

    private fun connected(
        mine: Int,
        opened: LiveLink,
    ) {
        if (mine != generation) {
            opened.close()
            return
        }
        link = opened
        linkSince = now()
        activeAt = now()
        renewBy = null
        meter.open(now())
        val fresh = wasLive && !opened.resumed
        wasLive = true
        enter(LivePhase.LIVE)
        if (fresh) work.forget()
        val missed = outbox.toList()
        outbox.clear()
        missed.forEach { deliver(it, waited = !fresh) }
        if (fresh && userHasIt) send(LiveCommand.Note(LiveText.TAKEN))
        scope.launch {
            for (event in opened.events) post { if (mine == generation) on(event) }
            post { if (mine == generation) lost(LiveFailure.NETWORK) }
        }
        work.next()
    }

    private fun lost(failure: LiveFailure) {
        hangUp()
        silence()
        if (attempts == 0) outageSince = now()
        val wait = if (attempts == 0) FIRST_RETRY_MS else (FIRST_RETRY_MS shl attempts).coerceAtMost(LAST_RETRY_MS)
        when {
            !failure.retry -> finish(ending(failure))
            now() + wait - outageSince > limits.reconnectMs -> finish(LiveEnd.NETWORK)
            else -> {
                attempts++
                enter(if (wasLive) LivePhase.RECONNECTING else LivePhase.CONNECTING)
                dial(wait)
            }
        }
    }

    private fun ending(failure: LiveFailure): LiveEnd =
        when (failure) {
            LiveFailure.AUTH -> LiveEnd.AUTH
            LiveFailure.QUOTA -> LiveEnd.QUOTA
            LiveFailure.REJECTED -> LiveEnd.PROVIDER
            LiveFailure.NETWORK, LiveFailure.BUSY -> LiveEnd.NETWORK
        }

    private fun hangUp() {
        generation++
        dialing?.cancel()
        dialing = null
        val open = link ?: return
        link = null
        meter.close(now())
        open.close()
    }

    // What the service says

    private fun on(event: LiveEvent) {
        if (phase != LivePhase.LIVE) return
        when (event) {
            LiveEvent.UserSpeaking -> userSpeaks()
            is LiveEvent.UserSaid -> userSaid(event)
            LiveEvent.Interrupted -> cutVoice(tell = false)
            is LiveEvent.Audio -> hearReply(event)
            is LiveEvent.Saying -> caption(event)
            is LiveEvent.Speech -> speak(event)
            LiveEvent.FalseStart -> falseStart()
            LiveEvent.TurnDone -> turnDone()
            else -> onService(event)
        }
    }

    private fun onService(event: LiveEvent) {
        when (event) {
            is LiveEvent.Call -> {
                activeAt = now()
                answered = false
                work.take(event.call, LiveText.TAKEN.takeIf { userHasIt })
                work.next()
            }
            is LiveEvent.CallCancelled -> work.withdraw(event.id)
            is LiveEvent.ResumeToken -> resumeToken = event.token
            is LiveEvent.EndingSoon -> renewBy = now() + event.leftMs - RENEW_MARGIN_MS
            is LiveEvent.Usage -> meter.report(event.total)
            is LiveEvent.Failed -> lost(event.failure)
            else -> Unit
        }
    }

    private fun userSpeaks() {
        if (phase != LivePhase.LIVE) return
        activeAt = now()
        cutVoice(tell = true)
        voice = LiveVoice.LISTENING
    }

    private fun userSaid(event: LiveEvent.UserSaid) {
        activeAt = now()
        val words = VoiceFlow.heard(event.text)
        heard = words.text
        if (!event.final) return
        if (voice == LiveVoice.LISTENING) voice = LiveVoice.QUIET
        said = ""
        heldLines.clear()
        work.newRequest()
        leaving = words.ended
        answered = false
        when {
            words.ended && words.text.isBlank() -> finish(LiveEnd.GOODBYE)
            words.text.isNotBlank() -> obey(words.text)
        }
    }

    private fun obey(words: String) {
        when (LiveWords.of(words, userHasIt)) {
            LiveWord.STOP -> stopHands()
            LiveWord.TAKE -> take()
            LiveWord.GIVE -> giveBack()
            LiveWord.SHOW -> parts.hands.show()
            null -> {
                lastWords += words.take(RECAP_CHARS)
                while (lastWords.size > RECAP_WORDS) lastWords.removeFirst()
                send(LiveCommand.Ask(words))
            }
        }
    }

    private fun speak(event: LiveEvent.Speech) {
        if (event.item == cutItem) {
            if (voice == LiveVoice.LISTENING) heldLines += event
            return
        }
        activeAt = now()
        answered = false
        said = event.text
        item = event.item
        voice = LiveVoice.SPEAKING
        parts.player.say(event.item, event.text)
    }

    private fun falseStart() {
        if (voice != LiveVoice.LISTENING) return
        val back = cutItem != null && cutItem == item && parts.player.resume()
        voice = if (back) LiveVoice.SPEAKING else LiveVoice.QUIET
        if (back) cutItem = null
        val missed = heldLines.toList()
        heldLines.clear()
        if (back) missed.forEach(::speak)
    }

    private fun hearReply(event: LiveEvent.Audio) {
        if (event.item == cutItem) return
        activeAt = now()
        answered = false
        item = event.item
        voice = LiveVoice.SPEAKING
        parts.player.play(event.item, event.pcm)
    }

    private fun caption(event: LiveEvent.Saying) {
        if (event.item == cutItem) return
        said = if (event.item == item) said + event.text else event.text
        item = event.item
    }

    private fun turnDone() {
        if (!leaving || !work.idle) return
        if (voice == LiveVoice.SPEAKING) answered = true else finish(LiveEnd.GOODBYE)
    }

    private fun cutVoice(tell: Boolean) {
        if (voice != LiveVoice.SPEAKING) return
        val heardMs = parts.player.cut()
        cutItem = item
        voice = LiveVoice.QUIET
        if (tell) send(LiveCommand.Cut(item, heardMs))
    }

    private fun silence() {
        if (voice == LiveVoice.SPEAKING) parts.player.cut()
        voice = LiveVoice.QUIET
    }

    // What the hands say

    private fun deliver(
        result: LiveCommand.Result,
        waited: Boolean,
    ) {
        activeAt = now()
        when {
            link == null -> outbox += result
            waited -> send(result)
            else -> send(LiveCommand.Note(LiveText.late(result)))
        }
        if (phase == LivePhase.LIVE) work.next()
        if (phase == LivePhase.CLOSING && work.running == null) finish(closingFor)
    }

    private fun stopHands() {
        log("work stopped")
        parts.hands.renew()
        work.cut(LiveText.STOPPED)
    }

    private fun send(command: LiveCommand) {
        link?.send(command)
    }

    // Limits

    private var closingFor = LiveEnd.TIME

    private fun tick() {
        val waited = now() - phaseAt
        when (phase) {
            LivePhase.PAUSED -> if (waited >= limits.pausedMs) finish(LiveEnd.IDLE)
            LivePhase.CLOSING -> if (waited >= limits.closeMs) finish(closingFor)
            LivePhase.LIVE -> tickLive()
            else -> Unit
        }
    }

    private fun tickLive() {
        if (attempts > 0 && now() - linkSince >= STABLE_MS) attempts = 0
        val over = capReached(1.0)
        when {
            over != null -> close(over)
            work.idle && voice != LiveVoice.SPEAKING && now() - activeAt >= limits.quietMs ->
                if (leaving) finish(LiveEnd.GOODBYE) else hold(LivePause.QUIET)
            renewBy?.let { now() >= it || voice == LiveVoice.QUIET } == true -> {
                log("link renewed before the service closes it")
                hangUp()
                silence()
                enter(LivePhase.RECONNECTING)
                outageSince = now()
                dial(0)
            }
            else -> tellProgress()
        }
    }

    private fun tellProgress() {
        if (!nearLimit && capReached(WARN_AT) != null) {
            nearLimit = true
            send(LiveCommand.Note(LiveText.NEAR_LIMIT))
        }
        val run = work.running?.takeIf { !it.needsYou && now() - it.progressAt >= limits.progressMs } ?: return
        run.progressAt = now()
        val text = LiveText.progress(run.label, (now() - run.startedAt) / TICK_MS)
        send(LiveCommand.Progress(run.call.id, text, aloud = false))
    }

    private fun capReached(share: Double): LiveEnd? {
        val cost = meter.cost(now())
        return when {
            meter.activeMs(now()) >= limits.maxMs * share -> LiveEnd.TIME
            limits.maxCostMicros > 0 && cost != null && cost >= limits.maxCostMicros * share -> LiveEnd.COST
            else -> null
        }
    }

    /** A cap closes the paid link now, but lets the running call finish so nothing stays half done. */
    private fun close(why: LiveEnd) {
        val run = work.running
        if (run == null || run.needsYou) {
            finish(why)
            return
        }
        closingFor = why
        hangUp()
        silence()
        work.waiting.clear()
        enter(LivePhase.CLOSING)
    }

    private fun hold(why: LivePause) {
        if (phase != LivePhase.LIVE && phase != LivePhase.CONNECTING && phase != LivePhase.RECONNECTING) return
        paused = why
        hangUp()
        silence()
        enter(LivePhase.PAUSED)
        work.cut(LiveText.PAUSED)
    }

    private fun finish(why: LiveEnd) {
        if (phase == LivePhase.ENDED) return
        hangUp()
        silence()
        enter(LivePhase.ENDED)
        val unfinished = work.running?.let { LiveDone(it.call.tool, it.title.ifBlank { it.label }, Effect.UNKNOWN) }
        work.waiting.clear()
        work.running?.job?.cancel()
        // The turn ends before the phone is released, so a call that waited at the gate cannot slip through.
        parts.hands.end()
        if (userHasIt) parts.hands.release()
        userHasIt = false
        tape.mark(now(), LiveVoice.QUIET, LiveHandsState.FREE, "")
        summary = LiveSummary(why, meter.activeMs(now()), meter.cost(now()), work.done + listOfNotNull(unfinished), tape.all())
    }

    private fun enter(to: LivePhase) {
        phase = to
        phaseAt = now()
        log("phase $to")
    }

    private fun publish() {
        val run = work.running
        val hands =
            when {
                userHasIt -> LiveHandsState.USER_HAS_IT
                run == null || phase == LivePhase.ENDED -> LiveHandsState.FREE
                run.needsYou -> LiveHandsState.NEEDS_YOU
                else -> LiveHandsState.WORKING
            }
        if (phase != LivePhase.ENDED) tape.mark(now(), voice, hands, run?.label.orEmpty())
        _view.value =
            LiveView(
                phase = phase,
                voice = voice,
                hands = hands,
                paused = paused,
                job = run?.takeIf { phase != LivePhase.ENDED }?.let { LiveJob(it.call.tool, it.label, it.startedAt) },
                waiting = work.waiting.size,
                heard = heard,
                said = said,
                muted = muted,
                activeMs = meter.activeMs(now()),
                costMicros = meter.cost(now()),
                nearLimit = nearLimit,
                summary = summary,
                tape = tape.recent(now() - TAPE_MS),
                at = now(),
            )
    }

    private companion object {
        const val TICK_MS = 1_000L
        const val FIRST_RETRY_MS = 500L
        const val LAST_RETRY_MS = 8_000L
        const val STABLE_MS = 10_000L
        const val RENEW_MARGIN_MS = 5_000L
        const val WARN_AT = 0.8
        const val RECAP_CALLS = 20
        const val TAPE_MS = 20_000L
        const val RECAP_WORDS = 6
        const val RECAP_CHARS = 300
    }
}
