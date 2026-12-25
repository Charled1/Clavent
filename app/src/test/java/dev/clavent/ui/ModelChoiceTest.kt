package dev.clavent.ui

import dev.clavent.engine.Capability
import dev.clavent.engine.CapabilityPick
import dev.clavent.engine.CapabilityPicks
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.ModelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a question about models offers, what it says of each from real facts, and when a backup may be taken. */
class ModelChoiceTest {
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
            ModelPickerGroupUi("go", "OpenCode Go", listOf("glm-5.3", "gpt-4o")),
            ModelPickerGroupUi("anthropic", "Anthropic", listOf("claude-sonnet")),
        )

    private fun profile(
        route: DshRoute,
        known: ModelProfile = ModelProfile(),
    ) = ProfileModel(route, route.provider, "https://example.org/v1", known)

    @Test fun `plain work goes by service, after the ones already at work`() {
        val used = DshRoute("anthropic", "claude-sonnet")
        val sections = choiceSections(groups, null, listOf(used, DshRoute("gone", "x")), ::profile)
        assertEquals(listOf(ChoiceKind.RECENT, ChoiceKind.SERVICE, ChoiceKind.SERVICE), sections.map { it.kind })
        assertEquals(listOf(used), sections[0].rows.map { it.route })
        assertEquals(listOf("glm-5.3", "gpt-4o"), sections[1].rows.map { it.route.model })
    }

    @Test fun `work that needs a skill puts those that have it first and those that lack it last`() {
        val blind = DshRoute("anthropic", "claude-sonnet")
        val sections =
            choiceSections(groups, ModelFeature.VISION, listOf(blind)) {
                profile(it, if (it == blind) ModelProfile(overrides = mapOf(ModelFeature.VISION to false)) else ModelProfile())
            }
        assertEquals(listOf(ChoiceKind.CAN, ChoiceKind.UNKNOWN, ChoiceKind.CANNOT), sections.map { it.kind })
        assertEquals(listOf("gpt-4o", "glm-5.3", "claude-sonnet"), sections.flatMap { s -> s.rows.map { it.route.model } })
    }

    @Test fun `a model known to lack tools is said to be unable to use the phone`() {
        val sections = choiceSections(groups, null, emptyList()) { profile(it, ModelProfile(probes = mapOf(ModelFeature.TOOLS to false))) }
        assertTrue(sections.all { s -> s.rows.all { ModelTag.NO_TOOLS in it.tags } })
    }

    @Test fun `search looks at the model and its service and says nothing twice`() {
        val sections = choiceSections(groups, null, listOf(DshRoute("go", "glm-5.3")), ::profile)
        assertEquals(listOf("glm-5.3"), searched(sections, "GLM").flatMap { s -> s.rows.map { it.route.model } })
        assertEquals(listOf("gpt-4o"), searched(sections, "opencode 4o").flatMap { s -> s.rows.map { it.route.model } })
        assertEquals(sections, searched(sections, " "))
        assertTrue(searched(sections, "nope").isEmpty())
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
