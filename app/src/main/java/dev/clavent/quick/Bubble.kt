package dev.clavent.quick

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.bubble.BubblePanel
import dev.clavent.bubble.BubblePanelActions
import dev.clavent.bubble.BubblePanelUi
import dev.clavent.bubble.MAX_SCREEN_ACTION_STEPS
import dev.clavent.bubble.ScreenActionPreviewUi
import dev.clavent.bubble.ScreenDoOutcome
import dev.clavent.bubble.ScreenLookOutcome
import dev.clavent.bubble.ScreenSendPreviewUi
import dev.clavent.bubble.backgroundWorkRunningNow
import dev.clavent.bubble.buildScreenDoPrompt
import dev.clavent.bubble.buildScreenSendPreview
import dev.clavent.bubble.planScreenDo
import dev.clavent.bubble.screenLookPromptText
import dev.clavent.bubble.shouldShowScreenPreview
import dev.clavent.chat.ChatSession
import dev.clavent.chat.ChatWork
import dev.clavent.chat.StreamEvent
import dev.clavent.chat.TurnEnd
import dev.clavent.mcp.AgentStatus
import dev.clavent.mcp.Doing
import dev.clavent.mcp.PauseGate
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.GrantSpan
import dev.clavent.policy.ScreenPrivacyDecision
import dev.clavent.policy.ScreenTurnLock
import dev.clavent.settings.AppSettings
import dev.clavent.tools.apps.InstalledApps
import dev.clavent.tools.screen.PhoneAccessibilityService
import dev.clavent.tools.screen.ScreenDoBudget
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.screenContextPrefix
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.voice.VoiceController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Floating Claude bubble over every app.
 *
 * - Tap: the card (quick chat about the app underneath, with Summarise / Translate / Open app / Hide).
 * - Double tap: Clavent looks at the screen underneath at once (the card opens instead when no app is behind or Clavent is busy).
 * - Hold: push-to-talk; release sends what was heard, a drag cancels it.
 * - Drag: move it; it glides to the nearest edge. Dropping it on the target at the bottom hides it until the app is opened.
 * - A permission question shows as a card beside the bubble with Allow / Deny, so it is answered without leaving the app.
 * - Mascot pose is the state; the pill beside it says what Clavent is doing — tapping it expands the panel.
 * - Left alone it fades, so it does not sit on top of what the user is reading.
 *
 * [onScreenTurn] marks the next turn as being about the user's own screen (see AgentScreen.userScreenTurn).
 */
class Bubble(
    internal val context: Context,
    internal val chat: ChatSession,
    internal val approvals: ApprovalCenter,
    private val onScreenTurn: () -> Unit = {},
) {
    private val prefs = context.getSharedPreferences("bubble", Context.MODE_PRIVATE)
    internal val wm = context.getSystemService(WindowManager::class.java)
    private val apps = InstalledApps(context)

    // Tied to keep-alive (G-7/O12): a stopped bubble stays down until start() revives it (START_STICKY, in-process).
    internal var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())
    private val density get() = context.resources.displayMetrics.density

    internal fun dp(v: Int) = (v * density).toInt()

    internal var root: View? = null
    internal var rootLp: WindowManager.LayoutParams? = null
    private var stateJob: Job? = null

    /** Hold-to-talk is listening (drives the LISTENING mood). */
    private var listening = false
    private var refreshMood: () -> Unit = {}

    /** The bubble's own microphone (spec §4a): foreground only while a finger holds the bubble. */
    private var voice: VoiceController? = null

    /** The one window beside the bubble: status pill or approval card. */
    internal var side: View? = null
    internal var sideKind = Side.NONE

    /** Claude is working or waiting for an answer: the bubble stays fully out. */
    private val positionMessages = MutableSharedFlow<String>(extraBufferCapacity = 16)

    fun positionOpened(message: String) {
        positionMessages.tryEmit(message)
    }

    @Volatile private var busyNow = false
    internal var sideLp: WindowManager.LayoutParams? = null
    internal var dismissTarget: View? = null

    internal val words: Words = { id, args -> context.getString(id, *args) }

    internal enum class Side { NONE, LABEL, APPROVAL }

    /** What the side card shows right now (Stitch 27 panel); the ComposeView recomposes when this changes. */
    internal var panelUi by mutableStateOf<BubblePanelUi?>(null)

    private val panelActions: BubblePanelActions =
        object : BubblePanelActions {
            override val onHeader: () -> Unit = {
                removeSide()
                open(voice = false)
            }
            override val onStopAll: () -> Unit = { context.startActivity(StopAllActivity.intent(context)) }
            override val onOpenApp: () -> Unit = { open(voice = false) }
            override val onMic: () -> Unit = { open(voice = true) }
            override val onExpand: () -> Unit = { expandSide() }
            override val onInteract: () -> Unit = { onSideInteract() }
            override val onApprove: (Int, GrantSpan) -> Unit =
                { id, span -> resolveBubbleApproval(id, true, span) }
            override val onDeny: (Int) -> Unit = { resolveBubbleApproval(it, false) }
            override val onApproveInApp: () -> Unit = {
                removeSide()
                val intent = Intent(context, MainActivity::class.java)
                intent.putExtra(
                    MainActivity.EXTRA_TAB,
                    Destination.CHAT.name,
                )
                intent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
                context.startActivity(intent)
            }
            override val onPreviewSend: () -> Unit = { confirmPendingScreenLook() }
            override val onPreviewCancel: () -> Unit = { cancelPendingScreenLook() }
        }

    /** True while one of our own screens is in front: the bubble would only cover the chat there. */
    private val suppressed = MutableStateFlow(false)

    /** A live talk (ADR-0105) shows its own strip, with the same state and cards. */
    private val liveTalk = MutableStateFlow(false)

    fun setLiveTalk(on: Boolean) {
        liveTalk.value = on
    }

    fun setSuppressed(on: Boolean) {
        suppressed.value = on
    }

    /** Dropped on the hide target: gone until the app is opened again (sync() is called on resume). */
    private var hiddenByUser = false

    val enabled get() = prefs.getBoolean("enabled", false)

    fun canShow() = Settings.canDrawOverlays(context)

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean("enabled", on).apply()
        sync()
    }

    fun sync() =
        scope.launch {
            hiddenByUser = false
            if (enabled && canShow()) show() else hide()
        }

    /**
     * (Re)ties the bubble to its owner (G-7/O12): called from KeepAliveService.onCreate; revives a stopped
     * scope (START_STICKY can restart the service in-process) and brings the window back if it is enabled.
     */
    fun start() {
        if (!scope.isActive) scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        sync()
    }

    /** Frees the bubble's scope and takes its windows down (G-7/O12): called from KeepAliveService.onDestroy. */
    fun stop() {
        scope.cancel()
        hide()
        voice?.shutdown()
        voice = null
    }

    // ---------------------------------------------------------------- bubble window

    @SuppressLint("ClickableViewAccessibility")
    internal fun show() {
        if (root != null) return
        val size = dp(DISC_DP)
        val margin = dp(MARGIN_DP)
        val win = size + 2 * margin
        // The face of the app icon, drawn by its own view; its wings reach over the disc, so it fills the whole window.
        val disc = ClaventMascotView(context)
        val v =
            FrameLayout(context).apply {
                contentDescription = context.getString(moodLabel(BubbleMood.IDLE))
                addView(disc, FrameLayout.LayoutParams(win, win))
            }

        fun setMood(
            m: BubbleMood,
            percent: Int?,
        ) {
            disc.mood = m
            disc.progress = percent?.let { it / 100f }
            v.contentDescription = context.getString(moodLabel(m))
        }
        val metrics = context.resources.displayMetrics
        val lp =
            WindowManager.LayoutParams(
                win,
                win,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = prefs.getInt("x", metrics.widthPixels - win).coerceIn(0, (metrics.widthPixels - win).coerceAtLeast(0))
                y = prefs.getInt("y", metrics.heightPixels / 2).coerceIn(0, (metrics.heightPixels - win).coerceAtLeast(0))
            }

        // Left alone it tucks half off the edge and fades; touch/state change brings it back (position stays untucked).
        var tuck: ValueAnimator? = null
        var tucked = false
        var snap = emptyList<ValueAnimator>()
        var press: ValueAnimator? = null
        var lean: ValueAnimator? = null
        var touching = false
        val edgeX = { m: DisplayMetrics -> if (lp.x + win / 2 < m.widthPixels / 2) 0 else m.widthPixels - win }

        fun place(
            x: Int = lp.x,
            y: Int = lp.y,
        ) {
            if (x == lp.x && y == lp.y) return
            lp.x = x
            lp.y = y
            if (v.isAttachedToWindow) {
                wm.updateViewLayout(v, lp)
                positionSide()
            }
        }

        fun stopMoving() {
            tuck?.cancel()
            snap.forEach { it.cancel() }
        }

        fun slideTo(
            target: Int,
            animate: Boolean,
        ) {
            stopMoving()
            if (animate) tuck = springMove(lp.x.toFloat(), target.toFloat(), Give.TUCK) { place(x = it.roundToInt()) } else place(x = target)
        }

        fun squeeze(
            scale: Float,
            give: Give,
        ) {
            press?.cancel()
            press =
                springMove(disc.scaleX, scale, give) {
                    disc.scaleX = it
                    disc.scaleY = it
                }
        }
        val rest =
            Runnable {
                if (!mayTuck(sideKind != Side.NONE, busyNow, touching, snap.any { it.isRunning })) return@Runnable
                val m = context.resources.displayMetrics
                val edge = edgeX(m)
                val hidden = margin + size / 2
                tucked = true
                slideTo(if (edge == 0) -hidden else edge + hidden, animate = true)
                v.animate().alpha(REST_ALPHA).setDuration(TUCK_MS).start()
            }

        fun wake(animate: Boolean) {
            handler.removeCallbacks(rest)
            v.animate().cancel()
            v.alpha = 1f
            if (tucked) {
                tucked = false
                val m = context.resources.displayMetrics
                slideTo(if (lp.x < m.widthPixels / 2 - win / 2) 0 else m.widthPixels - win, animate)
            }
            handler.postDelayed(rest, REST_AFTER_MS)
        }

        fun wake() = wake(animate = true)
        wakeUp = ::wake

        val slop = ViewConfiguration.get(context).scaledTouchSlop
        val speed = VelocityTracker.obtain()

        // The window moves with the finger, so the speed is measured on the screen, not in the window.
        fun track(e: MotionEvent) {
            val onScreen = MotionEvent.obtain(e).apply { setLocation(e.rawX, e.rawY) }
            speed.addMovement(onScreen)
            onScreen.recycle()
            speed.computeCurrentVelocity(1000)
        }
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var longPressed = false
        // Double tap: the first tap waits one double-tap window before it opens the card.
        var lastUpMs: Long? = null
        val singleTap =
            Runnable {
                lastUpMs = null
                if (!expandSide()) open(voice = false)
            }
        // Push-to-talk: the take ends on release (finishListening) or when the recogniser ends it by itself.
        var released = false
        var heard: String? = null
        lateinit var holdTimeout: Runnable

        fun endHold() {
            handler.removeCallbacks(holdTimeout)
            listening = false
            voice?.setForeground(false)
            refreshMood()
        }

        fun sendHold() {
            val text = heard.orEmpty()
            endHold()
            val label = foregroundAppLabel()
            when (pressOutcome(moved, text, chat.anyBusy.value)) {
                PressOutcome.SEND -> {
                    if (label != null) onScreenTurn()
                    chat.openMain()
                    chat.send(pushToTalkMessage(label, text))
                }
                PressOutcome.TO_CARD ->
                    context.startActivity(QuickChatActivity.intent(context, label, prompt = text.trim()))
                PressOutcome.NOTHING, PressOutcome.CANCEL_FOR_DRAG -> Unit
            }
        }
        holdTimeout = Runnable { endHold() }
        val longPress =
            Runnable {
                longPressed = true
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                handler.removeCallbacks(singleTap)
                lastUpMs = null
                released = false
                heard = null
                val vc = voice ?: VoiceController(context).also { voice = it }
                vc.setForeground(true)
                listening = true
                refreshMood()
                vc.startListening(
                    onPartial = {},
                    onFinal = { text ->
                        heard = text
                        // Said and finished while the finger is still down: it goes when the finger lifts.
                        if (released) sendHold()
                    },
                    onError = { e ->
                        endHold()
                        if (holdFallback(e)) open(voice = true)
                    },
                )
            }
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    stopMoving()
                    lean?.cancel()
                    speed.clear()
                    track(e)
                    // A tucked bubble jumps back at once so the drag starts from where the finger is.
                    wake(animate = false)
                    // No tucking under the finger; the idle timer restarts when it lifts.
                    touching = true
                    handler.removeCallbacks(rest)
                    downX = e.rawX
                    downY = e.rawY
                    startX = lp.x
                    startY = lp.y
                    moved = false
                    longPressed = false
                    squeeze(PRESSED_SCALE, Give.PRESS)
                    handler.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    track(e)
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!moved && (abs(dx) > slop || abs(dy) > slop)) {
                        moved = true
                        handler.removeCallbacks(longPress)
                        // A drag also drops a tap still waiting for its double-tap window (spec §4 "Dokunuş önceliği").
                        handler.removeCallbacks(singleTap)
                        lastUpMs = null
                        // Dragging a held bubble cancels the take; the drag goes on as usual.
                        if (listening) {
                            voice?.cancelListening()
                            endHold()
                        }
                        if (sideKind != Side.APPROVAL) removeSide()
                        showDismissTarget(true)
                    }
                    if (moved) {
                        place(startX + dx.toInt(), startY + dy.toInt())
                        // It leans into the way it is pulled.
                        if (ValueAnimator.areAnimatorsEnabled()) {
                            val pull = (speed.xVelocity / density / LEAN_DP_PER_DEGREE).coerceIn(-LEAN_MAX, LEAN_MAX)
                            disc.rotation += (pull - disc.rotation) * LEAN_FOLLOW
                        }
                        highlightDismiss(overDismiss(lp, win))
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPress)
                    touching = false
                    handler.removeCallbacks(rest)
                    handler.postDelayed(rest, REST_AFTER_MS)
                    squeeze(1f, Give.RELEASE)
                    if (disc.rotation != 0f) lean = springMove(disc.rotation, 0f, Give.RELEASE) { disc.rotation = it }
                    if (moved) {
                        val dropHide = overDismiss(lp, win)
                        showDismissTarget(false)
                        if (dropHide) {
                            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            // Back to where it was, so it reappears in its usual place.
                            lp.x = startX
                            lp.y = startY
                            hideByUser()
                        } else {
                            // It flies on as it was thrown, to the edge it would reach, and stays inside the screen.
                            val m = context.resources.displayMetrics
                            val toX = if (thrownTo(lp.x + win / 2f, speed.xVelocity) < m.widthPixels / 2f) 0 else m.widthPixels - win
                            val toY = thrownTo(lp.y.toFloat(), speed.yVelocity).roundToInt().coerceIn(0, (m.heightPixels - win).coerceAtLeast(0))
                            prefs.edit().putInt("x", toX).putInt("y", toY).apply()
                            snap =
                                listOf(
                                    springMove(lp.x.toFloat(), toX.toFloat(), Give.SNAP, speed.xVelocity) { place(x = it.roundToInt()) },
                                    springMove(lp.y.toFloat(), toY.toFloat(), Give.SNAP, speed.yVelocity) { place(y = it.roundToInt()) },
                                )
                        }
                    } else if (longPressed) {
                        released = true
                        when {
                            !listening -> Unit
                            e.actionMasked == MotionEvent.ACTION_CANCEL -> {
                                voice?.cancelListening()
                                endHold()
                            }
                            heard != null -> sendHold()
                            else -> {
                                voice?.finishListening()
                                // A recogniser that never answers must not leave the bubble listening.
                                handler.postDelayed(holdTimeout, HOLD_RESULT_MS)
                            }
                        }
                    } else if (e.actionMasked == MotionEvent.ACTION_UP) {
                        val now = e.eventTime
                        val window = ViewConfiguration.getDoubleTapTimeout().toLong()
                        if (secondTapIsDouble(lastUpMs, now, window)) {
                            handler.removeCallbacks(singleTap)
                            lastUpMs = null
                            val label = foregroundAppLabel()
                            when (doubleTapAction(label, chat.anyBusy.value)) {
                                DoubleTapAction.SEND_SCREEN -> onDoubleTapLook(label!!)
                                DoubleTapAction.OPEN_CARD -> open(voice = false)
                            }
                        } else {
                            lastUpMs = now
                            handler.postDelayed(singleTap, window)
                        }
                    }
                }
            }
            true
        }
        wm.addView(v, lp)
        root = v
        rootLp = lp
        disc.scaleX = PRESSED_SCALE
        disc.scaleY = PRESSED_SCALE
        squeeze(1f, Give.RELEASE)
        wake()

        stateJob =
            scope.launch {
                var latest: State? = null
                var wasActive = false
                // The end on show, and one that came while something else still worked.
                var end: TurnEnd? = null
                var ended: TurnEnd? = null
                var closing: Job? = null
                var turning: Job? = null
                val steady = SteadyLine(SystemClock::elapsedRealtime)

                fun percent() = latest?.takeIf { busyNow }?.let { bubblePercent(it.steps, it.work.running) }
                refreshMood = { setMood(bubbleMood(steady.shown, latest?.approval != null, listening, end), percent()) }

                fun closeAfter(ms: Long) {
                    closing?.cancel()
                    closing =
                        launch {
                            delay(ms)
                            end = null
                            steady.offer(null)
                            refreshMood()
                            if (sideKind == Side.LABEL) removeSide(reset = true)
                        }
                }

                fun finish(how: TurnEnd) {
                    ended = null
                    turning?.cancel()
                    steady.offer(null)
                    if (latest?.hidden == true) return
                    end = how
                    sideController.onTaskFinished()
                    showLabel(context.getString(turnEndText(how)), compact = true)
                    wake()
                    refreshMood()
                    closeAfter(DONE_MS)
                }

                fun render(s: State) {
                    val waiting = s.approval != null
                    val header = bubbleHeader(s.work, waiting, s.paused, words)
                    val rows = bubbleRows(s.work, steady.shown, waiting)
                    if (s.approval != null) showApproval(s.approval, header, rows, percent()) else showLabel(header, stoppable = true, steps = rows, percent = percent())
                }

                /** The sentence that waits for its turn comes on time even if nothing else happens meanwhile. */
                fun turnOver() {
                    turning?.cancel()
                    if (steady.waitMs() == null) return
                    turning =
                        launch {
                            while (true) {
                                delay(steady.waitMs() ?: break)
                                if (!steady.tick()) continue
                                latest?.takeIf { busyNow && !it.hidden }?.let(::render)
                                refreshMood()
                            }
                        }
                }
                launch {
                    chat.ends.collect {
                        ended = it
                        if (!busyNow && latest != null) finish(it)
                    }
                }
                launch {
                    positionMessages.collect { message ->
                        // Give an active approval, voice recording or chat priority over a fill.
                        val ready =
                            withTimeoutOrNull(30_000L) {
                                while (busyNow || previewUp() || listening || closing?.isActive == true) delay(250L)
                                true
                            }
                        if (ready != true || suppressed.value || liveTalk.value) return@collect
                        end = TurnEnd.DONE
                        sideController.onTaskFinished()
                        showLabel(message, compact = true)
                        wake()
                        refreshMood()
                        closeAfter(DONE_MS)
                        closing?.join()
                    }
                }
                combine(
                    combine(chat.work, AgentStatus.doing, PauseGate.shared.paused, ::Triple),
                    approvals.pending,
                    combine(suppressed, liveTalk) { own, live -> own || live },
                    chat.steps,
                ) { (work, doing, paused), pending, hidden, steps ->
                    State(work, doing, paused, pending.firstOrNull(), hidden, steps)
                }.collect { s ->
                    v.visibility = if (s.hidden) View.GONE else View.VISIBLE
                    val active = s.work.running > 0 || s.doing != null || s.approval != null
                    busyNow = active
                    latest = s
                    if (active) {
                        if (!wasActive) ended = null
                        closing?.cancel()
                        end = null
                        steady.offer(bubbleLine(s.work, s.doing, s.paused, words))
                        turnOver()
                        wake()
                        feedSideController(s.approval != null, s.approval?.id)
                        scheduleExpandCollapse()
                    }
                    val how = ended
                    when {
                        s.hidden -> {
                            removeSide(reset = true)
                            if (!active) {
                                ended = null
                                steady.offer(null)
                            }
                        }
                        active -> render(s)
                        // A turn says itself how it ended. A single tool of a background job only pauses here: no "finished".
                        wasActive -> if (how != null) finish(how) else closeAfter(LINGER_MS)
                        closing?.isActive != true && sideShowing() && !previewUp() -> removeSide(reset = true)
                    }
                    refreshMood()
                    wasActive = active
                }
            }
    }

    private data class State(
        val work: ChatWork,
        val doing: Doing?,
        val paused: Boolean,
        val approval: ApprovalCenter.Pending?,
        val hidden: Boolean,
        val steps: StreamEvent.Steps? = null,
    )

    internal var wakeUp: () -> Unit = {}

    private fun hide() {
        stateJob?.cancel()
        wakeUp = {}
        removeSide(reset = true)
        showDismissTarget(false)
        handler.removeCallbacksAndMessages(null)
        // A take in progress dies with the window; the microphone is never left open behind a hidden bubble.
        if (listening) voice?.cancelListening()
        voice?.setForeground(false)
        listening = false
        root?.let { runCatching { wm.removeView(it) } }
        root = null
    }

    // ---------------------------------------------------------------- side window (pill / menu / approval)

    /** Plain label for the View-drawn hide target; the side card itself is Compose (below). */
    internal fun text(
        size: Float,
        color: Int = WHITE,
        bold: Boolean = false,
    ) = TextView(context).apply {
        setTextColor(color)
        textSize = size
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    /** Side card as a Compose view (Stitch 27), at most [PANEL_MAX_WIDTH_DP] wide, with its own lifecycle owner. */
    internal fun bubbleComposeView(): ComposeView =
        ComposeView(context).apply {
            tag = OverlayComposeOwner().also { it.install(this) }
            setContent {
                ClaventTheme(AppSettings.Theme.DARK) {
                    val ui = panelUi
                    if (ui != null) BubblePanel(ui, panelActions, Modifier.widthIn(max = PANEL_MAX_WIDTH_DP.dp))
                }
            }
        }

    // ---------------------------------------------------------------- pill expand / auto-collapse

    // ---------------------------------------------------------------- hide target

    // ---------------------------------------------------------------- actions

    /** The app the user is in. Only real apps: overlays and system parts have no launcher entry and mean nothing here. */
    internal fun foregroundApp(): String? =
        PhoneAccessibilityService.instance?.foregroundPackage
            ?.takeUnless { it == context.packageName }
            ?.takeIf { context.packageManager.getLaunchIntentForPackage(it) != null }

    /** Label of the app behind the bubble, or null when there is none worth talking about. */
    fun foregroundAppLabel(): String? = foregroundApp()?.let(apps::label)

    private fun open(voice: Boolean) {
        context.startActivity(QuickChatActivity.intent(context, foregroundAppLabel(), voice))
    }

    // ---------------------------------------------------------------- screen look ("bu ne", A1-A3)

    private val screenTurnLock = ScreenTurnLock()
    internal var pendingLook: PendingScreenLook? = null

    internal data class PendingScreenLook(
        val appLabel: String,
        val promptText: String,
        val preview: ScreenSendPreviewUi,
    )

    /** The preview waiting in the bubble panel or the quick card, if any. */
    fun pendingScreenPreview(): ScreenSendPreviewUi? = pendingLook?.preview

    /**
     * A "bu ne" request: the privacy gate decides what may be sent; with the preview setting on the
     * turn waits (pending) until [confirmPendingScreenLook], otherwise it is sent at once.
     */
    fun prepareScreenLook(
        appLabel: String,
        promptText: String,
        customText: String? = null,
    ): ScreenLookOutcome {
        val pending = pendingLook
        return when {
            pending != null -> ScreenLookOutcome.Preview(pending.preview)
            chat.anyBusy.value || !screenTurnLock.tryAcquire() -> {
                recordScreenBusy(isLook = true)
                ScreenLookOutcome.Busy
            }
            else -> {
                val decision = screenLookDecision(appLabel)
                recordLookDecision(decision)
                when (decision) {
                    is ScreenPrivacyDecision.Refuse -> {
                        screenTurnLock.release()
                        ScreenLookOutcome.Refused(decision.reason)
                    }
                    is ScreenPrivacyDecision.Allow -> {
                        val preview =
                            buildScreenSendPreview(
                                appLabel,
                                decision,
                                backgroundWorkRunning = backgroundWorkRunningNow(context),
                            )
                        val prompt = screenLookPromptText(promptText, customText)
                        pendingLook = PendingScreenLook(appLabel, prompt, preview)
                        val show = AppSettings(context).screenLookShowPreview.value
                        if (shouldShowScreenPreview(show, decision)) {
                            ScreenLookOutcome.Preview(preview)
                        } else {
                            confirmPendingScreenLook()
                            ScreenLookOutcome.Sent
                        }
                    }
                }
            }
        }
    }

    /** Gönder: sends the pending look turn and frees the turn lock. */
    fun confirmPendingScreenLook(): Boolean {
        val pending = pendingLook ?: return false
        pendingLook = null
        onScreenTurn()
        chat.openMain()
        chat.send(screenContextPrefix(pending.appLabel) + pending.promptText)
        screenTurnLock.release()
        if (panelUi?.screenPreview != null) removeSide(reset = true)
        return true
    }

    /** İptal: drops the pending look without sending anything. */
    fun cancelPendingScreenLook() {
        pendingLook = null
        screenTurnLock.release()
        if (panelUi?.screenPreview != null) removeSide(reset = true)
    }

    /** One-tap question about the screen underneath; the answer comes back in the pill and as a notification. */
    fun askAbout(
        appLabel: String,
        prompt: Int,
    ) {
        when (val outcome = prepareScreenLook(appLabel, context.getString(prompt))) {
            is ScreenLookOutcome.Preview -> showScreenPreviewPanel()
            is ScreenLookOutcome.Refused -> showRefusalToast(outcome.reason, appLabel)
            ScreenLookOutcome.Busy -> showBusyToast()
            ScreenLookOutcome.Sent -> Unit
        }
    }

    // ---------------------------------------------------------------- "Bunu yap" (A4/A5)

    private var pendingDo: PendingScreenDo? = null

    internal data class PendingScreenDo(
        val appLabel: String,
        val instruction: String,
        val preview: ScreenActionPreviewUi,
    )

    /** The "Bunu yap" plan preview waiting in the quick card, if any. */
    fun pendingScreenActionPreview(): ScreenActionPreviewUi? = pendingDo?.preview

    /**
     * A "Bunu yap" request: the same privacy gate as a look decides; a finance app never gets a
     * preview. The plan always waits for its own confirm — the preview setting is for looks only.
     * While another job holds the background screen (A8 lease) the request refuses as busy.
     */
    fun prepareScreenAction(
        appLabel: String,
        instruction: String?,
    ): ScreenDoOutcome {
        val text = instruction?.trim().orEmpty()
        return when {
            text.isEmpty() -> ScreenDoOutcome.BlankInstruction
            pendingLook != null || pendingDo != null -> {
                recordScreenBusy(isLook = false)
                ScreenDoOutcome.Busy
            }
            chat.anyBusy.value || !screenTurnLock.tryAcquire() -> {
                recordScreenBusy(isLook = false)
                ScreenDoOutcome.Busy
            }
            else -> {
                val outcome =
                    planScreenDo(
                        appLabel,
                        text,
                        screenLookDecision(appLabel),
                        busy = false,
                        leaseHeld = backgroundWorkRunningNow(context),
                    )
                recordDoDecision(outcome)
                when (outcome) {
                    is ScreenDoOutcome.Preview -> {
                        pendingDo = PendingScreenDo(appLabel, text, outcome.preview)
                        outcome
                    }
                    else -> {
                        screenTurnLock.release()
                        outcome
                    }
                }
            }
        }
    }

    /** Yap: arms the step budget, sends the "Bunu yap" turn and frees the turn lock. */
    fun confirmPendingScreenAction(): Boolean {
        val pending = pendingDo ?: return false
        pendingDo = null
        ScreenDoBudget.arm()
        onScreenTurn()
        val prompt =
            buildScreenDoPrompt(
                context.getString(R.string.bubble_prompt_do),
                pending.instruction,
                MAX_SCREEN_ACTION_STEPS,
            )
        chat.openMain()
        chat.send(screenContextPrefix(pending.appLabel) + prompt)
        disarmScreenDoBudgetWhenTurnEnds()
        screenTurnLock.release()
        return true
    }

    /** İptal: drops the pending "Bunu yap" plan; nothing was armed and nothing is sent. */
    fun cancelPendingScreenAction() {
        pendingDo = null
        screenTurnLock.release()
    }

    /** Hidden by the user (card's Hide or the drop target): gone until the app is opened again. */
    fun hideByUser() {
        hiddenByUser = true
        hide()
    }

    // "Küçük hap" state (pure logic in BubbleLogic): pill/strip/expanded/done, with its idle-collapse poll.
    internal val sideController = BubbleSideController(clock = { System.currentTimeMillis() })
    internal var expandJob: Job? = null

    internal companion object {
        const val STOP = 0xFFD98573.toInt()
        const val WHITE = 0xFFE4E0D5.toInt()
        const val PANEL = 0xFF262D4A.toInt()
        const val PANEL_STROKE = 0xFF39426A.toInt()
        const val PANEL_MAX_WIDTH_DP = 320
        const val DISC_DP = 56
        const val MARGIN_DP = 6
        const val DONE_MS = 8_000L

        /** A background job may be between two steps: its pill waits this long and then goes without a word. */
        const val LINGER_MS = 2_500L
        const val PRESSED_SCALE = 0.88f
        const val LEAN_MAX = 12f
        const val LEAN_DP_PER_DEGREE = 90f
        const val LEAN_FOLLOW = 0.25f
        const val SCREEN_DO_BUDGET_TIMEOUT_MS = 30L * 60 * 1000
        const val EXPAND_TICK_MS = 500L
        const val HOLD_RESULT_MS = 8_000L
        const val REST_AFTER_MS = 3_000L
        const val TUCK_MS = 300L
        const val REST_ALPHA = 0.6f
        const val DISMISS_H_DP = 48
        const val DISMISS_BOTTOM_DP = 72
        const val DISMISS_REACH_DP = 72
    }
}

/**
 * C-1: the approval id a bubble tap may resolve — the rendered id while it is still the pending
 * approval, otherwise null and the tap is ignored.
 */
internal fun bubbleTapResolveId(
    renderedId: Int,
    currentId: Int?,
): Int? = renderedId.takeIf { it == currentId }

/** The idle bubble tucks away only when nothing is happening: no open panel, Claude idle, no finger on it, not gliding. */
internal fun mayTuck(
    sideOpen: Boolean,
    busy: Boolean,
    touching: Boolean,
    snapping: Boolean,
): Boolean = !sideOpen && !busy && !touching && !snapping
