package dev.clavent.ui

import dev.clavent.engine.Capability
import dev.clavent.engine.CapabilityPick
import dev.clavent.engine.CapabilityPicks
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ProviderSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stitch 53 picker logic: tags come only from real facts (the "-free" suffix, the provider's
 * vision flag — never an invented "fast" tag), search/filter are pure, the recent list is the
 * currently assigned routes, a backup pick validates like the chain always did, a blank key
 * edit keeps the stored key, and the needs-key predicate is the one truthful status source.
 */
class ModelPicker53Test {
    @Test fun `tags derive only from the free suffix and the vision flag`() {
        assertEquals(listOf(ModelTag.FREE), modelTags("muse-ember-1.1-free", visionCapable = false))
        assertEquals(listOf(ModelTag.VISION), modelTags("gpt-4.1", visionCapable = true))
        assertEquals(
            listOf(ModelTag.FREE, ModelTag.VISION),
            modelTags("glm-5.3-free", visionCapable = true),
        )
        assertEquals(emptyList<ModelTag>(), modelTags("deepseek-v4.1-flash", visionCapable = false))
        assertEquals(emptyList<ModelTag>(), modelTags("model-free2", visionCapable = false))
        assertEquals(emptyList<ModelTag>(), modelTags("free-model", visionCapable = false))
    }

    @Test fun `a keyless provider never needs a key and a keyed provider stops needing one`() {
        // The OpenGo truthfulness rule: requiresKey=false must never read as "no key saved".
        assertFalse(providerNeedsKey(requiresKey = false, hasKey = false))
        assertFalse(providerNeedsKey(requiresKey = false, hasKey = true))
        assertFalse(providerNeedsKey(requiresKey = true, hasKey = true))
        assertTrue(providerNeedsKey(requiresKey = true, hasKey = false))
    }

    @Test fun `a blank key edit keeps the stored key instead of deleting it`() {
        assertNull(keyToSave(""))
        assertNull(keyToSave("   "))
        assertEquals("sk-new", keyToSave("  sk-new  "))
    }

    @Test fun `masked key shows bullets and at most the last four characters`() {
        assertNull(maskedKey(null))
        assertNull(maskedKey("  "))
        assertEquals("••••••••", maskedKey("ab"))
        val masked = maskedKey("sk-1234567890-secret-7f2c")!!
        assertEquals("••••••••7f2c", masked)
        assertFalse(masked.contains("secret"))
        assertFalse(masked.contains("1234"))
    }

    private val groups =
        listOf(
            ModelPickerGroupUi(
                "opencode-go",
                "OpenCode Go",
                visionCapable = true,
                models = listOf("glm-5.3", "grok-4.7"),
            ),
            ModelPickerGroupUi("anthropic", "Anthropic", visionCapable = true, models = listOf("claude-sonnet")),
            ModelPickerGroupUi("local", "Local", visionCapable = false, models = listOf("llama")),
        )

    @Test fun `search filters models case-insensitively and drops empty groups`() {
        val shown = filteredPickerGroups(groups, query = "GLM", filter = null)
        assertEquals(1, shown.size)
        assertEquals(listOf("glm-5.3"), shown[0].models)
        assertEquals(groups, filteredPickerGroups(groups, query = " ", filter = null))
        assertTrue(filteredPickerGroups(groups, query = "nope", filter = null).isEmpty())
    }

    @Test fun `provider filter keeps only that provider`() {
        val shown = filteredPickerGroups(groups, query = "", filter = "anthropic")
        assertEquals(1, shown.size)
        assertEquals("anthropic", shown[0].providerId)
        assertTrue(filteredPickerGroups(groups, query = "glm", filter = "anthropic").isEmpty())
    }

    @Test fun `picker groups lead with the account route and skip excluded providers`() {
        val specs =
            listOf(
                ProviderSpec(
                    "openai",
                    "OpenAI",
                    "https://api.openai.com/v1",
                    ProviderSpec.API_CHAT,
                    listOf("gpt-4.1"),
                ),
                ProviderSpec(
                    "anthropic",
                    "Anthropic",
                    "https://api.anthropic.com/v1",
                    ProviderSpec.API_ANTHROPIC,
                    listOf("claude-sonnet"),
                ),
            )
        val built =
            pickerGroups(
                definitions = specs,
                accountLabel = "DeepSeek account",
                accountModel = DshRoute.DEFAULT.model,
                include = { it.id == "openai" },
                modelsOf = { it.models },
            )
        assertEquals(listOf(DshRoute.DEFAULT.provider, "openai"), built.map { it.providerId })
        assertEquals(listOf(DshRoute.DEFAULT.model), built[0].models)
        assertEquals("DeepSeek account", built[0].title)
    }

    @Test fun `recent routes are the assigned ones, distinct and in assignment order`() {
        val main = DshRoute("opencode-go", "muse-ember-1.1-free")
        val light = DshRoute("deepseek-api", "deepseek-chat")
        val backups = listOf(DshRoute("zhipu", "glm-5.3"), main)
        val picks =
            CapabilityPicks(
                image = CapabilityPick("openai", "gpt-image-1"),
                speechToText = CapabilityPick("deepseek-api", "deepseek-chat"),
            )
        val recent = recentRoutes(main, light, vision = null, backups = backups, picks = picks)
        assertEquals(
            listOf(main, light, DshRoute("zhipu", "glm-5.3"), DshRoute("openai", "gpt-image-1")),
            recent,
        )
    }

    private val primary = DshRoute("anthropic", "claude-sonnet")
    private val backup1 = DshRoute("openai", "gpt-4.1-mini")
    private val backup2 = DshRoute("gemini", "gemini-2.5-flash")

    @Test fun `a backup pick appends at the end and replaces an existing slot`() {
        assertEquals(
            listOf(backup1),
            backupAfterPick(primary, emptyList(), slot = 0, candidate = backup1),
        )
        assertEquals(
            listOf(backup1, backup2),
            backupAfterPick(primary, listOf(backup1), slot = 1, candidate = backup2),
        )
        assertEquals(
            listOf(backup2),
            backupAfterPick(primary, listOf(backup1), slot = 0, candidate = backup2),
        )
    }

    @Test fun `a backup pick rejects the primary, duplicates, blanks and a third backup`() {
        assertNull(backupAfterPick(primary, emptyList(), slot = 0, candidate = primary))
        assertNull(backupAfterPick(primary, listOf(backup1), slot = 1, candidate = backup1))
        assertNull(backupAfterPick(primary, emptyList(), slot = 0, candidate = DshRoute(" ", "x")))
        assertNull(backupAfterPick(primary, listOf(backup1, backup2), slot = 2, candidate = DshRoute("zhipu", "glm")))
        assertNull(backupAfterPick(primary, emptyList(), slot = 1, candidate = backup1))
    }

    @Test fun `first picker route skips excluded routes`() {
        val candidate =
            firstPickerRoute(
                groups,
                excludedKeys = setOf("opencode-go/glm-5.3", "opencode-go/grok-4.7", "anthropic/claude-sonnet"),
            )
        assertEquals(DshRoute("local", "llama"), candidate)
        val allKeys = groups.flatMap { g -> g.models.map { "${g.providerId}/$it" } }.toSet()
        assertNull(firstPickerRoute(groups, excludedKeys = allKeys))
    }

    @Test fun `usage percent is whole and zero when unlimited`() {
        assertEquals(21, usagePercent(used = 42, limit = 200))
        assertEquals(100, usagePercent(used = 200, limit = 200))
        assertEquals(125, usagePercent(used = 250, limit = 200))
        assertEquals(0, usagePercent(used = 50, limit = 0))
        assertEquals(0, usagePercent(used = -5, limit = 100))
    }

    @Test fun `capability targets keep their kind distinct`() {
        val image = PickerTarget.CapabilityKind(Capability.IMAGE)
        val stt = PickerTarget.CapabilityKind(Capability.SPEECH_TO_TEXT)
        assertFalse(image == stt)
        assertEquals(Capability.IMAGE, (image as PickerTarget.CapabilityKind).capability)
    }
}
