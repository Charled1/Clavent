package dev.clavent.ui

import android.app.Application
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.InfiniteAnimationPolicy
import androidx.compose.ui.platform.WindowRecomposerPolicy
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import kotlinx.coroutines.awaitCancellation

/**
 * Screenshot tests render theme primitives only; the real ClaventApp must not boot under Robolectric (ADR-0060).
 * Endless animations (running bars, pulsing dots) stand still: Robolectric's clock advances with every frame, so a
 * screen that always asks for one more frame would never become idle and recording would spin forever.
 */
class ScreenshotTestApplication : Application() {
    @OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
    override fun onCreate() {
        super.onCreate()
        WindowRecomposerPolicy.setFactory { view -> view.createLifecycleAwareWindowRecomposer(StillAnimations) }
    }

    private object StillAnimations : InfiniteAnimationPolicy {
        override suspend fun <R> onInfiniteOperation(block: suspend () -> R): R = awaitCancellation()
    }
}
