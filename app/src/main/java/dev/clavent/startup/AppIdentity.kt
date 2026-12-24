package dev.clavent.startup

import android.app.Application
import dev.clavent.BuildConfig
import dev.clavent.MainActivity
import dev.clavent.diag.DiagLog
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.Hardline

/**
 * Wires the app-identity values :policy cannot see itself (G2/A1) once, at startup: the real
 * applicationId (build-variant suffix included) for the hardline own-package rule, and the host
 * main-activity class name for approval notifications.
 */
object AppIdentity {
    fun init(app: Application) {
        DiagLog.init(app)
        Hardline.ownPackage = BuildConfig.APPLICATION_ID
        ApprovalCenter.mainActivityClassName = MainActivity::class.java.name
    }
}
