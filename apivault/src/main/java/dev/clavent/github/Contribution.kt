package dev.clavent.github

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.IOException
import java.net.URLEncoder

/** One change in one file: [find] stands there exactly once and becomes [put]; an empty [find] makes a new file. */
data class Edit(
    val path: String,
    val find: String,
    val put: String,
)

data class Proposal(
    val title: String,
    val why: String,
    val edits: List<Edit>,
    /** Open work with similar words the agent looked at and says is something else. */
    val notSameAs: Set<Int> = emptySet(),
)

/** Why a proposal goes nowhere, for the agent. */
class Refused(message: String) : Exception(message)

/** What every proposal has to pass before the user is asked at all. */
object ContributionGates {
    const val MAX_FILES = 12
    const val MAX_LINES = 400

    /** The version, the signature, the release and the permission gate are the owner's own work. */
    private val UNTOUCHED =
        listOf(
            Regex("""^\.github/"""), Regex("""^\.git"""), Regex("""^policy/"""), Regex("""^mcp/src/main/java/dev/clavent/policy/"""),
            Regex("""^app/build\.gradle\.kts$"""), Regex("""^gradle/"""), Regex("""^gradlew"""), Regex("""^(settings|build)\.gradle\.kts$"""), Regex("""gradle\.properties$"""),
            Regex("""/update/"""), Regex("""(?i)(keystore|\.jks|\.p12|\.pem|signing)"""), Regex("""AndroidManifest\.xml$"""), Regex("""^(LICENSE|SECURITY|CHANGELOG)"""),
            Regex("""/github/Contribution"""), Regex("""^scripts/.*(release|sign|publish)"""),
        )
    private val TEXT = Regex("""\.(kt|kts|xml|md|mjs|js|json|sh|py|blood|rs|toml|txt|yml|html|css)$""")
    private val PERSONAL =
        listOf(
            "an e-mail address" to Regex("""[\w.+-]+@[\w-]+\.[a-z]{2,}""", RegexOption.IGNORE_CASE),
            "a phone number" to Regex("""(?<![\w.])\+?\d(?:[ ()-]?\d){9,13}(?![\w.])"""),
            "an account number" to Regex("""\b[A-Z]{2}\d{2}(?: ?[A-Z0-9]{4}){3,7}\b"""),
            "a key or token" to Regex("""\b(?:sk-|ghp_|gho_|ghu_|github_pat_|xox[abp]-|AIza|AKIA|eyJ[\w-]{10,}\.)[\w-]{8,}|-----BEGIN"""),
            "a path of this phone" to Regex("""/(?:storage/emulated|sdcard|data/(?:user|data))/[\w.]+/"""),
        )

    /** Null when it may go to the user; else what stands in the way. */
    fun check(
        p: Proposal,
        holdsSecret: (String) -> Boolean = { false },
    ): String? {
        if (p.title.isBlank() || p.why.isBlank()) return "say in the title and in why what was wrong and what changes"
        if (p.edits.isEmpty()) return "there is no change in it"
        if (p.edits.map { it.path }.distinct().size > MAX_FILES || p.edits.sumOf { it.find.lines().size + it.put.lines().size } > MAX_LINES) {
            return "too large for one proposal: at most $MAX_FILES files and $MAX_LINES lines; one fix at a time"
        }
        for (e in p.edits) {
            if (e.path.startsWith("/") || ".." in e.path.split('/') || '\\' in e.path) return "${e.path} is no path inside the project"
            if (UNTOUCHED.any { it.containsMatchIn(e.path) }) return "${e.path} is the owner's own: version, signature, release and permission files are never changed this way"
            if (!TEXT.containsMatchIn(e.path)) return "${e.path} is not a text file; pictures, screenshots, records and archives never go along"
        }
        val said = listOf(p.title, p.why) + p.edits.flatMap { listOf(it.put, it.path) }
        for (text in said) {
            PERSONAL.firstOrNull { it.second.containsMatchIn(text) }?.let { return "it holds ${it.first}; everything in it becomes public, so take that out" }
            if (holdsSecret(text)) return "it holds a key or password kept on this phone; take that out"
        }
        return null
    }
}

/** One call to GitHub's API: method, path under api.github.com, body. */
fun interface RepoHttp {
    fun send(
        method: String,
        path: String,
        body: JsonElement?,
        bearer: String,
    ): GithubReply
}

/** What the user sees before anything leaves the phone; [send] takes exactly this. */
class Prepared internal constructor(
    val proposal: Proposal,
    val login: String,
    internal val base: String,
    internal val branch: String,
    internal val files: Map<String, String>,
) {
    /** Every line that would become public. */
    val lines: String =
        proposal.edits.joinToString("\n\n") { e ->
            e.path + "\n" + (if (e.find.isEmpty()) emptyList() else e.find.lines().map { "- $it" }).plus(e.put.lines().map { "+ $it" }).joinToString("\n")
        }
}

data class Sent(
    val number: Int,
    val url: String,
)

enum class Checks { NONE, RUNNING, GREEN, RED }

/**
 * Clavent'e katkı: a fix the agent made goes to the project as a pull request from the user's own GitHub account and own
 * copy, and the owner's agent takes the same way. It never merges, approves or closes anything; that is the owner's.
 */
class Contributions(
    private val repo: String,
    private val http: RepoHttp,
    private val token: suspend () -> Pair<String, String>?,
    private val pause: suspend (Long) -> Unit,
    private val holdsSecret: (String) -> Boolean = { false },
) {
    /** Looks at everything a person would look at first; changes nothing anywhere. */
    suspend fun prepare(p: Proposal): Prepared {
        ContributionGates.check(p, holdsSecret)?.let { throw Refused(it) }
        val (key, login) = signedIn()
        val open = search("repo:$repo is:pr is:open author:$login", key)
        open.firstOrNull()?.let { throw Refused("one request per person at a time: #${it.first} is still open") }
        val words = p.title.split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length > 3 }.take(SEARCH_WORDS)
        val similar = if (words.isEmpty()) emptyList() else search("repo:$repo is:open ${words.joinToString(" OR ")}", key)
        val unseen = similar.filter { it.first !in p.notSameAs }.take(SHOWN)
        if (unseen.isNotEmpty()) {
            throw Refused("look at similar open work first, and name what is something else in not_same_as: " + unseen.joinToString("; ") { "#${it.first} ${it.second}" })
        }
        val main = get("/repos/$repo", key).text("default_branch") ?: throw Refused("the project could not be read")
        val base = get("/repos/$repo/git/ref/heads/$main", key).obj("object")?.text("sha") ?: throw Refused("the project could not be read")
        val files = linkedMapOf<String, String>()
        for (e in p.edits) files[e.path] = applied(e, files[e.path] ?: raw(e.path, base, key))
        val branch = "katki/" + p.title.lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }.joinToString("").replace(Regex("-+"), "-").trim('-').take(BRANCH) + "-" + base.take(7)
        return Prepared(p, login, base, branch, files)
    }

    private fun applied(
        e: Edit,
        now: String?,
    ): String {
        if (e.find.isEmpty()) return if (now == null) e.put else throw Refused("${e.path} exists; give the text it replaces")
        if (now == null) throw Refused("${e.path} is not in the project")
        if (now.split(e.find).size != 2) throw Refused("the text to replace must stand exactly once in ${e.path}")
        return now.replace(e.find, e.put)
    }

    /** Only after the user's yes to [ready]. */
    suspend fun send(ready: Prepared): Sent {
        val (key, login) = signedIn()
        if (login != ready.login) throw Refused("another account signed in meanwhile")
        val mine = if (login.equals(repo.substringBefore('/'), ignoreCase = true)) repo else copy(login, key)
        val tree =
            buildJsonObject {
                put("base_tree", get("/repos/$repo/git/commits/${ready.base}", key).obj("tree")?.text("sha"))
                putJsonArray("tree") {
                    ready.files.forEach { (path, text) ->
                        addJsonObject {
                            put("path", path)
                            put("mode", "100644")
                            put("type", "blob")
                            put("content", text)
                        }
                    }
                }
            }
        val treeSha = post("/repos/$mine/git/trees", tree, key).text("sha")
        val commit =
            buildJsonObject {
                put("message", ready.proposal.title)
                put("tree", treeSha)
                putJsonArray("parents") { add(JsonPrimitive(ready.base)) }
            }
        val sha = post("/repos/$mine/git/commits", commit, key).text("sha")
        post(
            "/repos/$mine/git/refs",
            buildJsonObject {
                put("ref", "refs/heads/${ready.branch}")
                put("sha", sha)
            },
            key,
        )
        val main = get("/repos/$repo", key).text("default_branch")
        val pr =
            post(
                "/repos/$repo/pulls",
                buildJsonObject {
                    put("title", ready.proposal.title)
                    put("body", ready.proposal.why)
                    put("head", "$login:${ready.branch}")
                    put("base", main)
                    put("draft", true)
                    put("maintainer_can_modify", true)
                },
                key,
            )
        val number = (pr["number"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: throw Refused("GitHub gave no number; look there whether it arrived")
        return Sent(number, "https://github.com/$repo/pull/$number")
    }

    /** How the project's own tests see it: nobody calls it ready before they are green. */
    suspend fun checks(number: Int): Checks {
        val (key, _) = signedIn()
        val head = get("/repos/$repo/pulls/$number", key).obj("head")?.text("sha") ?: throw Refused("#$number is not there")
        val runs = get("/repos/$repo/commits/$head/check-runs", key)["check_runs"] as? JsonArray ?: return Checks.NONE
        val said = runs.map { (it as JsonObject).text("status") to it.text("conclusion") }
        return when {
            said.isEmpty() -> Checks.NONE
            said.any { it.first == "completed" && it.second !in setOf("success", "skipped", "neutral") } -> Checks.RED
            said.any { it.first != "completed" } -> Checks.RUNNING
            else -> Checks.GREEN
        }
    }

    /** The user's own copy of the project; made when there is none, and checked to be a copy of this one. */
    private suspend fun copy(
        login: String,
        key: String,
    ): String {
        val made = post("/repos/$repo/forks", buildJsonObject { put("default_branch_only", true) }, key).text("full_name") ?: throw Refused("the copy could not be made")
        repeat(TRIES) {
            val said = http.send("GET", "/repos/$made", null, key)
            if (said.status == OK) {
                val o = parse(said)
                val parent = o.obj("parent")?.text("full_name") ?: o.obj("source")?.text("full_name")
                if (!parent.equals(repo, ignoreCase = true) || !made.startsWith("$login/", ignoreCase = true)) throw Refused("$made is no copy of the project")
                return made
            }
            pause(WAIT_MS)
        }
        throw Refused("GitHub is still making the copy; try again later")
    }

    private suspend fun signedIn() = token() ?: throw Refused("the user is not signed in to GitHub: Settings, Connections, GitHub")

    private fun search(
        q: String,
        key: String,
    ): List<Pair<Int, String>> =
        (get("/search/issues?per_page=20&q=" + URLEncoder.encode(q, "UTF-8"), key)["items"] as? JsonArray).orEmpty().mapNotNull {
            val o = it as? JsonObject ?: return@mapNotNull null
            ((o["number"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: return@mapNotNull null) to o.text("title").orEmpty().take(TITLE)
        }

    private fun raw(
        path: String,
        base: String,
        key: String,
    ): String? {
        val said = http.send("GET", "/repos/$repo/contents/" + path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") } + "?ref=$base", null, key)
        if (said.status == MISSING) return null
        val text = parse(checked(said)).text("content") ?: throw Refused("$path could not be read")
        return String(java.util.Base64.getMimeDecoder().decode(text))
    }

    private fun get(
        path: String,
        key: String,
    ) = parse(checked(http.send("GET", path, null, key)))

    private fun post(
        path: String,
        body: JsonElement,
        key: String,
    ) = parse(checked(http.send("POST", path, body, key)))

    private fun checked(r: GithubReply): GithubReply {
        if (r.status in OK..ACCEPTED) return r
        val why = runCatching { parse(r).text("message") }.getOrNull().orEmpty().take(TITLE)
        throw if (r.status == FORBIDDEN || r.status == MISSING) Refused("GitHub does not let this sign-in do that ($why)") else IOException("github ${r.status} $why")
    }

    private fun parse(r: GithubReply): JsonObject = Json.parseToJsonElement(r.body) as? JsonObject ?: throw IOException("github answered in another form")

    private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.obj(name: String) = this[name] as? JsonObject

    private companion object {
        const val OK = 200
        const val ACCEPTED = 202
        const val FORBIDDEN = 403
        const val MISSING = 404
        const val TRIES = 10
        const val WAIT_MS = 3_000L
        const val SEARCH_WORDS = 5
        const val SHOWN = 5
        const val TITLE = 120
        const val BRANCH = 40
    }
}
