package dev.clavent.engine

import dev.clavent.mcp.Effect
import dev.clavent.policy.DshApprovals
import dev.clavent.policy.Hardline
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/** The shell part runs where the terminal is built for this machine (native/terminal, cargo build --release). */
class WorkbenchTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var files: File
    private lateinit var home: File
    private lateinit var terminal: HiddenTerminal

    @Before fun place() {
        Hardline.ownPackage = "dev.clavent"
        files = folder.newFolder("files")
        home = File(files, "home").apply { File(this, "workspace").mkdirs() }
        terminal = HiddenTerminal(File("../native/terminal/target/release/clavent-terminal"), home)
    }

    @After fun end() = terminal.close()

    private fun bench(vararg allowed: String) = Workbench(terminal, home, DshApprovals.forTask(allowed.toSet(), {}, "$files/dsh-home", "$files/engine")::answer, WriteGuard { _, _, run -> run() })

    private fun Workbench.ask(
        name: String,
        vararg args: Pair<String, Any>,
    ) = runBlocking {
        val json =
            args.associate { (k, v) ->
                k to
                    if (v is Number) {
                        JsonPrimitive(v)
                    } else if (v is Boolean) {
                        JsonPrimitive(v)
                    } else {
                        JsonPrimitive("$v")
                    }
            }
        call("auto_t", name, JsonObject(json))
    }

    @Test fun filesAreWrittenChangedAndFound() {
        val b = bench("write", "edit", "read", "glob", "grep")
        assertEquals(Effect.CHANGED, b.ask("write", "path" to "workspace/a/b.txt", "content" to "bir\niki\niki").effect)
        assertTrue("2 times" in b.ask("edit", "path" to "workspace/a/b.txt", "old" to "iki", "new" to "üç").text)
        assertEquals(Effect.CHANGED, b.ask("edit", "path" to "workspace/a/b.txt", "old" to "iki\niki", "new" to "üç").effect)
        assertTrue("2\tüç" in b.ask("read", "path" to "workspace/a/b.txt").text)
        assertTrue("b.txt" in b.ask("glob", "pattern" to "**/*.txt").text)
        assertTrue("b.txt:2: üç" in b.ask("grep", "pattern" to "^ü", "glob" to "*.txt").text)
    }

    @Test fun whatWasNotApprovedAndWhatIsPrivateStaysClosed() {
        assertEquals(Effect.NEEDS_USER, bench("read").ask("write", "path" to "workspace/x", "content" to "a").effect)
        assertEquals(Effect.NEEDS_USER, bench().ask("bash", "command" to "ls").effect)
        val b = bench("read", "write", "bash", "grep")
        File(files, "apps").mkdirs()
        File(files, "tasks.json").writeText("[]")
        assertFalse(b.ask("read", "path" to "../tasks.json").effect == Effect.NO_CHANGE)
        assertFalse(b.ask("write", "path" to "$files/apps/x", "content" to "a").effect == Effect.CHANGED)
        assertEquals(Effect.NEEDS_USER, b.ask("bash", "command" to "cat $files/tasks.json").effect)
    }

    @Test fun symbolicLinkCannotLeaveHome() {
        val b = bench("read")
        File(files, "tasks.json").writeText("[]")
        try {
            Files.createSymbolicLink(File(home, "yol").toPath(), files.toPath())
        } catch (e: java.nio.file.FileSystemException) {
            if (File.separatorChar != '\\') throw e
            org.junit.Assume.assumeNoException("Windows requires symbolic link privileges", e)
        }
        assertFalse(b.ask("read", "path" to "yol/tasks.json").effect == Effect.NO_CHANGE)
    }

    @Test fun commandsRunGoOnAndStop() {
        assumeTrue(terminal.available)
        val b = bench("bash")
        val said = b.ask("bash", "command" to "printf 'a\\tb'; pwd").text
        assertTrue(said, "exit code 0" in said && "a\tb" in said && "/home/workspace" in said)
        assertEquals(Effect.UNKNOWN, b.ask("bash", "command" to "exit 4").effect)
        val waiting = b.ask("bash", "command" to "read x; echo got \$x; sleep 30", "wait_ms" to 50).text
        val number = Regex("process (\\d+)").find(waiting)!!.groupValues[1].toInt()
        val told = b.ask("bash", "process" to number, "input" to "evet\n").text
        assertTrue(told, "got evet" in told)
        assertTrue("exit code" in b.ask("bash", "process" to number, "stop" to true).text)
        assertEquals(Effect.FAILED, b.ask("bash", "process" to number).effect)
    }

    @Test fun oneSlowCommandHoldsUpNoOtherAndALostTerminalStartsAgain() =
        runBlocking {
            assumeTrue(terminal.available)
            val slow = async { terminal.run("sleep 1; echo a", "", 3_000) }
            val from = System.nanoTime()
            assertEquals("b\n", terminal.run("echo b", "", 3_000).text)
            assertTrue(System.nanoTime() - from < 800_000_000)
            assertEquals("a\n", slow.await().text)
            terminal.close()
            assertEquals("c\n", terminal.run("echo c", "", 3_000).text)
        }
}
