package dev.clavent.policy

import dev.clavent.engine.ApprovalRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** ADR-0117: scripts, interpreters and input loops run from every shell; the fixed command list stays. */
class ShellScriptsTest {
    private val driving =
        listOf(
            "sh /sdcard/Download/bot/runbot.sh --user --tap=611,2091",
            "node /sdcard/Download/bot/bot.js",
            "./a.sh",
            "while true; do input tap 1 2; sleep 1; done",
            "input tap 1 2; input tap 3 4",
            "sleep 60 && input text abc",
            "nohup input tap 1 2 &",
            "echo 'input tap 1 2' > /sdcard/a.sh",
            "echo aW5wdXQgdGFwIDEgMg== | base64 -d | sh",
            "sh <<E\ninput tap 1 2\nE",
        )

    @Before fun setOwnPackage() {
        Hardline.ownPackage = "dev.clavent"
    }

    @Test fun `scripts and input loops are not refused`() =
        listOf(false, true).forEach { sandbox ->
            driving.forEach { assertNull(it, Hardline.blockedShell(it, allowVariables = sandbox)) }
        }

    @Test fun `the engine's own shells take them as well`() {
        val approvals =
            DshApprovals(
                approvals =
                    object : Approvals {
                        override suspend fun request(
                            tool: String,
                            title: String,
                            detail: String,
                        ) = true
                    },
                audit = {},
                taskAllow = { null },
                strings = { _, _ -> "" },
                dshHome = "/data/user/0/app/files/dsh-home",
                engineRoot = "/data/user/0/app/files/engine",
            )
        for (tool in listOf("bash", "adb_shell")) {
            val request = ApprovalRequest("s", tool, null, JsonObject(mapOf("command" to JsonPrimitive(driving[3]))))
            assertTrue(tool, runBlocking { approvals.answer(request) }.allowed)
        }
    }

    @Test fun `commands on the fixed list are still refused, also behind a comment or a redirection`() =
        listOf(false, true).forEach { sandbox ->
            listOf(
                "reboot",
                "sh -c 'reboot'",
                "while true; do\nreboot; done",
                "pm uninstall com.example",
                "ls # it's\nreboot",
                ">/sdcard/x reboot",
                "2>/sdcard/x reboot",
                "reb\\\noot",
            ).forEach { assertNotNull(it, Hardline.blockedShell(it, allowVariables = sandbox)) }
        }

    @Test fun `long scripts are read without running out of stack`() {
        val long = "cat > a.txt <<'E'\n" + "\"line \\\\ x\" ".repeat(20_000) + "\nE"
        assertNull(Hardline.blockedShell(long, allowVariables = true))
    }
}
