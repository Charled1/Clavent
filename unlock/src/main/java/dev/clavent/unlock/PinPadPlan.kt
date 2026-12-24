package dev.clavent.unlock

import dev.clavent.tools.screen.UiNode

sealed interface PinPadAction {
    data class SetText(val index: Int) : PinPadAction

    data class Taps(val keys: List<Int>, val enter: Int?) : PinPadAction

    data object None : PinPadAction
}

/** How to enter a PIN on the lock screen through accessibility (ADR-0042). */
object PinPadPlan {
    private val ENTER_ID = Regex("enter|ok|confirm", RegexOption.IGNORE_CASE)
    private val ENTER_DESC = Regex("enter|ok|tamam|onay", RegexOption.IGNORE_CASE)

    /** "5", "2 ABC", "0 +"; not a clock ("5:30") or a notification ("3 bildirim"). */
    private val DIGIT = Regex("^([0-9])(?:[\\s,]+[A-Z+]{1,5})?$")

    /** Packages that draw the lock screen: AOSP System UI, and the separate keyguard app on Xiaomi builds. */
    private val KEYGUARD_PACKAGES = setOf("com.android.systemui", "com.android.keyguard")

    fun isKeyguardPackage(pkg: String?): Boolean = pkg in KEYGUARD_PACKAGES

    /**
     * A complete digit pad is tapped. Only a real text field (a password lock) is typed into: the self-drawn PIN view calls
     * itself editable on HyperOS, but it is no EditText.
     */
    fun plan(
        nodes: List<UiNode>,
        pin: String,
    ): PinPadAction {
        val pad = digitKeys(nodes)
        if (pad.size == 10 && pin.isNotEmpty() && pin.all { it in '0'..'9' }) {
            return PinPadAction.Taps(pin.map { pad.getValue(it) }, enterKey(nodes))
        }
        val field = nodes.indexOfFirst { it.editable && it.password && !isPinView(it) }
        return if (field >= 0) PinPadAction.SetText(field) else PinPadAction.None
    }

    /** Technical facts about the lock screen for the failure line; never a text or description from the screen. */
    fun report(nodes: List<UiNode>): String {
        val field = nodes.firstOrNull { it.password }
        val pad = digitKeys(nodes)
        val plan =
            when (plan(nodes, "0123456789")) {
                is PinPadAction.Taps -> "taps"
                is PinPadAction.SetText -> "set_text"
                PinPadAction.None -> "none"
            }
        return buildString {
            append("nodes=${nodes.size} password_nodes=${nodes.count { it.password }} digits=${pad.size}")
            append(" clickable_digits=${pad.values.count { nodes[it].clickable }} enter=${enterKey(nodes) != null} plan=$plan")
            if (field != null) {
                append(" field=${safe(field.className)}/${safe(field.viewId)} editable=${field.editable} focused=${field.focused}")
            }
        }
    }

    private fun isPinView(n: UiNode) = n.className.endsWith("PasswordTextView") || n.viewId?.endsWith(":id/pinEntry") == true

    /** The key of each digit that is on screen; a clickable node wins over a plain label. */
    private fun digitKeys(nodes: List<UiNode>): Map<Char, Int> {
        val found = LinkedHashMap<Char, Int>()
        nodes.forEachIndexed { i, n ->
            val d = digit(n.text) ?: digit(n.desc) ?: return@forEachIndexed
            val old = found[d]
            if (!n.password && (old == null || (n.clickable && !nodes[old].clickable))) found[d] = i
        }
        return found
    }

    private fun digit(label: String?): Char? = label?.trim()?.let { DIGIT.find(it) }?.groupValues?.get(1)?.get(0)

    private fun enterKey(nodes: List<UiNode>): Int? =
        nodes.indexOfFirst { n ->
            val viewId = n.viewId
            val desc = n.desc
            (viewId != null && ENTER_ID.containsMatchIn(viewId.substringAfter(":id/"))) ||
                (desc != null && ENTER_DESC.containsMatchIn(desc))
        }.takeIf { it >= 0 }

    private fun safe(s: String?) =
        s.orEmpty().substringAfter(":id/").take(80).filter { it.isLetterOrDigit() || it in "._$" }.ifEmpty { "none" }
}
