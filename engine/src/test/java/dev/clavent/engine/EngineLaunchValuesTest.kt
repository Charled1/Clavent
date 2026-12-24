package dev.clavent.engine

import dev.clavent.mcp.RemoteMcpServer
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * P0-5 (report 01): the `:engine` process must never read SharedPreferences itself (each process
 * caches them separately). It gets launch values from the main process through [EngineLaunchValuesSource];
 * the engine-side [EngineLaunchReader] consults that source on every read, so a value the user
 * changes after the engine side exists is seen fresh instead of a stale cached copy.
 */
class EngineLaunchValuesTest {
    private fun values(
        personality: String,
        token: String = "tok-1",
    ) = EngineLaunchValues(
        phoneMcpToken = token,
        personality = personality,
        providers =
            listOf(
                Provider(
                    id = "openai",
                    displayName = "OpenAI API",
                    baseUrl = "https://api.openai.com/v1",
                    api = ProviderSpec.API_CHAT,
                    models = listOf("gpt-4.1"),
                    hasKey = true,
                ),
            ),
        keys = mapOf("openai" to "sk-openai"),
        mcpTokens = mapOf("srv1" to "mcp-secret"),
        remoteMcpServers = listOf(RemoteMcpServer("srv1", "Srv", "https://example.com/mcp")),
    )

    @Test fun valueChangedAfterEngineStartIsSeenByTheEngineSideReader() {
        // The main process's current settings, behind the injected source.
        var personality = "short"
        var token = "tok-1"
        val source = EngineLaunchValuesSource { values(personality, token) }
        val reader = EngineLaunchReader(source)
        assertEquals("short", reader.read().personality)
        assertEquals("tok-1", reader.read().phoneMcpToken)
        // The user changes settings in the UI after the engine side already exists.
        personality = "warm"
        token = "tok-2"
        val seen = reader.read()
        assertEquals("warm", seen.personality)
        assertEquals("tok-2", seen.phoneMcpToken)
        assertEquals(mapOf("openai" to "sk-openai"), seen.keys)
    }

    @Test fun jsonRoundTripKeepsEveryValue() {
        val original = values("detailed")
        assertEquals(original, EngineLaunchValues.fromJson(original.toJson()))
    }
}
