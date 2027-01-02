package dev.clavent.github

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** A made-up GitHub answers here; no request leaves the machine. */
class ContributionTest {
    private val repo = "sahip/deneme"

    private inner class Hub(
        val login: String = "katkici",
        val openByMe: String = "",
        val similar: String = "",
        val checks: String = "",
    ) : RepoHttp {
        val asked = mutableListOf<String>()
        val bodies = mutableListOf<String>()
        var forkTries = 0

        override fun send(
            method: String,
            path: String,
            body: JsonElement?,
            bearer: String,
        ): GithubReply {
            asked += "$method ${path.substringBefore('?')}"
            body?.let { bodies += it.toString() }
            val text =
                when {
                    path.startsWith("/search/issues") -> """{"items":[${if ("author" in path) openByMe else similar}]}"""
                    method == "GET" && path == "/repos/$repo" -> """{"default_branch":"main"}"""
                    path.startsWith("/repos/$repo/git/ref/") -> """{"object":{"sha":"abcdef1234567"}}"""
                    path.startsWith("/repos/$repo/contents/yeni.kt") -> return GithubReply(404, "{}")
                    path.startsWith("/repos/$repo/contents/") -> """{"content":"${Base64.getEncoder().encodeToString("bir\niki\nüç\n".toByteArray())}"}"""
                    path.startsWith("/repos/$repo/git/commits/") -> """{"tree":{"sha":"t0"}}"""
                    path == "/repos/$repo/forks" -> """{"full_name":"$login/deneme"}"""
                    path == "/repos/$login/deneme" -> if (forkTries++ < 2) return GithubReply(404, "{}") else """{"parent":{"full_name":"$repo"}}"""
                    path.endsWith("/pulls") -> """{"number":7}"""
                    path.endsWith("/pulls/7") -> """{"head":{"sha":"h"}}"""
                    path.endsWith("/check-runs") -> """{"check_runs":[$checks]}"""
                    else -> """{"sha":"s1"}"""
                }
            return GithubReply(if (method == "POST") 201 else 200, text)
        }

        fun desk() = Contributions(repo, this, { "jeton" to login }, {}, { "gizli-parola" in it })
    }

    private fun fix(
        path: String = "app/Liste.kt",
        put: String = "iki buçuk",
        title: String = "Empty list crash",
        notSame: Set<Int> = emptySet(),
    ) = Proposal(title, "The list crashed when empty.", listOf(Edit(path, "iki", put)), notSame)

    private fun refusal(
        hub: Hub,
        p: Proposal,
    ): String? =
        runBlocking {
            try {
                hub.desk().prepare(p)
                null
            } catch (e: Refused) {
                e.message
            }
        }

    @Test fun `each gate refuses, before GitHub hears of it`() {
        val hub = Hub()
        for (path in listOf(
            "app/build.gradle.kts", ".github/workflows/ci.yml", "policy/src/main/java/dev/clavent/policy/PolicyEngine.kt", "gradle/libs.versions.toml",
            "mcp/src/main/java/dev/clavent/policy/TaskCalls.kt", "app/src/main/java/dev/clavent/update/UpdateLogic.kt", "app/release.keystore",
            "app/src/main/AndroidManifest.xml", "../x.kt", "/etc/x.kt", "docs/ekran.png", "kayit.db",
        )) assertNotNull(path, refusal(hub, fix(path)))
        for (put in listOf("ali@ornek.com", "+90 555 000 00 00", "TR00 0000 0000 0000 0000 0000 00", "ghp_" + "a".repeat(20), "/storage/emulated/0/Belgeler/a", "gizli-parola")) {
            assertNotNull(put, refusal(hub, fix(put = put)))
        }
        assertNotNull(refusal(hub, fix(put = "x\n".repeat(500))))
        assertEquals(emptyList<String>(), hub.asked)
        assertNull(refusal(hub, fix(put = "val a = 2026 // satır 12")))
    }

    @Test fun `one request per person, and similar work is looked at first`() {
        assertTrue(refusal(Hub(openByMe = """{"number":3,"title":"x"}"""), fix())!!.contains("#3"))
        val busy = Hub(similar = """{"number":5,"title":"List crash"}""")
        assertTrue(refusal(busy, fix())!!.contains("#5 List crash"))
        assertNull(refusal(busy, fix(notSame = setOf(5))))
        assertTrue(busy.asked.none { it.startsWith("POST") })
    }

    @Test fun `the text it replaces stands exactly once`() {
        assertNotNull(refusal(Hub(), fix().copy(edits = listOf(Edit("app/Liste.kt", "i", "x")))))
        assertNotNull(refusal(Hub(), fix().copy(edits = listOf(Edit("app/Liste.kt", "", "x")))))
        assertNull(refusal(Hub(), fix().copy(edits = listOf(Edit("yeni.kt", "", "x")))))
    }

    @Test fun `it goes from the user's own copy as a draft, the owner's from the project itself`() =
        runBlocking {
            val hub = Hub()
            val desk = hub.desk()
            val ready = desk.prepare(fix())
            assertEquals("app/Liste.kt\n- iki\n+ iki buçuk", ready.lines)
            assertEquals(Sent(7, "https://github.com/$repo/pull/7"), desk.send(ready))
            val writes = hub.asked.filter { it.startsWith("POST") }
            assertEquals(
                listOf("/repos/$repo/forks", "/repos/katkici/deneme/git/trees", "/repos/katkici/deneme/git/commits", "/repos/katkici/deneme/git/refs", "/repos/$repo/pulls"),
                writes.map { it.removePrefix("POST ") },
            )
            assertTrue(hub.bodies.last().contains(""""draft":true""") && hub.bodies.last().contains("katkici:katki/empty-list-crash-abcdef1"))
            val own = Hub(login = "sahip")
            own.desk().let { it.send(it.prepare(fix())) }
            assertTrue(own.asked.none { it.endsWith("/forks") || "merge" in it })
        }

    @Test fun `green only when every test is`() =
        runBlocking {
            fun run(
                s: String,
                c: String?,
            ) = """{"status":"$s","conclusion":${c?.let { "\"$it\"" }}}"""
            assertEquals(Checks.NONE, Hub().desk().checks(7))
            assertEquals(Checks.RUNNING, Hub(checks = run("completed", "success") + "," + run("queued", null)).desk().checks(7))
            assertEquals(Checks.RED, Hub(checks = run("completed", "failure") + "," + run("queued", null)).desk().checks(7))
            assertEquals(Checks.GREEN, Hub(checks = run("completed", "success")).desk().checks(7))
        }

    @Test fun `without the user's yes nothing is sent`() =
        runBlocking {
            val hub = Hub()
            val words =
                object : ContributionWords {
                    override fun title(p: Prepared) = p.proposal.title

                    override fun detail(p: Prepared) = p.lines
                }
            var shown = ""
            val no =
                object : ToolContext {
                    override suspend fun requestApproval(
                        title: String,
                        detail: String,
                    ): Boolean {
                        shown = detail
                        return false
                    }
                }
            val args = Json.parseToJsonElement("""{"title":"Empty list crash","why":"w","edits":[{"path":"app/Liste.kt","find":"iki","put":"iki buçuk"}]}""").jsonObject
            val said = contributionTools(hub.desk(), words).first().execute(args, no)
            assertEquals(Effect.NEEDS_USER, said.effect)
            assertTrue(shown.contains("+ iki buçuk"))
            assertTrue(hub.asked.none { it.startsWith("POST") })
        }
}
