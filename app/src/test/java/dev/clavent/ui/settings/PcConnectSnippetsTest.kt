package dev.clavent.ui.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exact PC snippets (docs/computer.md) built from fake tokens only — never a real credential. */
class PcConnectSnippetsTest {
    @Test fun `claude code command fills the current port and token`() {
        assertEquals(
            "claude mcp add -s user --transport http phone http://127.0.0.1:51234/mcp " +
                "--header \"Authorization: Bearer fake-token\"",
            PcConnectSnippets.claudeCodeCommand(51234, "fake-token"),
        )
    }

    @Test fun `claude code command carries no other port`() {
        val command = PcConnectSnippets.claudeCodeCommand(51234, "fake-token")
        assertTrue(command.contains("127.0.0.1:51234/mcp"))
        assertFalse(command.contains("8765"))
    }

    @Test fun `adb forward repeats the current port on both sides`() {
        assertEquals("adb forward tcp:51234 tcp:51234", PcConnectSnippets.adbForwardCommand(51234))
    }

    @Test fun `pc setup is adb forward plus the json snippet with a placeholder token`() {
        assertEquals(
            "adb forward tcp:51234 tcp:51234\n" +
                "\n" +
                "{\n" +
                "  \"mcp\": {\n" +
                "    \"phone\": {\n" +
                "      \"type\": \"remote\",\n" +
                "      \"url\": \"http://127.0.0.1:51234/mcp\",\n" +
                "      \"enabled\": true,\n" +
                "      \"oauth\": false,\n" +
                "      \"headers\": {\n" +
                "        \"Authorization\": \"Bearer <PASTE_PHONE_MCP_TOKEN>\"\n" +
                "      }\n" +
                "    }\n" +
                "  }\n" +
                "}",
            PcConnectSnippets.pcSetup(51234),
        )
    }

    @Test fun `pc setup carries the placeholder and no token value`() {
        val setup = PcConnectSnippets.pcSetup(51234)
        assertTrue(setup.contains("adb forward tcp:51234 tcp:51234"))
        assertTrue(setup.contains("http://127.0.0.1:51234/mcp"))
        assertTrue(setup.contains("Bearer <PASTE_PHONE_MCP_TOKEN>"))
        assertFalse(setup.contains("fake-token"))
        val json = setup.substringAfter("\n\n")
        val phone =
            Json.parseToJsonElement(json)
                .jsonObject["mcp"]!!
                .jsonObject["phone"]!!
                .jsonObject
        assertEquals("http://127.0.0.1:51234/mcp", phone["url"]!!.jsonPrimitive.content)
        assertEquals(
            "Bearer <PASTE_PHONE_MCP_TOKEN>",
            phone["headers"]!!.jsonObject["Authorization"]!!.jsonPrimitive.content,
        )
    }

    @Test fun `open code config is valid json with the url and bearer header`() {
        val phone =
            Json.parseToJsonElement(PcConnectSnippets.openCodeConfig(51234, "fake-token"))
                .jsonObject["mcp"]!!
                .jsonObject["phone"]!!
                .jsonObject
        assertEquals("remote", phone["type"]!!.jsonPrimitive.content)
        assertEquals("http://127.0.0.1:51234/mcp", phone["url"]!!.jsonPrimitive.content)
        assertEquals(true, phone["enabled"]!!.jsonPrimitive.boolean)
        assertEquals(false, phone["oauth"]!!.jsonPrimitive.boolean)
        assertEquals(
            "Bearer fake-token",
            phone["headers"]!!.jsonObject["Authorization"]!!.jsonPrimitive.content,
        )
    }

    @Test fun `open code config escapes a token so the json stays valid`() {
        val weird = "fa\"ke\\token"
        val phone =
            Json.parseToJsonElement(PcConnectSnippets.openCodeConfig(51234, weird))
                .jsonObject["mcp"]!!
                .jsonObject["phone"]!!
                .jsonObject
        assertEquals(
            "Bearer $weird",
            phone["headers"]!!.jsonObject["Authorization"]!!.jsonPrimitive.content,
        )
    }
}
