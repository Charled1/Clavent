package dev.clavent.policy

import dev.clavent.mcp.Risk
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppAccessTest {
    private val none = JsonObject(emptyMap())

    private fun args(vararg kv: Pair<String, Any>) = JsonObject(kv.associate { (k, v) -> k to (if (v is Boolean) JsonPrimitive(v) else JsonPrimitive(v.toString())) })

    @Test
    fun `screen reads are read, typing with submit is send, other screen actions are tap`() {
        assertEquals(AppAction.READ, AppAccess.action("screen_read", "screen", Risk.READ, none))
        assertEquals(AppAction.SEND, AppAccess.action("screen_type", "screen", Risk.WRITE, args("text" to "x", "submit" to true)))
        assertEquals(AppAction.TAP, AppAccess.action("screen_type", "screen", Risk.WRITE, args("text" to "x")))
        assertEquals(AppAction.TAP, AppAccess.action("screen_tap", "screen", Risk.SENSITIVE, none))
        assertEquals(AppAction.TAP, AppAccess.action("android_shell", "system", Risk.SENSITIVE, args("command" to "input tap 10 10")))
        assertNull(AppAccess.action("android_shell", "system", Risk.SENSITIVE, args("command" to "dumpsys battery")))
        assertNull(AppAccess.action("file_read", "files", Risk.READ, none))
    }

    @Test
    fun `an app without a rule uses the defaults the settings show`() {
        // Settings shows a rule-less app as read=ALLOW, tap=ALLOW, send=ASK ("Sor"); the engine must
        // resolve the same: SEND is ASK_OUTWARD (the default-derived ask), never ALLOW.
        assertEquals(AccessLevel.ALLOW, AppAccess.level(null, AppAction.READ, now = 0L, session = "s"))
        assertEquals(AccessLevel.ALLOW, AppAccess.level(null, AppAction.TAP, now = 0L, session = "s"))
        assertEquals(AccessLevel.ASK_OUTWARD, AppAccess.level(null, AppAction.SEND, now = 0L, session = "s"))
    }

    @Test
    fun `the engine default is the one shared settings default`() {
        assertEquals(AppRule(), AppAccess.DEFAULT_RULE)
        assertEquals(AccessLevel.ASK, AppAccess.DEFAULT_RULE.send)
        assertEquals(
            AppAccess.level(AppAccess.DEFAULT_RULE, AppAction.READ, 0L, "s"),
            AppAccess.level(null, AppAction.READ, 0L, "s"),
        )
        assertEquals(
            AppAccess.level(AppAccess.DEFAULT_RULE, AppAction.SEND, 0L, "s"),
            AccessLevel.ASK,
        )
    }

    @Test
    fun `shell enter after typing counts as send`() {
        fun shell(command: String): AppAction? {
            return AppAccess.action("android_shell", "system", Risk.SENSITIVE, args("command" to command))
        }
        assertEquals(AppAction.SEND, shell("input keyevent 66"))
        assertEquals(AppAction.SEND, shell("input text hi; input keyevent KEYCODE_ENTER"))
        assertEquals(AppAction.TAP, shell("input tap 10 10"))
    }

    @Test
    fun `a rule decides each action`() {
        val rule = AppRule(read = AccessLevel.ALLOW, tap = AccessLevel.OFF, send = AccessLevel.ASK)
        assertEquals(AccessLevel.ALLOW, AppAccess.level(rule, AppAction.READ, 0L, "s"))
        assertEquals(AccessLevel.OFF, AppAccess.level(rule, AppAction.TAP, 0L, "s"))
        assertEquals(AccessLevel.ASK, AppAccess.level(rule, AppAction.SEND, 0L, "s"))
    }

    @Test
    fun `send can never be allowed outright`() {
        assertEquals(AccessLevel.ASK, AppAccess.level(AppRule(send = AccessLevel.ALLOW), AppAction.SEND, 0L, "s"))
    }

    @Test
    fun `an hour rule turns into ask when the hour is over`() {
        val rule = AppRule(tap = AccessLevel.OFF, span = AccessSpan.HOUR, setAt = 1_000L)
        assertEquals(AccessLevel.OFF, AppAccess.level(rule, AppAction.TAP, 1_000L + 59 * 60_000L, "s"))
        assertEquals(AccessLevel.ASK, AppAccess.level(rule, AppAction.TAP, 1_000L + 60 * 60_000L, "s"))
        assertEquals(AccessLevel.ASK, AppAccess.level(rule, AppAction.READ, 1_000L + 60 * 60_000L, "s"))
    }

    @Test
    fun `a session rule ends when the app restarts`() {
        val rule = AppRule(read = AccessLevel.OFF, span = AccessSpan.SESSION, session = "boot-1")
        assertEquals(AccessLevel.OFF, AppAccess.level(rule, AppAction.READ, 0L, "boot-1"))
        assertEquals(AccessLevel.ASK, AppAccess.level(rule, AppAction.READ, 0L, "boot-2"))
    }

    @Test
    fun `rules round-trip through storage`() {
        val rules = mapOf("com.whatsapp" to AppRule(tap = AccessLevel.ASK, span = AccessSpan.HOUR, setAt = 5L))
        assertEquals(rules, AppAccess.decode(AppAccess.encode(rules)))
        assertEquals(emptyMap<String, AppRule>(), AppAccess.decode("bozuk"))
    }
}
