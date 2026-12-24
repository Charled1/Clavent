package dev.clavent.tools.screen

import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import dev.clavent.policy.Hardline
import dev.clavent.policy.TaskCalls
import dev.clavent.settings.ProviderSecrets
import kotlinx.coroutines.withContext

/** SecretStore name prefix for app passwords: `app_pw:<package>` (ADR-0042). */
const val VAULT_PREFIX = "app_pw:"

/** SecretStore name prefix for an unmarked field the user allowed: `app_pw_field:<package>|<view id>` (ADR-0042). */
const val VAULT_FIELD_PREFIX = "app_pw_field:"

fun vaultFieldKey(
    pkg: String,
    viewId: String,
) = "$VAULT_FIELD_PREFIX$pkg|$viewId"

fun vaultFieldPackage(key: String): String = key.removePrefix(VAULT_FIELD_PREFIX).substringBefore('|')

/** Forgets every unmarked field remembered for [pkg] (its password was deleted). */
fun forgetVaultFields(
    secrets: ProviderSecrets,
    pkg: String,
) {
    secrets.names(VAULT_FIELD_PREFIX).filter { vaultFieldPackage(it) == pkg }.forEach { secrets.put(it, null) }
}

/** [editable], [viewId] and [name] matter only for a field the app did not mark as a password field. */
data class FillTarget(
    val isPassword: Boolean,
    val pkg: String?,
    val inWebView: Boolean,
    val editable: Boolean = isPassword,
    val viewId: String? = null,
    val name: String? = null,
)

sealed interface FillDecision {
    data class Refuse(val reason: String) : FillDecision

    data object Fill : FillDecision

    /** An unmarked text field: the user must allow it (never full approval or a task grant). */
    data class AskUser(val fieldName: String?) : FillDecision
}

/** What `password_fill` may do with [target] (ADR-0042). */
object PasswordFillCheck {
    fun decide(
        fg: Pair<String?, String?>,
        saved: Boolean,
        exempt: Set<String>,
        target: FillTarget?,
        remembered: Boolean,
    ): FillDecision {
        refuse(fg, saved, exempt, target)?.let { return FillDecision.Refuse(it) }
        val t = target!!
        if (t.isPassword) return FillDecision.Fill
        if (!t.editable) return FillDecision.Refuse("That is not a text field; tap the password box first.")
        return if (remembered && t.viewId != null) FillDecision.Fill else FillDecision.AskUser(t.name)
    }

    private fun refuse(
        fg: Pair<String?, String?>,
        saved: Boolean,
        exempt: Set<String>,
        target: FillTarget?,
    ): String? {
        val (pkg, label) = fg
        if (pkg == null) return "There is no app in front to fill a password into."
        if (Hardline.isVaultBlocked(pkg, label, exempt)) {
            return "Saved passwords are not allowed for ${label ?: pkg} (banking, password manager or browser). Ask the user."
        }
        if (!saved) {
            return "No saved password for ${label ?: pkg}. Ask the user to add it in Clavent Settings → Security → App passwords, " +
                "or to type it themselves."
        }
        if (target == null) return "There is no password field on screen. Tap the field first."
        if (target.pkg != pkg) return "That field belongs to another app than ${label ?: pkg}; not filling it."
        if (target.inWebView) return "That field is on a web page inside the app; ask the user to enter the password."
        return null
    }
}

/** `password_fill`: writes the saved password of the app in front into its real password field; the model never sees it. */
fun passwordFillTool(
    secrets: ProviderSecrets,
    financeExempt: () -> Set<String>,
    session: ScreenSession,
    label: (String?) -> String?,
    agent: AgentScreen?,
    audit: (String) -> Unit,
    text: (Int, Array<out Any>) -> String,
): PhoneTool =
    object : ScreenTool(
        "password_fill",
        Risk.WRITE,
        "Fills the user's saved password for the app in front into its password field. You never see the password. " +
            "Use it when an app asks for its password; then tap its log-in button. If the app did not mark the box as a " +
            "password field, tap the box first: the user is asked once on the phone. If none is saved, ask the user to add it " +
            "in Clavent Settings → Security → App passwords.",
        { string("node", "Password field id from the latest screen_read (default: the focused field)") },
        agent,
    ) {
        override suspend fun run(
            args: Args,
            ctx: ToolContext,
            service: PhoneAccessibilityService,
        ): ToolResult {
            val before = session.read(service)
            val pkg = before.packageName
            val info =
                args.str("node")?.let { before.find(it)?.second }
                    ?: service.appRoot()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT).let { focused ->
                        // A real password field first; else the focused text box, which the user must allow.
                        focused?.takeIf { it.isPassword } ?: before.infos.firstOrNull { it.isPassword } ?: focused?.takeIf { it.isEditable }
                    }
            info?.refresh()
            val target =
                info?.let {
                    FillTarget(
                        it.isPassword,
                        it.packageName?.toString(),
                        inWebView(it),
                        editable = it.isEditable,
                        viewId = it.viewIdResourceName,
                        name = (it.hintText ?: it.contentDescription ?: it.viewIdResourceName?.substringAfter('/'))?.toString(),
                    )
                }
            val key = VAULT_PREFIX + pkg
            val fieldKey = target?.viewId?.let { id -> pkg?.let { vaultFieldKey(it, id) } }
            val decision =
                PasswordFillCheck.decide(
                    pkg to label(pkg),
                    pkg != null && secrets.has(key),
                    financeExempt(),
                    target,
                    remembered = fieldKey != null && secrets.has(fieldKey),
                )
            when (decision) {
                is FillDecision.Refuse -> {
                    audit("password_fill ${pkg ?: "?"} refused")
                    return ToolResult(decision.reason, Effect.NEEDS_USER)
                }
                is FillDecision.AskUser -> {
                    val app = label(pkg) ?: pkg!!
                    val field = decision.fieldName ?: "?"
                    // UserOnly: full approval, auto mode and a task's allow-list never answer this card.
                    val allowed =
                        withContext(TaskCalls.UserOnly()) {
                            ctx.requestApproval(
                                text(dev.clavent.tools.R.string.vault_unmarked_title, arrayOf(app)),
                                text(dev.clavent.tools.R.string.vault_unmarked_detail, arrayOf(app, field)),
                            )
                        }
                    if (!allowed) {
                        audit("password_fill $pkg unmarked field declined")
                        return ToolResult(
                            "The user did not allow writing the password into that field. Ask them to enter it.",
                            Effect.NEEDS_USER,
                        )
                    }
                    fieldKey?.let { secrets.put(it, "1") }
                    audit("password_fill $pkg unmarked field allowed${if (fieldKey != null) " and remembered" else ""}")
                }
                FillDecision.Fill -> Unit
            }
            // G0/Y-2: whatever this field held after the fill must never come back in a read.
            session.maskPasswordField(pkg, target?.viewId)
            val ok =
                secrets.get(key)?.let { secret ->
                    info!!.performAction(
                        AccessibilityNodeInfo.ACTION_SET_TEXT,
                        Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, secret) },
                    )
                } ?: false
            audit("password_fill $pkg ${if (ok) "ok" else "failed"}")
            if (!ok) return ToolResult("The password field did not accept the saved password. Ask the user.", Effect.FAILED)
            return session.after(service, before, "Saved password filled") { Verification.UNVERIFIED }
        }
    }

private fun inWebView(node: AccessibilityNodeInfo): Boolean {
    var n: AccessibilityNodeInfo? = node
    repeat(12) {
        val cur = n ?: return false
        if (cur.className?.toString() == "android.webkit.WebView") return true
        n = cur.parent
    }
    return false
}
