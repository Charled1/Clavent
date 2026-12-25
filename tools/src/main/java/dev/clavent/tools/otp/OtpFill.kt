package dev.clavent.tools.otp

import android.graphics.Rect
import android.os.Bundle
import android.text.InputType
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import dev.clavent.tools.notify.NotificationStore
import dev.clavent.tools.screen.PhoneAccessibilityService

/** What a fill attempt did; the code itself never appears in it. */
enum class OtpOutcome { FILLED, NO_SERVICE, NO_FIELD, REFUSED_APP, NOT_ACCEPTED }

data class OtpTarget(val packageName: String?, val label: String?, val fields: List<AccessibilityNodeInfo>)

/** Finds the code field(s) of the app on the user's screen and fills them (accessibility SET_TEXT). */
object OtpFiller {
    /** Codes seen in the last 10 minutes, newest first, from SMS / messaging notifications. */
    fun recentCode(
        store: NotificationStore,
        now: Long = System.currentTimeMillis(),
    ): String? = store.search("", null, now - TEN_MINUTES, 30).firstNotNullOfOrNull { OtpExtractor.code(it.title + " " + it.text) }

    private fun AccessibilityNodeInfo.numeric() = (inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_NUMBER

    private fun AccessibilityNodeInfo.otpLike() =
        isEditable && (!isPassword || maxTextLength in 1..8) &&
            OtpField.looksLike(hintText?.toString(), viewIdResourceName, maxTextLength, numeric())

    private fun editables(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val out = mutableListOf<AccessibilityNodeInfo>()

        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null || out.size > 40) return
            if (n.isEditable && n.isVisibleToUser) out += n
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(root)
        return out
    }

    /** The field to fill: the focused one if it looks like a code field, else the only code-like field(s) on screen. */
    fun target(service: PhoneAccessibilityService): OtpTarget? {
        val root = service.appRoot(Display.DEFAULT_DISPLAY) ?: return null
        val pkg = root.packageName?.toString()
        val label = pkg?.let { runCatching { service.packageManager.getApplicationLabel(service.packageManager.getApplicationInfo(it, 0)).toString() }.getOrNull() }
        val all = editables(root)
        val boxes = all.filter { it.maxTextLength == 1 && it.numeric() }
        val fields =
            when {
                boxes.size in 4..8 -> boxes.sortedBy { r -> Rect().also(r::getBoundsInScreen).left }
                else -> listOfNotNull(root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.otpLike() } ?: all.filter { it.otpLike() }.singleOrNull())
            }
        return OtpTarget(pkg, label, fields)
    }

    fun fill(
        service: PhoneAccessibilityService?,
        code: String,
    ): OtpOutcome {
        service ?: return OtpOutcome.NO_SERVICE
        val t = target(service) ?: return OtpOutcome.NO_FIELD
        if (!OtpPolicy.mayFill(t.packageName, t.label)) return OtpOutcome.REFUSED_APP
        if (t.fields.isEmpty()) return OtpOutcome.NO_FIELD
        val parts = OtpField.split(code, t.fields.size) ?: return OtpOutcome.NO_FIELD
        val ok =
            t.fields.zip(parts).all { (field, part) ->
                field.performAction(
                    AccessibilityNodeInfo.ACTION_SET_TEXT,
                    Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, part) },
                )
            }
        return if (ok) OtpOutcome.FILLED else OtpOutcome.NOT_ACCEPTED
    }

    const val TEN_MINUTES = 10 * 60_000L
}
