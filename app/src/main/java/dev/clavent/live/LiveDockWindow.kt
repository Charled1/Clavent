package dev.clavent.live

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ComposeView
import dev.clavent.quick.OverlayComposeOwner
import dev.clavent.tools.screen.LiveDock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * The talk's windows over other apps: the strip, and above it the small picture while the work is on the background
 * screen. The strip moves to the other edge before Clavent touches what is under it. Main thread, except [LiveDock].
 */
internal class LiveDockWindow(
    private val context: Context,
    private val onOutside: () -> Unit,
    private val strip: @Composable () -> Unit,
    private val picture: @Composable () -> Unit,
) : LiveDock {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private var dock: Overlay? = null
    private var pip: Overlay? = null
    private var top = false
    private var unseen = 0
    private var now: Offset? = null

    private class Overlay(val view: ComposeView, val owner: OverlayComposeOwner, val lp: WindowManager.LayoutParams)

    private fun dp(v: Int) = (v * density).roundToInt()

    fun show(): Boolean {
        if (dock != null) return true
        val lp = params(context.resources.displayMetrics.widthPixels - dp(2 * SIDE_DP), Gravity.CENTER_HORIZONTAL)
        dock = add(lp, strip) ?: return false
        dock?.view?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placePicture() }
        LiveDock.current = this
        return true
    }

    fun close() {
        if (LiveDock.current === this) LiveDock.current = null
        LiveDock.anchor.value = null
        remove(pip)
        remove(dock)
        pip = null
        dock = null
    }

    fun picture(on: Boolean) {
        if (on == (pip != null)) return
        if (on) {
            pip = add(params(WindowManager.LayoutParams.WRAP_CONTENT, Gravity.END), picture)
            placePicture()
        } else {
            remove(pip)
            pip = null
        }
    }

    /** The screen stays on only while somebody talks or works. */
    fun keepAwake(on: Boolean) {
        val d = dock ?: return
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val flags = if (on) d.lp.flags or flag else d.lp.flags and flag.inv()
        if (flags == d.lp.flags) return
        d.lp.flags = flags
        update(d)
    }

    /** [at]: "now" in the strip's own window; null when no thread starts there. */
    fun nowAt(at: Offset?) {
        now = at
        val d = dock ?: return
        LiveDock.anchor.value =
            at?.let {
                val origin = IntArray(2).also(d.view::getLocationOnScreen)
                Point(origin[0] + it.x.roundToInt(), origin[1] + it.y.roundToInt())
            }
    }

    override suspend fun makeWay(
        x: Float,
        y: Float,
    ) = withContext(Dispatchers.Main) {
        val d = dock ?: return@withContext
        if (!covers(d.view, x, y)) return@withContext
        top = !top
        place(d.lp)
        update(d)
        placePicture()
        delay(MOVE_MS)
        nowAt(now)
    }

    override suspend fun <T> unseen(block: suspend () -> T): T {
        withContext(Dispatchers.Main) {
            if (unseen++ == 0) fade(true)
            delay(HIDE_MS)
        }
        try {
            return block()
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { if (--unseen == 0) fade(false) }
        }
    }

    private fun covers(
        view: View,
        x: Float,
        y: Float,
    ): Boolean {
        val at = IntArray(2).also(view::getLocationOnScreen)
        val r = Rect(at[0], at[1], at[0] + view.width, at[1] + view.height)
        r.inset(-dp(MARGIN_DP), -dp(MARGIN_DP))
        return r.contains(x.roundToInt(), y.roundToInt())
    }

    /** Invisible and out of the way of touches; a window that is fully clear does not block what is under it. */
    private fun fade(out: Boolean) {
        val touch = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        listOfNotNull(dock, pip).forEach {
            it.lp.alpha = if (out) 0f else 1f
            it.lp.flags = if (out) it.lp.flags or touch else it.lp.flags and touch.inv()
            update(it)
        }
    }

    private fun params(
        width: Int,
        side: Int,
    ) = WindowManager.LayoutParams(
        width,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = side
        place(this)
    }

    private fun place(lp: WindowManager.LayoutParams) {
        val side = lp.gravity and Gravity.HORIZONTAL_GRAVITY_MASK
        lp.gravity = side or if (top) Gravity.TOP else Gravity.BOTTOM
        lp.y = dp(EDGE_DP)
    }

    private fun placePicture() {
        val p = pip ?: return
        val d = dock ?: return
        place(p.lp)
        p.lp.x = dp(SIDE_DP)
        p.lp.y = dp(EDGE_DP) + d.view.height
        update(p)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun add(
        lp: WindowManager.LayoutParams,
        content: @Composable () -> Unit,
    ): Overlay? {
        val owner = OverlayComposeOwner()
        val view = ComposeView(context)
        owner.install(view)
        view.setContent(content)
        view.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) onOutside()
            false
        }
        if (unseen > 0) lp.alpha = 0f
        if (runCatching { wm.addView(view, lp) }.isFailure) {
            owner.destroy()
            return null
        }
        return Overlay(view, owner, lp)
    }

    private fun update(o: Overlay) {
        if (o.view.isAttachedToWindow) runCatching { wm.updateViewLayout(o.view, o.lp) }
    }

    private fun remove(o: Overlay?) {
        if (o == null) return
        runCatching { wm.removeView(o.view) }
        o.owner.destroy()
    }

    private companion object {
        const val SIDE_DP = 10
        const val EDGE_DP = 12
        const val MARGIN_DP = 8
        const val MOVE_MS = 120L
        const val HIDE_MS = 60L
    }
}
