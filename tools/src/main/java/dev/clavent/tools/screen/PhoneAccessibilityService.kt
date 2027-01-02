package dev.clavent.tools.screen

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import dev.clavent.diag.DiagLog
import dev.clavent.unlock.PinPadPlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/** Eyes and hands on the phone screen. Everything here runs only while the user has enabled the service. */
class PhoneAccessibilityService : AccessibilityService() {
    /** When something last moved, by display: the user's own screen does not hold up work on the background screen. */
    private val lastEventAt = ConcurrentHashMap<Int, Long>()

    @Volatile var foregroundPackage: String? = null
        private set

    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var border: LiveBorder? = null

    override fun onServiceConnected() {
        instance = this.also { appContext = it.applicationContext }
        DiagLog.log(TAG, "Accessibility service connected")
        // Glow around the screen while Claude reads or acts on it; lingers briefly so quick steps don't flicker.
        main.launch {
            screenActiveFlow?.collectLatest { active ->
                // The glow marks the user's screen; work on the background display stays invisible.
                if (active && display == Display.DEFAULT_DISPLAY) {
                    showBorder()
                } else {
                    delay(1200)
                    hideBorder()
                }
            }
        }
    }

    private fun showBorder() {
        if (border != null) return
        val density = resources.displayMetrics.density
        val v =
            LiveBorder(this).apply {
                background =
                    GradientDrawable().apply {
                        setStroke((4 * density).toInt(), 0xCC4A8BFF.toInt())
                        cornerRadius = 28 * density
                        setColor(0x00000000)
                    }
            }
        val lp =
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            )
        runCatching {
            getSystemService(WindowManager::class.java).addView(v, lp)
            border = v
        }
            .onFailure { DiagLog.error(TAG, "border", it) }
    }

    /** Report successful taps without delaying input or changing the tool result. */
    internal fun markTap(
        displayId: Int,
        x: Int,
        y: Int,
    ) {
        val time = SystemClock.elapsedRealtime()
        main.launch {
            runCatching {
                val screen = getSystemService(DisplayManager::class.java).getDisplay(displayId) ?: return@launch
                val size = Point()
                @Suppress("DEPRECATION")
                screen.getRealSize(size)
                val event = LiveTouch.fromPixels(displayId, x, y, size.x, size.y, time) ?: return@launch
                if (displayId == Display.DEFAULT_DISPLAY) border?.mark(event, x, y) else LiveTouches.publish(event)
            }.onFailure { DiagLog.error(TAG, "tap feedback", it) }
        }
    }

    private fun hideBorder() {
        border?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        border = null
    }

    override fun onDestroy() {
        hideBorder()
        main.cancel()
        if (instance === this) instance = null
        DiagLog.log(TAG, "Accessibility service destroyed")
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val on = displayOf(event)
        noteMovement(event, on)
        // Only the user's own screen defines "the app you are in" (the bubble's context).
        val onMain = on == Display.DEFAULT_DISPLAY
        if (onMain && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            event.packageName?.toString()?.let { if (it != "com.android.systemui") foregroundPackage = it }
        }
        // Screen memory (ADR-0013): only arms a timer; a no-op while the feature is off.
        if (onMain) onUserScreenEvent() else LiveTouches.change(on)
        // Re-lock after Clavent's unlock (ADR-0042): a tap, scroll or typing on the user's screen counts as them using it.
        if (onMain && event.eventType in USER_INPUT_EVENTS) onUserInput()
        if (onMain && event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            demonstration?.let { recordDemonstrationClick(it, event) }
        }
    }

    /** Before Android 13 an event does not say which display it came from; with a second one open its window tells. */
    private fun displayOf(event: AccessibilityEvent): Int =
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> event.displayId
            Build.VERSION.SDK_INT < Build.VERSION_CODES.R -> Display.DEFAULT_DISPLAY
            getSystemService(DisplayManager::class.java).displays.size < 2 -> Display.DEFAULT_DISPLAY
            else -> {
                val all = windowsOnAllDisplays
                displayOfWindow(event.windowId, (0 until all.size()).associate { i -> all.keyAt(i) to all.valueAt(i).map { it.id } })
            }
        }

    private fun noteMovement(
        event: AccessibilityEvent,
        display: Int,
    ) {
        val type = event.eventType
        val seen =
            ScreenQuiet.Event(
                event.packageName?.toString(),
                window = type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || type == AccessibilityEvent.TYPE_WINDOWS_CHANGED,
                news = type == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED || type == AccessibilityEvent.TYPE_ANNOUNCEMENT,
            )
        if (!ScreenQuiet.counts(seen, packageName, foregroundPackage == packageName)) return
        lastEventAt[display] = SystemClock.elapsedRealtime()
    }

    override fun onInterrupt() = Unit

    /** Display the screen tools act on: the background display when Claude works there, else the user's screen. */
    val display: Int get() = targetDisplay()

    private fun windowsOn(displayId: Int): List<AccessibilityWindowInfo> =
        if (displayId == Display.DEFAULT_DISPLAY || Build.VERSION.SDK_INT < 30) {
            windows
        } else {
            windowsOnAllDisplays.get(displayId).orEmpty()
        }

    /** Root of the app on the target display (ignores our own overlays, IME and system bars). */
    fun appRoot(displayId: Int = display): AccessibilityNodeInfo? {
        val screen = resources.displayMetrics.let { it.widthPixels.toLong() * it.heightPixels }
        val r = Rect()
        val fromWindows =
            windowsOn(displayId)
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                // Small floating windows (our bubble and status pill, other apps' chat heads) are not "the app on screen".
                .filter { w ->
                    w.getBoundsInScreen(r)
                    r.width().toLong() * r.height() >= screen / 4
                }
                .sortedByDescending { it.layer }
                .firstNotNullOfOrNull { it.root }
        return fromWindows ?: if (displayId == Display.DEFAULT_DISPLAY) rootInActiveWindow else null
    }

    data class Snapshot(val packageName: String?, val nodes: List<UiNode>, val infos: List<AccessibilityNodeInfo>)

    fun snapshot(
        limit: Int = 600,
        displayId: Int = display,
    ): Snapshot {
        val root = appRoot(displayId) ?: return Snapshot(foregroundPackage, emptyList(), emptyList())
        val nodes = ArrayList<UiNode>()
        val infos = ArrayList<AccessibilityNodeInfo>()
        val stack = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        val r = Rect()
        while (stack.isNotEmpty() && nodes.size < limit) {
            val n = stack.removeLast()
            if (!n.isVisibleToUser) continue
            n.getBoundsInScreen(r)
            val ui = uiNode(n, r)
            if (ui.isInteresting() && r.width() > 0 && r.height() > 0) {
                nodes += ui
                infos += n
            }
            for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let(stack::add)
        }
        return Snapshot(root.packageName?.toString() ?: foregroundPackage, nodes, infos)
    }

    /** The list on screen, row by row (ADR-0097 collect); null when nothing on it scrolls up and down. */
    fun listPage(displayId: Int = display): ListPage? {
        val root = appRoot(displayId) ?: return null
        val lists = ArrayList<AccessibilityNodeInfo>()
        val areas = ArrayList<ListPick.Area>()
        val r = Rect()
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int?>>().apply { add(root to null) }
        var seen = 0
        while (stack.isNotEmpty() && seen++ < LIST_NODES) {
            val (n, parent) = stack.removeLast()
            if (!n.isVisibleToUser) continue
            var inside = parent
            if (n.isScrollable) {
                n.getBoundsInScreen(r)
                inside = lists.size
                lists += n
                areas += ListPick.Area(r.width() * r.height(), parent, sideways(n))
            }
            for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let { stack.add(it to inside) }
        }
        val list = ListPick.choose(areas)?.let(lists::get) ?: return null
        val edge = Rect().also(list::getBoundsInScreen)
        val columns = list.collectionInfo?.columnCount?.coerceAtLeast(1) ?: 1
        val rows =
            rowsOf(list).mapNotNull { row ->
                row.getBoundsInScreen(r)
                if (!row.isVisibleToUser || r.height() <= 0) return@mapNotNull null
                val place = row.collectionItemInfo?.takeIf { it.rowIndex >= 0 }?.let { it.rowIndex * columns + it.columnIndex.coerceAtLeast(0) }
                ListRow(place, rowParts(row), top = r.top <= edge.top + EDGE_PX, bottom = r.bottom >= edge.bottom - EDGE_PX)
            }
        val actions = list.actionList
        return ListPage(
            pkg = root.packageName?.toString() ?: foregroundPackage,
            rows = rows,
            canBack = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD in actions,
            canForward = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD in actions,
            left = edge.left,
            topEdge = edge.top,
            right = edge.right,
            bottomEdge = edge.bottom,
        )
    }

    /** A pager or a strip of chips: it scrolls, but sideways. */
    private fun sideways(n: AccessibilityNodeInfo): Boolean {
        val name = n.className?.toString().orEmpty()
        val shape = n.collectionInfo
        return name.endsWith("ViewPager") || name.endsWith("HorizontalScrollView") || (shape != null && shape.rowCount == 1 && shape.columnCount > 1)
    }

    /** A plain scroll view holds its rows in one or more boxes of a single child. */
    private fun rowsOf(list: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        var at = list
        while (at.childCount == 1) {
            val only = at.getChild(0) ?: break
            if (only.childCount == 0 || only.collectionItemInfo != null) break
            at = only
        }
        return (0 until at.childCount).mapNotNull(at::getChild)
    }

    private fun rowParts(row: AccessibilityNodeInfo): List<String> {
        val parts = ArrayList<String>()
        val stack = ArrayDeque<AccessibilityNodeInfo>().apply { add(row) }
        val r = Rect()
        while (stack.isNotEmpty() && parts.size < ROW_PARTS) {
            val n = stack.removeLast()
            if (!n.isVisibleToUser) continue
            n.getBoundsInScreen(r)
            val ui = uiNode(n, r)
            if (!ui.password) (ui.text?.takeIf { it.isNotBlank() } ?: ui.desc)?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() && it !in parts }?.let(parts::add)
            if (ui.checkable) parts += if (ui.checked) "on" else "off"
            for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let(stack::add)
        }
        return parts
    }

    /** Waits until the UI has been quiet for [quietMs] (or [maxMs] passed). */
    suspend fun settle(
        quietMs: Long = 450,
        maxMs: Long = 3000,
    ) {
        val start = SystemClock.elapsedRealtime()
        delay(minOf(150, quietMs))
        while (true) {
            val left = ScreenQuiet.wait(SystemClock.elapsedRealtime(), start, lastEventAt[display] ?: 0L, quietMs, maxMs)
            if (left == 0L) return
            delay(left)
        }
    }

    suspend fun gesture(
        path: Path,
        durationMs: Long,
        displayId: Int = display,
    ): Boolean {
        val start = FloatArray(2)
        PathMeasure(path, false).getPosTan(0f, start, null)
        return touching(displayId, start) { stroke(path, durationMs, displayId) }
    }

    /** Every touch of ours on the user's screen: the live strip steps aside first, and the touch is known as ours. */
    private suspend fun touching(
        displayId: Int,
        vararg starts: FloatArray,
        act: suspend () -> Boolean,
    ): Boolean {
        if (displayId != Display.DEFAULT_DISPLAY) return act()
        starts.forEach { LiveDock.current?.makeWay(it[0], it[1]) }
        return OwnTouches.shared.during { act() }
    }

    private suspend fun stroke(
        path: Path,
        durationMs: Long,
        displayId: Int,
    ): Boolean =
        suspendCancellableCoroutine { cont ->
            val g =
                GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, durationMs.coerceAtLeast(1)))
                    .apply { if (Build.VERSION.SDK_INT >= 30) setDisplayId(displayId) }
                    .build()
            val dispatched =
                dispatchGesture(
                    g,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                    null,
                )
            if (!dispatched && cont.isActive) cont.resume(false)
        }

    suspend fun tap(
        x: Float,
        y: Float,
        long: Boolean,
        displayId: Int = display,
    ) = gesture(Path().apply { moveTo(x, y) }, if (long) 700 else 60, displayId)

    suspend fun swipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long,
        displayId: Int = display,
    ) = gesture(
        Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        },
        durationMs,
        displayId,
    )

    private suspend fun dispatch(g: GestureDescription): Boolean =
        suspendCancellableCoroutine { cont ->
            val dispatched =
                dispatchGesture(
                    g,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                    null,
                )
            if (!dispatched && cont.isActive) cont.resume(false)
        }

    private fun build(
        displayId: Int,
        vararg strokes: GestureDescription.StrokeDescription,
    ): GestureDescription =
        GestureDescription.Builder().apply {
            strokes.forEach { addStroke(it) }
            if (Build.VERSION.SDK_INT >= 30) setDisplayId(displayId)
        }.build()

    /** Drag-and-drop: press and hold at the start so the item is picked up, then move to the end and lift. */
    suspend fun drag(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        plan: Gestures.DragPlan,
        displayId: Int = display,
    ): Boolean = touching(displayId, floatArrayOf(x1, y1)) { holdAndMove(x1, y1, x2, y2, plan, displayId) }

    private suspend fun holdAndMove(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        plan: Gestures.DragPlan,
        displayId: Int,
    ): Boolean {
        val hold = GestureDescription.StrokeDescription(Path().apply { moveTo(x1, y1) }, 0, plan.holdMs, true)
        if (!dispatch(build(displayId, hold))) return false
        val move =
            hold.continueStroke(
                Path().apply {
                    moveTo(x1, y1)
                    lineTo(x2, y2)
                },
                0,
                plan.moveMs,
                false,
            )
        return dispatch(build(displayId, move))
    }

    /** Two fingers at once (pinch zoom). */
    suspend fun twoFinger(
        a: Gestures.Line,
        b: Gestures.Line,
        durationMs: Long,
        displayId: Int = display,
    ): Boolean {
        fun stroke(l: Gestures.Line) =
            GestureDescription.StrokeDescription(
                Path().apply {
                    moveTo(l.x1, l.y1)
                    lineTo(l.x2, l.y2)
                },
                0,
                durationMs,
            )
        return touching(displayId, floatArrayOf(a.x1, a.y1), floatArrayOf(b.x1, b.y1)) { dispatch(build(displayId, stroke(a), stroke(b))) }
    }

    /** Locks the phone at once (ADR-0042 re-lock); false when the system refused. */
    fun lockScreen(): Boolean = Build.VERSION.SDK_INT >= 28 && performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)

    /** Visible nodes of the lock screen (System UI windows on the user's screen), for entering the PIN (ADR-0042). */
    fun keyguardNodes(): List<Pair<UiNode, AccessibilityNodeInfo>> {
        val r = Rect()
        val out = ArrayList<Pair<UiNode, AccessibilityNodeInfo>>()
        windowsOn(Display.DEFAULT_DISPLAY).mapNotNull { it.root }.filter { PinPadPlan.isKeyguardPackage(it.packageName?.toString()) }.forEach { root ->
            val stack = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
            while (stack.isNotEmpty() && out.size < 300) {
                val n = stack.removeLast()
                if (!n.isVisibleToUser) continue
                n.getBoundsInScreen(r)
                out += uiNode(n, r) to n
                for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let(stack::add)
            }
        }
        return out
    }

    private fun uiNode(
        n: AccessibilityNodeInfo,
        r: Rect,
    ): UiNode {
        // A10: apps that forget isPassword still get guessed password fields masked at the source,
        // and their descriptions dropped (a description can repeat the typed secret).
        val passwordField =
            n.isPassword ||
                looksLikePasswordField(
                    className = n.className?.toString() ?: "View",
                    viewId = n.viewIdResourceName,
                    hint = if (Build.VERSION.SDK_INT >= 26) n.hintText?.toString() else null,
                    editable = n.isEditable,
                )
        return UiNode(
            className = n.className?.toString() ?: "View",
            text = n.text?.toString(),
            desc = if (passwordField) null else n.contentDescription?.toString(),
            hint = if (Build.VERSION.SDK_INT >= 26) n.hintText?.toString() else null,
            viewId = n.viewIdResourceName,
            left = r.left, top = r.top, right = r.right, bottom = r.bottom,
            clickable = n.isClickable, longClickable = n.isLongClickable, editable = n.isEditable,
            scrollable = n.isScrollable, checkable = n.isCheckable, checked = n.isChecked,
            focused = n.isFocused, selected = n.isSelected, enabled = n.isEnabled, password = passwordField,
        )
    }

    sealed interface Shot {
        data class Ok(val bitmap: Bitmap) : Shot

        data class Error(val code: Int) : Shot
    }

    suspend fun screenshot(): Shot {
        if (Build.VERSION.SDK_INT < 30) return Shot.Error(-1)
        // Keep the glow out of the picture.
        val hadBorder =
            withContext(Dispatchers.Main) {
                (border != null).also {
                    if (it) {
                        hideBorder()
                    }
                }
            }
        if (hadBorder) delay(80)
        try {
            return if (display == Display.DEFAULT_DISPLAY) LiveDock.hidden { takeShot() } else takeShot()
        } finally {
            if (hadBorder) withContext(Dispatchers.Main) { if (screenActiveFlow?.value == true) showBorder() }
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun takeShot(): Shot {
        return suspendCancellableCoroutine { cont ->
            takeScreenshot(
                display,
                executor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        val soft = hw?.copy(Bitmap.Config.ARGB_8888, false)
                        hw?.recycle()
                        result.hardwareBuffer.close()
                        if (cont.isActive) cont.resume(soft?.let { Shot.Ok(it) } ?: Shot.Error(1))
                    }

                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) cont.resume(Shot.Error(errorCode))
                    }
                },
            )
        }
    }

    /**
     * Another tool holding UiAutomation unbinds us while the service stays enabled in system
     * settings: drop the instance here so the app can tell "suspended" from "off" at once.
     */
    override fun onUnbind(intent: Intent): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    companion object {
        private const val TAG = "a11y"
        private const val LIST_NODES = 1_500
        private const val ROW_PARTS = 8
        private const val EDGE_PX = 2
        private val USER_INPUT_EVENTS =
            setOf(
                AccessibilityEvent.TYPE_VIEW_CLICKED,
                AccessibilityEvent.TYPE_VIEW_LONG_CLICKED,
                AccessibilityEvent.TYPE_VIEW_SCROLLED,
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            )
        private val executor = Executors.newSingleThreadExecutor()

        /** True while the service is bound; UI observes it instead of polling (no resume needed). */
        val boundFlow = MutableStateFlow(false)

        /** Application context remembered at the last bind, so the enabled check survives an unbind. */
        @Volatile private var appContext: Context? = null

        @Volatile var instance: PhoneAccessibilityService? = null
            private set(value) {
                field = value
                boundFlow.value = value != null
            }

        /** Whether the system still lists this service as enabled (false before the first bind). */
        fun enabledInSettings(): Boolean {
            val ctx = appContext ?: return false
            val setting =
                Settings.Secure.getString(
                    ctx.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                )
            return enabledServiceSettingContains(setting, ctx.packageName, PhoneAccessibilityService::class.java.name)
        }

        /** Set by the app to AgentScreen.target(). */
        @Volatile var targetDisplay: () -> Int = { Display.DEFAULT_DISPLAY }

        /** Called on the main thread for every event on the user's own screen. */
        @Volatile var onUserScreenEvent: () -> Unit = {}

        /** The glow's active flow, wired by the app (AgentStatus in :app, G2/A1 seam). */
        @Volatile var screenActiveFlow: StateFlow<Boolean>? = null

        /** User input on the main screen (the app's relock watcher, G2/A1 seam). */
        @Volatile var demonstration: dev.clavent.navpaths.Demonstration? = null

        @Volatile var onUserInput: () -> Unit = {}
    }
}

/** The display that holds the window; the user's own screen when the window is already gone. */
internal fun displayOfWindow(
    windowId: Int,
    windowsByDisplay: Map<Int, List<Int>>,
): Int = windowsByDisplay.entries.firstOrNull { windowId in it.value }?.key ?: Display.DEFAULT_DISPLAY

/** Receives only clicks from the primary display. Never retain a node or its text. */
fun recordDemonstrationClick(
    demo: dev.clavent.navpaths.Demonstration,
    event: AccessibilityEvent,
) {
    if (event.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED) return
    val pkg = event.packageName?.toString() ?: return
    if (demo.accepts(pkg) && !event.isPassword) {
        val node = event.source ?: return
        try {
            if (node.packageName?.toString() == pkg) demo.click(pkg, node.viewIdResourceName, node.isEditable || node.isPassword)
        } finally {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }
}
