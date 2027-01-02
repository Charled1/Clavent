package dev.clavent.settings

import dev.clavent.crew.areaSettings
import dev.clavent.futures.FuturesSettingsTest
import dev.clavent.health.MemoryHealthPrefs
import dev.clavent.sports.MemoryKv
import dev.clavent.sports.SportsPrefs
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** docs/ayar-sahipligi.md names who may change every stored setting; a new one without an owner fails here. */
class SettingOwnersTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }

    private val files =
        mapOf(
            "AppSettings" to "settings/src/main/java/dev/clavent/settings/AppSettings.kt",
            "GoalPrefs" to "settings/src/main/java/dev/clavent/settings/GoalPrefs.kt",
            "WrittenDigestPrefs" to "settings/src/main/java/dev/clavent/settings/WrittenDigestPrefs.kt",
            "SportsPrefs" to "sports/src/main/java/dev/clavent/sports/SportsPrefs.kt",
            "HealthPrefs" to "health/src/main/java/dev/clavent/health/HealthPrefs.kt",
            "FuturesSettings" to "futures/src/main/java/dev/clavent/futures/FuturesSettings.kt",
        )

    /** class.setter to (who, note) */
    private val table: Map<String, Pair<String, String>> by lazy {
        var section = ""
        File(root, "docs/ayar-sahipligi.md").readLines().mapNotNull { line ->
            if (line.startsWith("## ")) section = line.removePrefix("## ").trim()
            Regex("\\| `(set\\w+)` \\| (\\S+) \\| (.*) \\|").matchEntire(line)?.destructured?.let { (name, who, note) -> "$section.$name" to (who to note) }
        }.toMap()
    }

    @Test fun `every stored setting has an owner in the table and nothing else does`() {
        val code = files.flatMap { (name, path) -> Regex("fun (set[A-Z]\\w*)").findAll(File(root, path).readText()).map { "$name.${it.groupValues[1]}" } }.toSet()
        assertEquals(code.sorted(), table.keys.sorted())
        assertEquals(emptyList<String>(), table.filter { it.value.first !in setOf("ajan", "araç", "kullanıcı", "durum") }.keys.toList())
    }

    @Test fun `the agents' settings are exactly the ones the table gives them`() {
        val keys =
            areaSettings(AppSettings(FuturesSettingsTest.FakePrefs()), {
                SportsPrefs(MemoryKv())
            }, { MemoryHealthPrefs() }).map { it.key.replace(Regex("^sports_alerts_.*"), "sports_alerts_*") }.toSet()
        assertEquals(keys.sorted(), table.values.filter { it.first == "ajan" }.map { it.second.trim('`') }.sorted())
    }
}
