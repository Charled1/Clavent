package dev.clavent.tools.screen

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import dev.clavent.decision.ScreenFlags
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import dev.clavent.mcp.untrusted
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.currentCoroutineContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * State shared by all screen tools: the latest read (ids → nodes) and its fingerprint, so actions can
 * report their effect ("nothing changed", "switched to …") the way Dsh's screen tools do.
 */
class ScreenSession(
    /** The decision model (ADR-0037); null = never asked. */
    val decisions: ScreenDecider? = null,
    val imagesAllowed: () -> Boolean = { false },
    private val appLabel: (String?) -> String?,
) {
    private val ids = IdTable()

    class Read(
        val packageName: String?,
        val ids: List<String>,
        val nodes: List<UiNode>,
        val infos: List<AccessibilityNodeInfo>,
        val fingerprint: Int,
        val number: Int,
        /** Consecutive reads (including this one) that returned no nodes; 3+ almost certainly means a custom-drawn UI (M-11). */
        val blindReads: Int = 0,
        val displayId: Int = 0,
    ) {
        fun find(id: String): Pair<UiNode, AccessibilityNodeInfo>? = ids.indexOf(id).takeIf { it >= 0 }?.let { nodes[it] to infos[it] }

        /** Exact label match first, then substring. */
        fun findText(text: String): Pair<UiNode, AccessibilityNodeInfo>? {
            val idx =
                nodes.indexOfFirst { it.label.equals(text, ignoreCase = true) }.takeIf { it >= 0 }
                    ?: nodes.indexOfFirst {
                            n ->
                        listOfNotNull(n.text, n.desc, n.hint).any { it.contains(text, ignoreCase = true) }
                    }.takeIf { it >= 0 }
            return idx?.let { nodes[it] to infos[it] }
        }

        /** Elements under a point, innermost first: taps must see bare icon buttons too, not only labelled ones (K1). */
        fun containing(
            x: Int,
            y: Int,
        ): List<UiNode> = nodesAt(nodes, x, y)

        /** Smallest element under a point (labelled or not), to name coordinate taps. */
        fun at(
            x: Int,
            y: Int,
        ): UiNode? = containing(x, y).firstOrNull()
    }

    @Volatile var last: Read? = null
        private set

    data class TargetSnapshot(val pkg: String?, val node: UiNode, val screen: String?)

    private val target = AtomicReference<TargetSnapshot?>(null)

    /** The element a screen tool is about to act on, for route recording (İş 4b). */
    fun putTarget(
        pkg: String?,
        node: UiNode,
        nodes: List<UiNode> = emptyList(),
    ) = target.set(TargetSnapshot(pkg, node, dev.clavent.navpaths.screenKey(nodes)))

    /** Takes the last put target and clears it, so a later call never sees a stale one. */
    fun takeTarget(): TargetSnapshot? = target.getAndSet(null)

    /** Consecutive reads whose tree has nothing usable; reset by any read that sees something actionable. */
    @Volatile private var blindReads = 0

    /**
     * Fields `password_fill` wrote a saved password into (package to view id), masked
     * in every later read (G0/Y-2). In-process only; a filled field stays masked for
     * the rest of the process, which is the safe failure mode.
     */
    private val maskedPasswordFields =
        ConcurrentHashMap.newKeySet<Pair<String, String>>()

    /** Registers a field whose filled value must never be read back (see [maskFilledPasswordFields]). */
    fun maskPasswordField(
        packageName: String?,
        viewId: String?,
    ) {
        if (!packageName.isNullOrBlank() && !viewId.isNullOrBlank()) {
            maskedPasswordFields.add(packageName to viewId)
        }
    }

    internal data class VisualObservation(
        val packageName: String?,
        val displayId: Int,
        val fingerprint: Int,
        val lines: List<OcrLine>,
        val at: Long,
    )

    @Volatile private var visual: VisualObservation? = null

    /** OCR labels are a hint for naming/approval, valid only briefly on the exact same display and screen. */
    fun recordVisual(
        read: Read,
        lines: List<OcrLine>,
        now: Long = System.currentTimeMillis(),
    ) {
        visual = VisualObservation(read.packageName, read.displayId, read.fingerprint, lines.toList(), now)
    }

    internal fun visualFor(
        read: Read,
        now: Long = System.currentTimeMillis(),
    ): VisualObservation? =
        visual?.takeIf {
            it.packageName == read.packageName && it.displayId == read.displayId &&
                it.fingerprint == read.fingerprint && now in it.at..(it.at + VISUAL_TTL_MS)
        }

    internal data class CaptureObservation(
        val packageName: String?,
        val displayId: Int,
        val fingerprint: Int,
        val hash: PerceptualHash.Hash,
        val atMs: Long,
    )

    @Volatile private var lastCapture: CaptureObservation? = null

    /** Remembers a sent screenshot so an unchanged repeat can be deduped (B1). */
    fun recordCapture(
        read: Read,
        hash: PerceptualHash.Hash,
        now: Long = System.currentTimeMillis(),
    ) {
        lastCapture = CaptureObservation(read.packageName, read.displayId, read.fingerprint, hash, now)
    }

    /**
     * True when [hash] is the same screen as the last sent capture: same package,
     * display and tree fingerprint, perceptually the same image, and taken within
     * [CAPTURE_DEDUP_TTL_MS]. Conservative on purpose — outside that window the
     * image is always sent again.
     */
    fun captureUnchanged(
        read: Read,
        hash: PerceptualHash.Hash,
        now: Long = System.currentTimeMillis(),
    ): Boolean {
        val last = lastCapture ?: return false
        return last.packageName == read.packageName && last.displayId == read.displayId &&
            last.fingerprint == read.fingerprint &&
            now - last.atMs in 0..CAPTURE_DEDUP_TTL_MS &&
            PerceptualHash.isSame(last.hash, hash)
    }

    fun read(service: PhoneAccessibilityService): Read {
        val snap = service.snapshot()
        // A10: a package latched FLAG_SECURE reads as empty on every tool from here on.
        val nodes =
            nodesForRead(
                snap.packageName,
                maskFilledPasswordFields(snap.packageName, snap.nodes, maskedPasswordFields),
            )
        // Blind = no nodes, or nothing the tree can act on or read (a lone SurfaceView counts: on-device,
        // Unity games return exactly one useless view, which is just as invisible as an empty tree).
        val blind = nodes.isEmpty() || nodes.none(UiNode::useful)
        blindReads = if (blind) blindReads + 1 else 0
        val assigned = ids.assign(snap.packageName, nodes)
        return Read(
            snap.packageName,
            assigned,
            nodes,
            snap.infos,
            ScreenRender.fingerprint(snap.packageName, nodes),
            ids.reads,
            blindReads,
            service.display,
        )
            .also { last = it }
    }

    fun render(
        r: Read,
        maxChars: Int,
        hidden: Set<Int> = emptySet(),
    ): String {
        if (isSecureLatched(r.packageName)) return PROTECTED_SCREEN_TEXT
        val header = "App: ${appLabel(r.packageName) ?: "?"} (${r.packageName ?: "?"}) · read #${r.number} · ${r.nodes.size} elements"
        // Three blind reads in a row (empty tree, or nothing usable in it): stop looking broken and say what
        // almost certainly is going on (M-11). Custom-drawn games return a lone SurfaceView, not zero nodes.
        if (r.blindReads >= 3) {
            return "$header\n(nothing the accessibility tree can use in ${r.blindReads} consecutive reads; " +
                "this app appears to draw its own UI, which the tree cannot see. " +
                "Try screen_ocr or screen_capture instead.)"
        }
        if (r.nodes.isEmpty()) return "$header\n(no accessible elements; try screen_capture)"
        val body = StringBuilder()
        for (i in r.nodes.indices) {
            if (i in hidden) continue
            val line = ScreenRender.line(r.ids[i], r.nodes[i])
            if (body.length + line.length > maxChars) {
                body.append("… (${r.nodes.size - i} more elements; scroll or use screen_capture)\n")
                break
            }
            body.append(line).append('\n')
        }
        val footer =
            if (hidden.isEmpty()) {
                ""
            } else {
                "\n… (${hidden.size} elements hidden as unrelated to the request; " +
                    "screen_read full=true shows all)"
            }
        return header + "\n" + untrusted("screen", body.toString().trimEnd()) + footer
    }

    /** Packages whose window answered FLAG_SECURE (error 6): their content is never read (A10). */
    internal val secureLatchedPackages = ConcurrentHashMap.newKeySet<String>()

    companion object {
        /** Between the steps of a series (ADR-0097): a short rest is enough, the next step looks for its own target. */
        private const val STEP_QUIET_MS = 120L
        private const val STEP_SETTLE_MS = 500L

        /** How long a step inside a series may take to show any change. */
        internal const val STEP_CHANGE_MS = 1_500L

        internal fun effectOf(
            before: Read?,
            now: Read,
        ): Effect =
            when {
                before == null -> Effect.CHANGED
                now.packageName != before.packageName -> Effect.SWITCHED_APP
                now.fingerprint == before.fingerprint -> Effect.NO_CHANGE
                else -> Effect.CHANGED
            }

        /** The first rested read that differs from [before], or the last one once [STEP_CHANGE_MS] passed. */
        internal suspend fun firstChange(
            before: Read,
            settle: suspend () -> Unit,
            read: () -> Read,
            clock: () -> Long,
        ): Read {
            val from = clock()
            while (true) {
                settle()
                val now = read()
                if (effectOf(before, now) != Effect.NO_CHANGE || clock() - from >= STEP_CHANGE_MS) return now
            }
        }

        /** The screenshot error for a protected (FLAG_SECURE) window. */
        const val FLAG_SECURE_CODE = 6

        const val VISUAL_TTL_MS = 10_000L

        /** Window in which an unchanged screenshot is not re-sent (B1 dedup). */
        const val CAPTURE_DEDUP_TTL_MS = 60_000L

        /** D2 notes for the agent; closing a window or signing in stays the agent's job. */
        internal fun stateNotes(f: ScreenFlags): String =
            buildString {
                if (f.loading) append("Note: the screen is still loading.\n")
                if (f.overlay) append("Note: a window is covering the app.\n")
                if (f.login) append("Note: the app asks to sign in.\n")
                if (f.error) append("Note: an error message is shown.\n")
            }
    }

    /** Read after an action and describe what it did. */
    suspend fun after(
        service: PhoneAccessibilityService,
        before: Read?,
        done: String,
        /** The tool's own read-back of its result (ADR-0040); null when it does not check. */
        verify: (Read) -> Verification? = { null },
    ): ToolResult {
        if (before != null && currentCoroutineContext()[TaskCalls.Series] != null) {
            val now =
                firstChange(
                    before,
                    settle = { service.settle(quietMs = STEP_QUIET_MS, maxMs = STEP_SETTLE_MS) },
                    read = { read(service) },
                    clock = SystemClock::elapsedRealtime,
                )
            return ToolResult(done, effectOf(before, now), verification = verify(now))
        }
        service.settle()
        var now = read(service)
        if (before != null && now.packageName != before.packageName) {
            // Opening animation: the first read after an app switch can carry mid-transition bounds.
            service.settle(quietMs = 700, maxMs = 2500)
            now = read(service)
        }
        var verdict = decisions?.screen(now.packageName, now.nodes, null, afterAction = true)
        if (verdict?.flags?.loading == true) {
            // D2: give a loading screen one more chance (at most 3 s) before the agent sees it.
            service.settle(quietMs = 700, maxMs = 3000)
            now = read(service)
            verdict = decisions?.screen(now.packageName, now.nodes, null, afterAction = true)
        }
        val effect = effectOf(before, now)
        val note =
            when (effect) {
                Effect.NO_CHANGE -> "Effect: nothing changed on screen. Do not repeat the same action; try another way."
                Effect.SWITCHED_APP -> "Effect: switched to ${appLabel(now.packageName) ?: now.packageName}."
                else -> "Effect: screen changed."
            }
        val notes = verdict?.flags?.let(::stateNotes).orEmpty()
        val hidden = verdict?.hidden.orEmpty()
        // B1: same app on the same display — show only what changed since the
        // action's own read. App switches, hidden-element verdicts and blind
        // reads keep the full render (its guidance matters there), as does a
        // change the id pairing cannot see (element order only).
        val diffRendered =
            if (
                before != null && before.packageName == now.packageName &&
                before.displayId == now.displayId && hidden.isEmpty() &&
                now.blindReads < 3 && now.nodes.isNotEmpty()
            ) {
                ScreenDiff.render(
                    packageName = now.packageName,
                    appLabel = appLabel(now.packageName),
                    readNumber = now.number,
                    beforeIds = before.ids,
                    beforeNodes = before.nodes,
                    afterIds = now.ids,
                    afterNodes = now.nodes,
                    maxChars = 6000,
                )
            } else {
                null
            }
        val screenText =
            when {
                diffRendered == null -> render(now, 6000, hidden)
                diffRendered.totalChanges == 0 && effect != Effect.NO_CHANGE -> render(now, 6000, hidden)
                else -> diffRendered.text
            }
        return ToolResult("$done\n$note\n${notes}Screen now — $screenText", effect, verification = verify(now))
    }
}
