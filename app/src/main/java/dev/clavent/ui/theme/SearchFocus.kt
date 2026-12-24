package dev.clavent.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay

/** E8 (spec 2026-11-28-settings-search-design): the row title a Settings search result asked for; null otherwise. */
val LocalSettingsFocus = compositionLocalOf<String?> { null }

private const val SETTLE_MS = 150L
private const val FADE_MS = 2000
private const val START_ALPHA = 0.35f

/**
 * On the row titled [title]: when it is the search focus, the page scrolls it into view and its background flashes in the
 * accent colour, then fades. Elsewhere it does nothing.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.searchAnchor(title: String): Modifier {
    val focus = LocalSettingsFocus.current
    if (focus == null || focus != title) return this
    val requester = remember { BringIntoViewRequester() }
    val alpha = remember { Animatable(START_ALPHA) }
    LaunchedEffect(title) {
        // Let the page lay out first, so the row has a place to scroll to.
        delay(SETTLE_MS)
        requester.bringIntoView()
        alpha.animateTo(0f, tween(FADE_MS))
    }
    val accent = Cp.colors.accent
    return this.bringIntoViewRequester(requester).background(accent.copy(alpha = alpha.value))
}
