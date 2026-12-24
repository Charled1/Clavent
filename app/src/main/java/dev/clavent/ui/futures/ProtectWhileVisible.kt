package dev.clavent.ui.futures

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.clavent.futures.ProtectedScreen

/**
 * Blocks agent screen control while this futures screen is in front of the user (resumed). A screen left behind with
 * the home button stays composed, so it must not keep the block (A8, 2026-12-04).
 */
@Composable
internal fun ProtectWhileVisible() {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val hold = ProtectedScreen.Hold()
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> hold.visible(true)
                    Lifecycle.Event.ON_PAUSE -> hold.visible(false)
                    else -> Unit
                }
            }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            hold.visible(false)
        }
    }
}
