package dev.clavent

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Android 14 and newer only: on an older one each of these stops the app the moment it is reached. Android's own check
 * (`:app:lintDebug`, NewApi) covers the Android modules; this also reads the plain ones it does not look at.
 */
class OldAndroidTest {
    @Test
    fun `no source calls a date function Android 13 does not have`() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }
        val found =
            root.listFiles().orEmpty().map { File(it, "src/main/java") }.filter { it.isDirectory }.flatMap { it.walkTopDown() }
                .filter { it.extension == "kt" && TOO_NEW.containsMatchIn(it.readText()) }
                .map { it.name }
        assertEquals(emptyList<String>(), found)
    }

    private companion object {
        val TOO_NEW = Regex("""Local(Date|Time)\.ofInstant\(|Local(Date|DateTime)\.EPOCH""")
    }
}
