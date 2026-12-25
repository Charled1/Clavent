package dev.clavent.ui.settings

import android.content.Context
import dev.clavent.ui.ScreenshotTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Open-source licences (About > Licences): parsing/grouping, the bundled list, and the drift guard. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class LicensesLogicTest {
    @Test fun `entries group by licence in sorted order`() {
        val json =
            """
            {"licenses":[
              {"name":"Zeta","version":"1.0","license":"MIT","url":"https://example.com/z","coordinate":"npm:zeta"},
              {"name":"alpha","version":"2.0","license":"Apache-2.0","url":"https://example.com/a"},
              {"name":"Beta","version":"3.0","license":"MIT","url":"https://example.com/b"}
            ]}
            """.trimIndent()
        val groups = groupLicenses(parseLicenses(json))
        assertEquals(listOf("Apache-2.0", "MIT"), groups.map { it.license })
        assertEquals(listOf("alpha"), groups[0].entries.map { it.name })
        assertEquals(listOf("Beta", "Zeta"), groups[1].entries.map { it.name })
    }

    @Test fun `malformed entries and invalid json are skipped`() {
        val json =
            """
            {"licenses":[
              {"name":"","version":"1.0","license":"MIT","url":"https://example.com/x"},
              {"name":"NoUrl","version":"1.0","license":"MIT","url":""},
              {"name":"NoLicence","version":"1.0","license":"","url":"https://example.com/y"},
              {"name":"Kept","version":"1.0","license":"MIT","url":"https://example.com/k"}
            ]}
            """.trimIndent()
        assertEquals(listOf("Kept"), parseLicenses(json).map { it.name })
        assertEquals(emptyList<LicenseEntry>(), parseLicenses("not json"))
        assertEquals(emptyList<LicenseEntry>(), parseLicenses("{}"))
    }

    @Test fun `the bundled licences file is complete and well formed`() {
        val entries = bundledLicences()
        assertTrue("licences.json must not be empty", entries.isNotEmpty())
        entries.forEach { entry ->
            assertTrue("blank name in $entry", entry.name.isNotBlank())
            assertTrue("blank version in $entry", entry.version.isNotBlank())
            assertTrue("blank licence in $entry", entry.license.isNotBlank())
            assertTrue("url must be https in $entry", entry.url.startsWith("https://"))
        }
        val coordinates = entries.map { it.coordinate }.toSet()
        listOf(
            "libs/sherpa-onnx-1.13.8-static.aar",
            "npm:@deepseek-ai/dsh@0.3.0-rc.2",
            "npm:lightweight-charts@4.2.0",
            "native:libnode.so (Node 24.22.1)",
        ).forEach { assertTrue("missing bundled entry $it", it in coordinates) }
    }

    /**
     * The bundled engine's npm tree: every package that ships in engine.zip is listed (name, version,
     * licence), the exact dsh pin from engine/package.json is present, and the packages the build
     * prunes (pnpm, the pi-ai provider SDKs) are absent.
     */
    @Test fun `the bundled licences list covers the shipped engine npm tree`() {
        val entries = bundledLicences()
        val coordinates = entries.map { it.coordinate }.toSet()
        val engineJson = File("../engine/package.json").readText()
        val dshPin =
            Regex(""""@deepseek-ai/dsh"\s*:\s*"([^"]+)"""").find(engineJson)?.groupValues?.get(1)
                ?: error("no @deepseek-ai/dsh pin in engine/package.json")
        assertTrue(
            "dsh $dshPin missing from licences.json",
            "npm:@deepseek-ai/dsh@$dshPin" in coordinates,
        )
        assertTrue(
            "llm-service-lite missing from licences.json",
            coordinates.any { it.startsWith("npm:@snnh/dsh-llm-service-lite@") },
        )
        val npmEntries = entries.filter { it.coordinate.startsWith("npm:") }
        assertTrue(
            "expected the full shipped npm tree (>= 450 entries), got ${npmEntries.size}",
            npmEntries.size >= 450,
        )
        listOf("npm:pnpm@", "npm:@earendil-works/pi-ai@", "npm:openai@").forEach { pruned ->
            assertTrue(
                "pruned package $pruned must not be listed as shipped",
                coordinates.none { it.startsWith(pruned) },
            )
        }
    }

    /**
     * Kept on purpose (build-file scan): the drift guard compares the Gradle build graph with the
     * bundled licences asset; there is no runtime behaviour to exercise instead.
     */
    @Test fun `every shipped coordinate in the app build has a licences entry at the same version`() {
        val entries = bundledLicences().associateBy { it.coordinate }
        val missingOrStale =
            shippedCoordinates()
                .filter { (coordinate, version) ->
                    val entry = entries[coordinate]
                    entry == null || entry.version != version
                }.map { (coordinate, version) ->
                    "$coordinate ($version) -> ${entries[coordinate]?.version ?: "missing"}"
                }
        assertTrue("licences.json drift:\n" + missingOrStale.joinToString("\n"), missingOrStale.isEmpty())
    }

    /**
     * The bundled list as the page reads it: through the app's asset pipeline (not the source tree),
     * so a missing or malformed packaged asset fails here exactly as it would on the phone.
     */
    private fun bundledLicences(): List<LicenseEntry> {
        val context: Context = RuntimeEnvironment.getApplication()
        val json = context.assets.open("licenses.json").bufferedReader().use { it.readText() }
        return parseLicenses(json)
    }

    /**
     * The coordinates the app ships: `implementation(...)` lines of every module's build file
     * (the app plus its sibling library modules, whose direct dependencies reach the APK too),
     * resolved via the catalog.
     */
    private fun shippedCoordinates(): Map<String, String> {
        val (versions, libraries) = parseCatalog()
        val bomVersion =
            libraries["androidx-compose-bom"]?.let { versions[it.versionRef.orEmpty()] }
                ?: error("no compose BOM version in the catalog")
        val out = LinkedHashMap<String, String>()
        moduleBuildFiles().flatMap { it.readLines() }.forEach { line ->
            addShippedLine(line, versions, libraries, bomVersion, out)
        }
        return out
    }

    /** The app's own build file plus every sibling module's, in the worktree root. */
    private fun moduleBuildFiles(): List<File> =
        listOf(File("build.gradle.kts")) +
            File("..")
                .listFiles()
                .orEmpty()
                .filter { it.isDirectory && File(it, "build.gradle.kts").exists() }
                .map { File(it, "build.gradle.kts") }

    /** One build-file line -> its shipped coordinate, when it declares an external dependency. */
    private fun addShippedLine(
        line: String,
        versions: Map<String, String>,
        libraries: Map<String, CatalogLibrary>,
        bomVersion: String,
        out: MutableMap<String, String>,
    ) {
        if (!line.contains("implementation(") || line.contains("project(")) return
        val catalogMatch = Regex("""libs\.([a-z0-9_.]+)""").find(line)
        val inlineMatch = Regex("""implementation\("([^"]+)""").find(line)
        val fileMatch = Regex("""files\("([^"]+)""").find(line)
        if (catalogMatch != null) {
            val alias = catalogMatch.groupValues[1].replace('.', '-')
            val library = libraries[alias] ?: error("unknown catalog alias $alias")
            val version = library.versionRef?.let { versions[it] } ?: bomVersion
            out["${library.group}:${library.name}"] = version
        } else if (inlineMatch != null) {
            val parts = inlineMatch.groupValues[1].substringBefore('@').split(':')
            out["${parts[0]}:${parts[1]}"] = parts[2]
        } else if (fileMatch != null) {
            val path = fileMatch.groupValues[1]
            val version =
                Regex("""-(\d+\.\d+\.\d+)-""").find(path)?.groupValues?.get(1)
                    ?: error("no version in $path")
            // Modules reference the same vendored file differently ("libs/..." from :app,
            // "../app/libs/..." from :voice); the licences entry uses the :app spelling.
            val coordinate =
                if (path.contains("libs/")) path.substring(path.indexOf("libs/")) else path
            out[coordinate] = version
        }
    }

    private data class CatalogLibrary(
        val group: String,
        val name: String,
        val versionRef: String?,
    )

    private fun parseCatalog(): Pair<Map<String, String>, Map<String, CatalogLibrary>> {
        val text = File("../gradle/libs.versions.toml").readText()
        val versionsBlock = text.substringAfter("[versions]").substringBefore("[libraries]")
        val versions =
            Regex("""(?m)^([A-Za-z0-9]+)\s*=\s*"([^"]+)"""").findAll(versionsBlock)
                .associate { it.groupValues[1] to it.groupValues[2] }
        val librariesBlock = text.substringAfter("[libraries]").substringBefore("[plugins]")
        val libraries =
            Regex(
                """(?m)^([a-z0-9-]+)\s*=\s*\{\s*group\s*=\s*"([^"]+)",\s*name\s*=\s*"([^"]+)"""" +
                    """(?:,\s*version\.ref\s*=\s*"([^"]+)")?""",
            ).findAll(librariesBlock).associate { match ->
                match.groupValues[1] to
                    CatalogLibrary(
                        match.groupValues[2],
                        match.groupValues[3],
                        match.groupValues[4].ifEmpty { null },
                    )
            }
        return versions to libraries
    }
}
