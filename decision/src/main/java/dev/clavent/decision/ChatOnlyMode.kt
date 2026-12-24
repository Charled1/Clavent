package dev.clavent.decision

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * The model's way out of a chat-only turn: when answering needs a tool or the user's own data after all, it replies
 * with only this marker (and nothing else) and the client re-runs the same message once with the full tools. The
 * marker never reaches the user.
 */
const val NEEDS_TOOLS_MARKER = "[[needs-tools]]"

/** True when [text] opens with the marker, blanks and any trailing words aside. */
fun startsWithNeedsToolsMarker(text: String): Boolean = text.trimStart().startsWith(NEEDS_TOOLS_MARKER)

/** True when [text] is the marker and nothing else, blanks aside. */
fun isNeedsToolsMarker(text: String): Boolean = text.trim() == NEEDS_TOOLS_MARKER

/** True while a still-growing [text] could yet become the marker (streaming guard: hold, do not show). */
fun needsToolsMarkerPrefix(text: String): Boolean = NEEDS_TOOLS_MARKER.startsWith(text.trimStart())

/**
 * The engine mode (`android/session/mode`, engine/packages/plugin-mode) for a turn the decision model judged plain
 * conversation (ADR-0037 D4). It leaves out `extensions` (every `mcp__*` tool), every device tool group, `shell` and
 * `files_write`, so nothing on the phone can be touched in this turn.
 */
fun chatOnlyMode(): JsonObject =
    buildJsonObject {
        put("id", "chat-only")
        put("name", "Chat")
        put(
            "prompt",
            "The phone tools are off for this message only, because it reads as plain conversation. " +
                "If answering this message actually needs a tool or any of the user's own data, reply with only " +
                "$NEEDS_TOOLS_MARKER and nothing else, no other words at all: the message then runs again with the " +
                "full tools. Otherwise answer normally, without tools.",
        )
        putJsonArray("deviceGroups") {}
        putJsonArray("tools") {
            add(kotlinx.serialization.json.JsonPrimitive("web"))
            add(kotlinx.serialization.json.JsonPrimitive("files_read"))
            add(kotlinx.serialization.json.JsonPrimitive("subagent"))
        }
        put("skills", true)
    }
