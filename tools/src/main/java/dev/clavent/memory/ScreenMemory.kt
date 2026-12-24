package dev.clavent.memory

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.Display
import dev.clavent.diag.DiagLog
import dev.clavent.policy.Hardline
import dev.clavent.tools.screen.PhoneAccessibilityService
import dev.clavent.tools.screen.UiNode
import java.util.concurrent.Executors

/**
 * Writes what the user sees to the vault (ADR-0013). Off unless the user switched it on. The accessibility service
 * calls [onEvent] on the main thread; that only (re)arms a timer. When the screen has been quiet for [SETTLE_MS] the
 * text is read and stored on a single background thread.
 */
class ScreenMemory(
    private val context: Context,
    val store: ScreenNotes,
    private val enabled: () -> Boolean,
    private val pausedUntil: () -> Long,
    private val excluded: () -> Set<String>,
    private val label: (String?) -> String?,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "screen-memory").apply { isDaemon = true } }
    private val differ = Differ()

    @Volatile private var busy = false
    private val settle = Runnable { capture() }
    private val launcher: String? by lazy {
        context.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
    }

    val recording: Boolean get() = enabled() && System.currentTimeMillis() >= pausedUntil()

    /** Main thread, on every accessibility event: cheap on purpose. */
    fun onEvent() {
        if (!recording) return
        handler.removeCallbacks(settle)
        handler.postDelayed(settle, SETTLE_MS)
    }

    private fun capture() {
        if (busy || !recording) return
        val service = PhoneAccessibilityService.instance ?: return
        if (context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        busy = true
        worker.execute {
            try {
                // Always the user's own screen, never the background display Claude may be working on.
                val snap = service.snapshot(displayId = Display.DEFAULT_DISPLAY)
                val pkg = snap.packageName
                val app = label(pkg)
                if (!allowed(pkg, app, context.packageName, launcher, excluded())) return@execute
                val fresh = differ.fresh(pkg.orEmpty(), lines(snap.nodes)) ?: return@execute
                store.append(
                    VaultStore.Capture(System.currentTimeMillis(), app ?: pkg.orEmpty(), fresh.first().take(60), fresh.joinToString("\n")),
                )
            } catch (e: Exception) {
                // Never the content: only that a capture failed.
                DiagLog.error(TAG, "capture failed", e)
            } finally {
                busy = false
            }
        }
    }

    /** Remembers the last screen per app so scrolling stores only the lines that are new. */
    class Differ {
        private var lastPkg = ""
        private var seen: Set<String> = emptySet()

        /** Lines not on the previous capture of the same app, or null when there is too little new to keep. */
        @Synchronized
        fun fresh(
            pkg: String,
            lines: List<String>,
        ): List<String>? {
            val previous = if (pkg == lastPkg) seen else emptySet()
            val fresh = lines.filter { it !in previous }
            if (fresh.sumOf { it.length } < MIN_CHARS) return null
            lastPkg = pkg
            seen = lines.toSet()
            return fresh
        }
    }

    companion object {
        private const val TAG = "memory"
        const val SETTLE_MS = 1500L

        /** Less new text than this is not worth a section (a clock ticking, a badge changing). */
        const val MIN_CHARS = 40
        private const val MAX_LINES = 250
        private const val MAX_LINE = 500

        private val NEVER = setOf("com.android.systemui", "md.obsidian", "android")

        /**
         * Whether a screen of this app may be stored. Finance apps (the hardline heuristic, which no setting loosens),
         * our own screens, Obsidian (it would record its own notes), the launcher and system UI never are.
         */
        fun allowed(
            pkg: String?,
            label: String?,
            ownPackage: String,
            launcher: String?,
            excluded: Set<String>,
        ): Boolean {
            if (pkg.isNullOrBlank()) return false
            if (pkg == ownPackage || pkg == launcher || pkg in NEVER || pkg in excluded) return false
            return !Hardline.isFinancialApp(pkg, label)
        }

        /** Visible text top to bottom, without password fields, blanks and repeats. */
        fun lines(nodes: List<UiNode>): List<String> {
            if (nodes.any { it.password }) {
                // A screen with a password field is a sign-in screen: keep none of it.
                return emptyList()
            }
            val out = LinkedHashSet<String>()
            nodes.sortedWith(compareBy({ it.top }, { it.left })).forEach { n ->
                // Text and content description only; hints are placeholders, not something the user saw as content.
                val t =
                    (n.text?.takeIf { it.isNotBlank() } ?: n.desc?.takeIf { it.isNotBlank() })
                        ?.replace('\n', ' ')?.trim()?.take(MAX_LINE)
                if (!t.isNullOrEmpty() && out.size < MAX_LINES) out += t
            }
            return out.toList()
        }
    }
}
