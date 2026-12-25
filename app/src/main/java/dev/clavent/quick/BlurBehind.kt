package dev.clavent.quick

import android.app.Activity
import android.os.Build
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Looks

private const val BLUR_PX = 70

/**
 * The glass look over another app: the phone blurs what is behind this window. False where the look is another one, the
 * window is not ours to change (the lock screen's assistant) or the phone has blur off; the sheet is solid then.
 */
@Composable
internal fun blurBehind(): Boolean {
    val window = (LocalContext.current as? Activity)?.window
    val can =
        window != null && Looks.style.glass(Cp.colors.isDark) != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            window.windowManager.isCrossWindowBlurEnabled
    DisposableEffect(window, can) {
        if (can && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window!!.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply { blurBehindRadius = BLUR_PX }
        }
        onDispose { if (can) window!!.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND) }
    }
    return can
}

/** How much of the sheet stays solid over a blurred app, so its words keep their contrast on any app behind it. */
internal fun blurredAlpha(dark: Boolean) = if (dark) 0.74f else 0.88f
