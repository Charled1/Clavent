package dev.clavent.backup

import android.app.Application
import dev.clavent.futures.SqliteFuturesStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Everything the app keeps under `filesDir` is either in the backup or named in [BackupCatalog.LEFT_OUT] with the reason.
 * The list comes from the sources, so a new store cannot be forgotten: before this test, mini apps, tasks and what the
 * agent had learned were missing from every backup without a word.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BackupCoverageTest {
    @get:Rule val temp = TemporaryFolder()

    private val sources =
        File("..").listFiles { f -> File(f, "src/main/java").isDirectory }.orEmpty()
            .flatMap { module -> File(module, "src/main/java").walkTopDown().filter { it.extension == "kt" } }
            .filterNot { it.path.replace('\\', '/').contains("/clavent/backup/") }

    private val texts = sources.associate { it.nameWithoutExtension to it.readText() }

    /** Stores that are handed `filesDir` itself, with the files they make there. */
    private val stores =
        mapOf(
            "ReadRecovery" to listOf("read-recovery"),
            "TaskStore" to listOf("tasks.json"),
            "TemplateStore" to listOf("templates.json"),
            "TaskQueue" to listOf("task-queue.json"),
            "RemoteMcpStore" to listOf("remote-mcp.json"),
            "SubagentTemplateStore" to listOf("dsh-home/android/subagent-templates.json"),
            "SkillLibraryStore" to listOf("skill-library.json"),
            "GameFiles" to listOf("oyun"),
            "CrewStore" to listOf("dsh-home/android/crew.json"),
            "SkillShelf" to emptyList(),
            "SkillDrafts" to emptyList(),
            "SkillCatalog" to emptyList(),
            "SkillListTool" to emptyList(),
            "PiperVoice" to emptyList(),
        )

    private fun constant(
        file: String,
        name: String,
    ): String {
        val owner = name.substringBeforeLast('.', "").substringAfterLast('.').ifEmpty { file }
        val value = Regex("""const val ${name.substringAfterLast('.')}\s*=\s*"([^"]+)"""")
        return checkNotNull(value.find(texts.getValue(owner))) { "$name in $file" }.groupValues[1]
    }

    private fun kept(): Set<String> {
        val literal = Regex("""[fF]ilesDir\s*,\s*"([^"$]+?)/?["$]""")
        val named = Regex("""File\((?:\w+\.)*[fF]ilesDir\s*,\s*((?:[\w]+\.)*[A-Z][A-Z_]+)\)""")
        val store = Regex("""\b(?!File\()([A-Z]\w+)\((?:\w+\.)?filesDir[,)]""")
        return texts.flatMap { (file, text) ->
            literal.findAll(text).map { it.groupValues[1] } +
                named.findAll(text).map { constant(file, it.groupValues[1]) } +
                store.findAll(text).flatMap { hit -> checkNotNull(stores[hit.groupValues[1]]) { "${hit.groupValues[1]} in $file: which files does it keep?" } }
        }.toSet()
    }

    private fun under(
        path: String,
        roots: Collection<String>,
    ) = roots.any { path == it || path.startsWith("$it/") || it.startsWith("$path/") }

    @Test fun `everything the app keeps is in the backup or left out for a reason`() {
        val kept = kept()
        assertTrue(kept.toString(), kept.size > 30 && "home" in kept && "tasks.json" in kept && "self-adb" in kept)
        assertEquals(emptyList<String>(), kept.filterNot { under(it, BackupCatalog.DEFAULT_FILE_ROOTS) || under(it, BackupCatalog.LEFT_OUT.keys) }.sorted())
    }

    @Test fun `nothing is both in and out, and every reason is said`() {
        assertEquals(emptyList<String>(), BackupCatalog.LEFT_OUT.keys.filter { out -> BackupCatalog.DEFAULT_FILE_ROOTS.any { it == out || out.startsWith("$it/") } })
        assertTrue(BackupCatalog.LEFT_OUT.values.all { it.length > 10 })
        assertTrue(BackupCatalog.LEFT_OUT.keys.containsAll(BackupCatalog.EXCLUDED_FILE_ROOTS))
    }

    /** What this phone's key sealed is useless elsewhere; the readable copy goes instead. */
    @Test fun `sealed files stay out and their readable copies go in`() {
        for ((sealed, copy) in mapOf("goals/goals.sealed" to "goals/plan.json", "proactive/mind.sealed" to "proactive/mind.json", "opportunity/corner.sealed" to "opportunity/corner.json")) {
            assertTrue(sealed, sealed in BackupCatalog.LEFT_OUT)
            assertTrue(copy, copy in BackupCatalog.DEFAULT_FILE_ROOTS)
        }
    }

    @Test fun `the engine's token file and half-written files are not collected`() {
        val dir = temp.root
        for (name in listOf("lessons.json", "lessons.json.tmp", "app-layer.patch.yml")) File(dir, "dsh-home/android/$name").apply { parentFile.mkdirs() }.writeText("x")
        File(dir, "apps/a.tmp").apply { parentFile.mkdirs() }.writeText("x")
        File(dir, "home/mine.tmp").apply { parentFile.mkdirs() }.writeText("the user's own")
        assertEquals(listOf("files/home/mine.tmp", "files/dsh-home/android/lessons.json"), BackupCollector.collectSelectedFiles(dir).map { it.second })
    }

    /**
     * The engine keeps the pictures and files of a chat beside the chats, and the test above cannot see that: it reads our
     * sources only. The move of 23 December brought the chats without them, and every chat with a picture stopped answering.
     */
    @Test fun `the pictures and files of the chats go with the chats`() {
        val dir = temp.root
        for (name in listOf("objects/ab/abc", "files/cd/cde/note.txt", "tmp/half")) {
            File(dir, "dsh-home/attachments/v1/$name").apply { parentFile.mkdirs() }.writeText("x")
        }
        assertEquals(
            listOf("files/dsh-home/attachments/v1/files/cd/cde/note.txt", "files/dsh-home/attachments/v1/objects/ab/abc"),
            BackupCollector.collectSelectedFiles(dir).map { it.second },
        )
    }

    /** A fresh install has its version only in the journal beside the file; asking the file refused every backup there. */
    @Test fun `the versions are the ones the app declares, whatever lies on the disk`() {
        val context = RuntimeEnvironment.getApplication()
        for (name in BackupCatalog.KNOWN_DATABASES) {
            val db = context.getDatabasePath(name).apply { parentFile?.mkdirs() }
            db.writeBytes("SQLite format 3".toByteArray() + ByteArray(100))
            assertEquals(0, BackupArchive.sqliteUserVersion(db))
        }
        assertEquals(BackupCatalog.SCHEMA_VERSIONS, DeviceBackup.catalog().currentSchemaVersions)
        assertEquals(SqliteFuturesStore.DB_VERSION, BackupCatalog.SCHEMA_VERSIONS["futures.db"])
    }
}
