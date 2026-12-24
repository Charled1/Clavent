package dev.clavent.ui

import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.ComposeView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.launch

/**
 * Hosts Compose content on its own [Recomposer], run by a fresh main-looper Handler and a frame
 * clock the test ticks with [frame]. The window-default recomposer runs on the process-wide
 * AndroidUiDispatcher, whose "dispatch already scheduled" flags outlive Robolectric clearing the
 * main looper queue between tests; after that a click's coroutine and recomposition never run in
 * the full suite (release runs, 2026-12-14). A per-test recomposer carries no such state.
 */
internal class FreshRecomposerHost(
    activity: ComponentActivity,
    content: @Composable () -> Unit,
) {
    private val clock = BroadcastFrameClock()
    private val job = Job()
    private val context = Handler(Looper.getMainLooper()).asCoroutineDispatcher() + clock + job
    private val recomposer = Recomposer(context)
    private var frameTimeNanos = 0L

    init {
        CoroutineScope(context).launch { recomposer.runRecomposeAndApplyChanges() }
        val view = ComposeView(activity)
        view.setParentCompositionContext(recomposer)
        view.setContent(content)
        activity.setContentView(view)
    }

    /** One 16 ms frame: lets pending recompositions, effects and animations advance. */
    fun frame() {
        frameTimeNanos += FRAME_NANOS
        clock.sendFrame(frameTimeNanos)
    }

    fun dispose() {
        recomposer.cancel()
        job.cancel()
    }

    private companion object {
        const val FRAME_NANOS = 16_000_000L
    }
}
