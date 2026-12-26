package dev.clavent.ui.theme

import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import dev.clavent.ui.findActivity

/**
 * The page reaches under the clock: the system's own black strips are cleared and the signs on them take the page's
 * contrast. For a window that is drawn edge to edge; a full-screen dialog is a window of its own and says it again.
 */
@Composable
internal fun ClearBars() {
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window ?: view.context.findActivity()?.window ?: return
    val light = !Cp.colors.isDark
    SideEffect {
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.statusBarColor = Color.Transparent.toArgb()
        window.navigationBarColor = Color.Transparent.toArgb()
        WindowCompat.getInsetsController(window, view).run {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }
}
