package dev.clavent.mcp

import dev.clavent.tools.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.ArrayDeque

/**
 * What Claude is doing on the phone right now, for the bubble's status line and the screen-edge glow
 * (shown while screen tools run, like Dsh-Android's "screen edge lights up").
 */
object AgentStatus {
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status

    private val _screenActive = MutableStateFlow(false)
    val screenActive: StateFlow<Boolean> = _screenActive

    private val labels = ArrayDeque<String>()

    @Volatile private var running = 0

    /** Resolves string resources; set once at app start (D1). Unset (unit tests), labels come out empty. */
    @Volatile private var strings: (Int) -> String = { "" }

    fun init(resolve: (Int) -> String) {
        strings = resolve
    }

    @Synchronized
    fun begin(
        tool: PhoneTool,
        args: JsonObject,
    ) {
        running++
        labels.addLast(label(tool.name, args))
        _status.value = labels.last()
        if (tool.group == "screen" || tool.name == "app_open") _screenActive.value = true
    }

    @Synchronized
    fun end() {
        running = (running - 1).coerceAtLeast(0)
        if (labels.isNotEmpty()) labels.removeLast()
        _status.value = labels.lastOrNull()
        if (running == 0) _screenActive.value = false
    }

    fun label(
        name: String,
        args: JsonObject,
    ): String {
        fun s(k: String) = (args[k] as? JsonPrimitive)?.contentOrNull?.take(40)
        return when (name) {
            "screen_read", "screen_find_text" -> strings(R.string.status_reading)
            "screen_capture" -> strings(R.string.status_capture)
            "screen_tap" -> strings(R.string.status_tapping) + (s("text") ?: s("node"))?.let { ": $it" }.orEmpty()
            "screen_do" -> strings(R.string.status_series)
            "screen_type" -> strings(R.string.status_typing)
            "screen_swipe", "screen_drag", "screen_pinch" -> strings(R.string.status_swiping)
            "screen_scroll" -> strings(R.string.status_scrolling) + s("direction")?.let { " ($it)" }.orEmpty()
            "screen_key" -> strings(R.string.status_key) + s("key")?.let { ": $it" }.orEmpty()
            "screen_wait" -> strings(R.string.status_waiting)
            "app_open" -> strings(R.string.status_opening) + (s("name") ?: s("package") ?: s("uri"))?.let { ": $it" }.orEmpty()
            "app_list" -> strings(R.string.status_listing_apps)
            "notif_read" -> strings(R.string.status_notif_read)
            "notif_wait" -> strings(R.string.status_notif_wait) + s("from")?.let { ": $it" }.orEmpty()
            "notif_reply" -> strings(R.string.status_notif_reply)
            "android_shell" -> strings(R.string.status_shell)
            "approve" -> strings(R.string.status_approve)
            else -> name
        }
    }
}
