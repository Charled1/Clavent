package dev.clavent.ui.settings

/**
 * Ready-to-paste PC connection snippets for phone-mcp (docs/computer.md). Pure string building so the
 * exact text a gated copy puts on the clipboard is unit-testable without a device or a real token;
 * callers pass the token only after the device-credential gate has succeeded.
 */
internal object PcConnectSnippets {
    /** The Claude Code registration command with the live port and token filled in. */
    fun claudeCodeCommand(
        port: Int,
        token: String,
    ): String =
        "claude mcp add -s user --transport http phone " +
            "http://127.0.0.1:$port/mcp --header \"Authorization: Bearer $token\""

    /** The OpenCode `opencode.json` block: merge the `mcp.phone` entry in, keeping any other servers. */
    fun openCodeConfig(
        port: Int,
        token: String,
    ): String =
        listOf(
            "{",
            "  \"mcp\": {",
            "    \"phone\": {",
            "      \"type\": \"remote\",",
            "      \"url\": \"http://127.0.0.1:$port/mcp\",",
            "      \"enabled\": true,",
            "      \"oauth\": false,",
            "      \"headers\": {",
            "        \"Authorization\": \"Bearer ${escapeJson(token)}\"",
            "      }",
            "    }",
            "  }",
            "}",
        ).joinToString("\n")

    /** The one PC-side step the snippets cannot do for the user: forward the live port over adb. */
    fun adbForwardCommand(port: Int): String = "adb forward tcp:$port tcp:$port"

    /**
     * The token-free ready-to-paste setup: the `adb forward` command plus the MCP client JSON for
     * the live port, with the bearer token left as [TOKEN_PLACEHOLDER] for the user to paste. Takes
     * no token, so it can never carry one; callers copy it without the device-credential gate.
     */
    fun pcSetup(port: Int): String = adbForwardCommand(port) + "\n\n" + openCodeConfig(port, TOKEN_PLACEHOLDER)

    /** What the user replaces with the real token (copied separately, behind the device gate). */
    const val TOKEN_PLACEHOLDER = "<PASTE_PHONE_MCP_TOKEN>"

    /** Keeps a token value from breaking out of the JSON string it is pasted into. */
    private fun escapeJson(value: String): String =
        value
            .map { ch ->
                when (ch) {
                    '"' -> "\\\""
                    '\\' -> "\\\\"
                    '\n' -> "\\n"
                    '\r' -> "\\r"
                    '\t' -> "\\t"
                    else -> if (ch < ' ') "\\u%04x".format(ch.code) else ch.toString()
                }
            }.joinToString("")
}
