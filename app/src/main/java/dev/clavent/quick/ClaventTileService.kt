package dev.clavent.quick

import android.service.quicksettings.TileService
import dev.clavent.tools.apps.InstalledApps
import dev.clavent.tools.screen.PhoneAccessibilityService

/** Quick Settings tile: opens the quick chat over the current app. */
class ClaventTileService : TileService() {
    override fun onClick() {
        val pkg = PhoneAccessibilityService.instance?.foregroundPackage?.takeUnless { it == packageName }
        val label = pkg?.let { InstalledApps(this).label(it) ?: it }
        val intent = QuickChatActivity.intent(this, label)
        // targetSdk 28: the Intent overload is the supported one.
        @Suppress("DEPRECATION")
        startActivityAndCollapse(intent)
    }
}
