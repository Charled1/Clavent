package dev.clavent.policy

import dev.clavent.mcp.Risk
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** ADR-0051: what a screen call does in the app in front. */
enum class AppAction { READ, TAP, SEND }

/** ADR-0051: ALLOW keeps today's rules; ASK adds a card nothing can skip; ASK_OUTWARD is the default SEND ask. */
enum class AccessLevel { ALLOW, ASK, ASK_OUTWARD, OFF }

/** How long a rule lasts; when it ends, every action of that app becomes ASK (user ruling, design round 5b). */
enum class AccessSpan { ALWAYS, SESSION, HOUR }

@Serializable
data class AppRule(
    val read: AccessLevel = AccessLevel.ALLOW,
    val tap: AccessLevel = AccessLevel.ALLOW,
    val send: AccessLevel = AccessLevel.ASK,
    val span: AccessSpan = AccessSpan.ALWAYS,
    /** When the rule was saved (for [AccessSpan.HOUR]). */
    val setAt: Long = 0L,
    /** The app process it was saved in (for [AccessSpan.SESSION]). */
    val session: String = "",
)

object AppAccess {
    /**
     * The one default for an app with no stored rule: read/tap ALLOW, send ASK ("Sor" in settings).
     * The engine ([level]) and the App access page both read this, so what settings show is what runs.
     */
    val DEFAULT_RULE = AppRule()

    private const val HOUR_MS = 3_600_000L
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), AppRule.serializer())

    /** `input keyevent 66` / KEYCODE_ENTER: typing then Enter sends just like screen_type submit=true. */
    private val SHELL_ENTER =
        Regex("""keyevent\s+(?:--longpress\s+)?(?:66\b|KEYCODE_ENTER\b)""", RegexOption.IGNORE_CASE)

    /** The action class of a call, or null when it does not act on an app's screen. */
    fun action(
        tool: String,
        group: String,
        risk: Risk,
        args: JsonObject,
    ): AppAction? {
        val shellEnter =
            tool == "android_shell" &&
                SHELL_ENTER.containsMatchIn((args["command"] as? JsonPrimitive)?.content.orEmpty())
        return when {
            group == "screen" && risk == Risk.READ -> AppAction.READ
            tool == "screen_type" && (args["submit"] as? JsonPrimitive)?.booleanOrNull == true -> AppAction.SEND
            shellEnter -> AppAction.SEND
            group == "screen" -> AppAction.TAP
            ScreenInput.drives(tool, args) -> AppAction.TAP
            else -> null
        }
    }

    fun level(
        rule: AppRule?,
        action: AppAction,
        now: Long,
        session: String,
    ): AccessLevel {
        // No stored rule: the shared default the settings page shows; SEND asks, never ALLOWs.
        val effective = rule ?: DEFAULT_RULE
        if (expired(effective, now, session)) return AccessLevel.ASK
        return when (action) {
            AppAction.READ -> effective.read
            AppAction.TAP -> effective.tap
            // Default-derived SEND (no stored rule) takes the normal outward path, a stored SEND ask is ASK.
            AppAction.SEND ->
                when {
                    effective.send == AccessLevel.ALLOW -> AccessLevel.ASK
                    rule == null -> AccessLevel.ASK_OUTWARD
                    else -> effective.send
                }
        }
    }

    fun expired(
        rule: AppRule,
        now: Long,
        session: String,
    ): Boolean =
        when (rule.span) {
            AccessSpan.ALWAYS -> false
            AccessSpan.SESSION -> rule.session != session
            AccessSpan.HOUR -> now - rule.setAt >= HOUR_MS
        }

    fun encode(rules: Map<String, AppRule>): String = json.encodeToString(serializer, rules)

    fun decode(s: String): Map<String, AppRule> = runCatching { json.decodeFromString(serializer, s) }.getOrDefault(emptyMap())
}
