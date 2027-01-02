package dev.clavent.policy

import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.ui.ApprovalKind
import dev.clavent.ui.ApprovalLook
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

sealed interface Decision {
    data object Allow : Decision

    data class Deny(val reason: String) : Decision

    data class NeedsUser(val reason: String) : Decision
}

/** ADR-0064: a recipient the device itself verified (contact book), never model free text. */
data class VerifiedRecipient(
    val fingerprint: String,
    val masked: String,
    val label: String?,
)

/** What the policy needs to know about the device. */
interface DeviceGuard {
    fun isLocked(): Boolean

    fun foregroundApp(): Pair<String?, String?>

    /** The verified recipient of this call, when the device can prove one; null hides the "always" scope. */
    fun verifiedRecipient(
        tool: String,
        args: JsonObject,
    ): VerifiedRecipient? = null
}

/** Asks the user on the phone itself; answers never come from proot. */
interface Approvals {
    suspend fun request(
        tool: String,
        title: String,
        detail: String,
    ): Boolean

    /** Like [request], saying why a refusal happened (A9); approvers that cannot tell report the user's no. */
    suspend fun ask(
        tool: String,
        title: String,
        detail: String,
    ): ApprovalAnswer = ApprovalAnswer.of(request(tool, title, detail))
}

/**
 * Every tool call passes through here (ADR-0002, ADR-0009). READ runs; WRITE/SENSITIVE ask on
 * the phone (Ask mode cards every non-READ action, F5/ADR-0025, ADR-0065); DANGEROUS never runs. Tools can
 * escalate a single call with ToolContext.requestApproval.
 */
class PolicyEngine(
    private val guard: DeviceGuard,
    private val approvals: Approvals,
    private val disabledGroups: () -> Set<String> = { emptySet() },
    /** Packages the user exempted from the finance heuristic in Settings (e.g. an expense tracker called "Wallet"). */
    private val financeExempt: () -> Set<String> = { emptySet() },
    /** A task bearer that was revoked while an approval card was up must not execute afterwards. */
    private val grantIsLive: (TaskCalls.Grant?) -> Boolean = { it == null || it.isLive() },
    /** Opens the lock screen with the user's saved PIN when they allowed it (ADR-0042); true = now unlocked. */
    private val unlocker: (suspend () -> Boolean)? = null,
    /** ADR-0051: the per-app access matrix for the app in front; only adds a card (ASK) or a refusal (OFF). */
    private val appAccess: (String?, AppAction) -> AccessLevel = { _, _ -> AccessLevel.ALLOW },
    /** ADR-0053: a chat session opened on the lock screen; false = the owner did not confirm, the call stops. */
    private val ownerGate: (suspend (PhoneTool) -> Boolean)? = null,
    /** ADR-0152, ADR-0155: the permission or key the call lacks, in the words the agent gets; told before the user is asked about the call. */
    private val lacking: suspend (PhoneTool, JsonObject) -> String? = { _, _ -> null },
) {
    suspend fun check(
        tool: PhoneTool,
        args: JsonObject = JsonObject(emptyMap()),
    ): Decision {
        if (!grantIsLive(currentCoroutineContext()[TaskCalls.Grant])) return Decision.Deny("The task run is no longer active.")
        if (tool.risk == Risk.DANGEROUS) return Decision.Deny("'${tool.name}' is blocked by hardline policy.")
        if (tool.group in disabledGroups()) {
            return Decision.NeedsUser(
                "The user turned off '${tool.group}' tools in Clavent settings. Tell them, or ask them to turn it back on.",
            )
        }
        if (ownerGate != null && currentCoroutineContext()[TaskCalls.Grant] == null && !ownerGate.invoke(tool)) {
            return Decision.NeedsUser(Refusal.OWNER_UNVERIFIED.message(tool.name))
        }
        if (tool.needsUnlock && guard.isLocked() && unlocker?.invoke() != true) return Decision.NeedsUser("The phone is locked; ask the user to unlock it.")
        lacking(tool, args)?.let { return Decision.NeedsUser(it) }
        // Shell input acts on the screen as much as a tap does (Orion t10: it slipped past the financial-app rule). Orion's own
        // Futures screen is not locked (user 2026-12-06): every real order, close or setting there needs the fingerprint.
        bankInFront(tool, args)?.let { return it }
        var asked = false
        val series = series()
        AppAccess.action(tool.name, tool.group, tool.risk, args)?.let { action ->
            val (pkg, label) = guard.foregroundApp()
            when (val level = appAccess(pkg, action)) {
                AccessLevel.OFF ->
                    return Decision.NeedsUser(
                        "The user turned off this kind of action (${action.name.lowercase()}) in ${label ?: pkg} " +
                            "(Clavent Settings → App access). Tell them, or do it another way.",
                    )
                AccessLevel.ASK, AccessLevel.ASK_OUTWARD ->
                    if (series?.coversAccess(pkg, action == AppAction.TAP) == true) {
                        asked = true
                    } else {
                        // Stored ASK: a card nothing skips (AlwaysAsk). Default-derived ASK_OUTWARD: the
                        // normal outward path — auto mode still cannot approve it, full approval can.
                        val marker: CoroutineContext =
                            if (level == AccessLevel.ASK) TaskCalls.AlwaysAsk() else TaskCalls.Outward()
                        val answer =
                            withContext(marker + approvalScope(tool, args)) {
                                approvals.ask(tool.name, "Clavent: ${tool.verb} · ${label ?: pkg}", tool.summarize(args))
                            }
                        if (!grantIsLive(currentCoroutineContext()[TaskCalls.Grant])) return Decision.NeedsUser("The task run of '${tool.name}' has ended.")
                        answer.refusal?.let { return Decision.NeedsUser(it.message(tool.name)) }
                        asked = true
                    }
                AccessLevel.ALLOW -> Unit
            }
        }
        if (series?.coversPlain(guard.foregroundApp().first, tool.group) == true) asked = true
        if (tool.risk != Risk.READ && !asked) {
            val answer =
                withContext(approvalScope(tool, args) + leaving(tool, args)) {
                    approvals.ask(tool.name, "Clavent: ${tool.verb}", tool.summarize(args))
                }
            if (!grantIsLive(currentCoroutineContext()[TaskCalls.Grant])) return Decision.NeedsUser("The task run of '${tool.name}' has ended.")
            answer.refusal?.let { return Decision.NeedsUser(it.message(tool.name)) }
            asked = true
        }
        // A card can wait for minutes: the app in front may be another one by the time the user says yes.
        return (if (asked) bankInFront(tool, args) else null) ?: Decision.Allow.also { Outbound.noteTool(tool.name) }
    }

    /** A page opened with a long value in its address can carry what was just read: that card is outward. */
    private fun leaving(
        tool: PhoneTool,
        args: JsonObject,
    ): CoroutineContext {
        val url = (args["url"] as? JsonPrimitive)?.contentOrNull ?: return EmptyCoroutineContext
        val leaves = Outbound.addressAsks(url) || (tool.name in Outbound.POSTS && Outbound.holdsPrivate())
        return if (tool.risk != Risk.READ && leaves) TaskCalls.Outward() else EmptyCoroutineContext
    }

    /** The refusal when [tool] would act on the screen and a financial app is in front right now. */
    private fun bankInFront(
        tool: PhoneTool,
        args: JsonObject,
    ): Decision.NeedsUser? {
        val actsOnScreen = (tool.group == "screen" && tool.risk != Risk.READ) || ScreenInput.drives(tool.name, args)
        if (!actsOnScreen) return null
        val (pkg, label) = guard.foregroundApp()
        if (pkg in financeExempt() || !Hardline.isFinancialApp(pkg, label)) return null
        return Decision.NeedsUser(
            "Screen control is disabled in financial apps (${label ?: pkg}). Ask the user to do this step, " +
                "or — if this is not a banking app — to exempt it in Clavent Settings → Security.",
        )
    }

    /**
     * ADR-0097: the admitted `screen_do` call this step belongs to. A task's allow-list and a mini app's grants still
     * decide every step on their own.
     */
    private suspend fun series(): TaskCalls.Series? {
        val ctx = currentCoroutineContext()
        return ctx[TaskCalls.Series]?.takeIf { ctx[TaskCalls.Grant] == null && ctx[TaskCalls.MiniApp] == null }
    }

    /**
     * ADR-0064 §1/§9: the scope a scoped grant could cover for this call. The package comes from the device
     * guard's foreground app (never from args, so the model cannot forge it) and the recipient only when the
     * guard verified one. Installed by the caller around the whole call so tool-escalated asks carry it too.
     * Never throws: a guard failure yields a scope-less call, which simply cannot be grant-answered.
     */
    fun approvalScope(
        tool: PhoneTool,
        args: JsonObject,
    ): CoroutineContext {
        val (pkg, label) = runCatching { guard.foregroundApp() }.getOrDefault(null to null)
        val recipient = runCatching { guard.verifiedRecipient(tool.name, args) }.getOrNull()
        val action =
            AppAccess.action(tool.name, tool.group, tool.risk, args)?.name
                ?: if (tool.name == "notif_reply") "SEND" else null
        val scope =
            TaskCalls.ApprovalScope(
                tool = tool.name.removePrefix("mcp__phone__"),
                pkg = pkg.orEmpty(),
                pkgLabel = label,
                kind = scopeKind(ApprovalLook.kind(tool.name)),
                action = action,
                target = recipient?.let { TaskCalls.ApprovalScope.Target(it.fingerprint, it.masked, it.label) },
            )
        return scope
    }

    private fun scopeKind(kind: ApprovalKind): TaskCalls.ApprovalScope.Kind =
        when (kind) {
            ApprovalKind.MESSAGE -> TaskCalls.ApprovalScope.Kind.MESSAGE
            ApprovalKind.SCREEN -> TaskCalls.ApprovalScope.Kind.SCREEN
            ApprovalKind.MONEY -> TaskCalls.ApprovalScope.Kind.MONEY
            ApprovalKind.LOCK -> TaskCalls.ApprovalScope.Kind.LOCK
            ApprovalKind.SYSTEM -> TaskCalls.ApprovalScope.Kind.SYSTEM
            ApprovalKind.OTHER -> TaskCalls.ApprovalScope.Kind.OTHER
        }

    fun context(tool: PhoneTool) =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean {
                val allowed = approvals.request(tool.name, title, detail)
                return allowed && grantIsLive(currentCoroutineContext()[TaskCalls.Grant]) && bankInFront(tool, JsonObject(emptyMap())) == null
            }
        }
}
