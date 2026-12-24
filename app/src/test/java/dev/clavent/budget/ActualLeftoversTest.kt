package dev.clavent.budget

import dev.clavent.settings.ProviderSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ActualLeftoversTest {
    @get:Rule val tmp = TemporaryFolder()

    private class MapSecrets : ProviderSecrets {
        val map = mutableMapOf("actual_bridge_token" to "t", "actual_password" to "p", "provider_kimi" to "k")

        override fun get(name: String) = map[name]

        override fun put(
            name: String,
            value: String?,
        ) {
            if (value == null) map.remove(name) else map[name] = value
        }

        override fun has(name: String) = name in map
    }

    @Test fun removesActualDirAndBothSecrets() {
        val files = tmp.newFolder("files")
        File(files, "actual/runtime/bridge").mkdirs()
        File(files, "actual/runtime/bridge/bridge.mjs").writeText("x")
        val secrets = MapSecrets()
        ActualLeftovers.clean(files, secrets)
        assertFalse(File(files, "actual").exists())
        assertEquals(setOf("provider_kimi"), secrets.map.keys)
    }

    @Test fun secondRunIsANoOp() {
        val files = tmp.newFolder("files2")
        val secrets = MapSecrets()
        ActualLeftovers.clean(files, secrets)
        ActualLeftovers.clean(files, secrets)
        assertEquals(setOf("provider_kimi"), secrets.map.keys)
    }
}
