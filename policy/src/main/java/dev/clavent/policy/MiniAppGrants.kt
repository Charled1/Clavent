package dev.clavent.policy

import dev.clavent.ui.ApprovalKind
import dev.clavent.ui.ApprovalLook
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Stitch 38: the per-mini-app remembered tools behind the mini-app sheet's "Always allow" button.
 *
 * A record answers only calls from the same mini app ([appId]) for the same [tool], and a call reaches
 * this book only after the bridge checked the tool against the app's manifest — so a remembered tool can
 * never widen the allow list. [eligible] keeps money-moving, lock, screen and system tools asking on
 * every call: those always card, whatever was remembered for them.
 */
@Serializable
data class MiniGrant(val appId: String, val tool: String)

/**
 * The remembered mini-app tools (pure and clock-free, like [ApprovalGrants]): every mutation is handed to
 * [onChange] for persistence, and a failed persist is retried by the store's next refresh. Fail-closed:
 * an undecodable persisted book restores empty, so a corrupt file can only remove remembered tools.
 */
class MiniAppGrants(
    private val onChange: (List<MiniGrant>) -> Unit = {},
    restored: List<MiniGrant> = emptyList(),
) {
    private val all = restored.toMutableList()

    @Synchronized
    fun allows(
        appId: String,
        tool: String,
    ): Boolean = all.any { it.appId == appId && it.tool == tool }

    /** Remembers [tool] for [appId]; false (and nothing stored) when the tool may never be remembered. */
    @Synchronized
    fun remember(
        appId: String,
        tool: String,
    ): Boolean {
        if (!eligible(tool) || allows(appId, tool)) return false
        all += MiniGrant(appId, tool)
        onChange(all.toList())
        return true
    }

    @Synchronized
    fun revoke(
        appId: String,
        tool: String,
    ) {
        if (all.removeAll { it.appId == appId && it.tool == tool }) onChange(all.toList())
    }

    @Synchronized
    fun revokeAll() {
        if (all.isEmpty()) return
        all.clear()
        onChange(emptyList())
    }

    @Synchronized
    fun live(): List<MiniGrant> = all.toList()

    companion object {
        /**
         * Payment wording beyond the exact [MoneyActions] list: a future payment tool must ask on every
         * call even before it joins that list, so any tool naming money never becomes rememberable.
         */
        private val PAYMENT_WORDS =
            listOf(
                "pay",
                "checkout",
                "purchase",
                "wallet",
                "bank",
                "money",
                "transfer",
                "order",
                "trade",
                "futures",
            )

        /** True when [tool] may be remembered for a mini app: never money, never lock/screen/system. */
        fun eligible(tool: String): Boolean {
            val bare = tool.substringAfterLast("__").lowercase()
            val kind = ApprovalLook.kind(bare)
            return !MoneyActions.isMoney(tool) &&
                PAYMENT_WORDS.none { it in bare } &&
                (kind == ApprovalKind.OTHER || kind == ApprovalKind.MESSAGE)
        }

        private val json = Json { ignoreUnknownKeys = true }
        private val serializer = ListSerializer(MiniGrant.serializer())

        fun encode(records: List<MiniGrant>): String = json.encodeToString(serializer, records)

        fun decode(text: String): List<MiniGrant> {
            return runCatching { json.decodeFromString(serializer, text) }.getOrDefault(emptyList())
        }
    }
}
