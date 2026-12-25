package dev.clavent.siteapi

import dev.clavent.apivault.PublicAddresses
import dev.clavent.apivault.ServiceDefinitions
import java.net.InetAddress
import java.net.URI
import java.util.Locale

/**
 * ADR-0102 §4: what a site recipe may ever touch. Every rule here is enforced in code by the fetcher,
 * the probe and the recipe validation; none of them is a prompt instruction.
 */
object SiteBoundary {
    private const val HTTPS_DEFAULT_PORT = 443
    private const val LITTLE_TEXT_CHARS = 1_500
    private const val TOKEN_MIN_CHARS = 20

    /** Exact (normalised) names: short words that would match too much as substrings. */
    private val SECRET_EXACT = setOf("sig", "sid", "key", "auth", "pwd", "pass", "otp")

    /** Substrings of normalised names (lower case, no '-' or '_'). */
    private val SECRET_PARTS = listOf("token", "secret", "password", "passwd", "signature", "session", "apikey", "authorization", "cookie", "jwt", "hmac")

    /** Identity and login sites: never read, whatever is wanted (ADR-0102 §4). */
    private val IDENTITY_HOSTS = listOf("turkiye.gov.tr", "edevlet.gov.tr", "nvi.gov.tr", "sgk.gov.tr")

    private val WALL_MARKERS =
        listOf(
            "captcha",
            "attention required",
            "access denied",
            "verify you are human",
            "verify that you are human",
            "just a moment",
            "erişim reddedildi",
            "erisim reddedildi",
            "insan doğrulaması",
            "insan dogrulamasi",
            "insan olduğunuzu",
            "insan oldugunuzu",
            "robot olmadığınızı",
            "robot olmadiginizi",
        )

    /**
     * Hosts of banks, wallets, payment firms and exchanges. The names come from Hardline.FINANCIAL (policy); its general
     * words (finans, borsa, yatırım, trade, crypto) are left out on purpose: public price pages carry them, and a read
     * here has no login and can move no money. The Hardline list itself is untouched and still guards every app.
     */
    private val FINANCIAL_HOST =
        Regex(
            "bank|wallet|cüzdan|cuzdan|payment|ödeme|odeme|binance|papara|enpara|ininal|paypal|revolut|paycell|bkmexpress|" +
                "garanti|ziraat|isbank|işbank|iscep|işcep|yapikredi|yapı ?kredi|ykb|akbank|vakıf|vakif|halkbank|qnb|" +
                "denizbank|kuveyt|albaraka|şekerbank|sekerbank|odeabank|fibabanka|hsbc|ingbank|bbva|n26|monzo|" +
                "(?<![a-z])teb(?![a-z])",
            RegexOption.IGNORE_CASE,
        )

    private val LOGIN_TITLE = listOf("giriş yap", "giris yap", "oturum aç", "oturum ac", "üye girişi", "uye girisi", "log in", "login", "sign in")
    private val HIDDEN_TEXT = Regex("<(script|style|noscript|svg)\\b[\\s\\S]*?</\\1>|<[^>]*>", RegexOption.IGNORE_CASE)
    private val LOGIN_FORM = Regex("type\\s*=\\s*[\"']password[\"']", RegexOption.IGNORE_CASE)
    private val BLOCKED_STATUS = setOf(401, 403, 407, 429)

    /** Null when [url] may be a page the probe loads; otherwise the plain reason. */
    fun checkPageUrl(url: String): String? = checkUrl(url, query = false)

    /** Null when [url] may be fetched for a recipe; checks the query as well. */
    fun checkRequestUrl(url: String): String? = checkUrl(url, query = true)

    private fun checkUrl(
        url: String,
        query: Boolean,
    ): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return "the address is not valid"
        if (uri.scheme?.lowercase(Locale.ROOT) != "https") return "only https addresses are allowed"
        if (uri.userInfo != null) return "addresses with user information are refused"
        if (uri.port != -1 && uri.port != HTTPS_DEFAULT_PORT) return "only the default https port is allowed"
        val host = uri.host?.lowercase(Locale.ROOT) ?: return "the address has no host"
        if (ServiceDefinitions.isIpLiteralHost(host) || host == "localhost" || host.endsWith(".localhost")) {
            return "addresses with an IP literal or localhost are refused"
        }
        if (isIdentityOrBank(host)) return "banks and identity sites are never read"
        if (query) return queryReason(uri.rawQuery)
        return null
    }

    private fun queryReason(rawQuery: String?): String? {
        if (rawQuery.isNullOrEmpty()) return null
        for (pair in rawQuery.split('&')) {
            val name = pair.substringBefore('=')
            val value = pair.substringAfter('=', "")
            if (isSecretName(name)) return "an address holding a secret-looking parameter is not saved"
            if (looksLikeToken(value)) return "an address holding a token-like value is not saved"
        }
        return null
    }

    /** Banks (the financial word list) and identity sites, judged on the host name. */
    fun isIdentityOrBank(host: String): Boolean {
        val h = host.lowercase(Locale.ROOT)
        return FINANCIAL_HOST.containsMatchIn(h) || IDENTITY_HOSTS.any { h == it || h.endsWith(".$it") } ||
            h.contains("edevlet")
    }

    /** Names that carry credentials or sessions, in any case and with or without '-' or '_'. */
    fun isSecretName(name: String): Boolean {
        val normalized = name.lowercase(Locale.ROOT).replace("-", "").replace("_", "")
        return normalized in SECRET_EXACT || SECRET_PARTS.any { normalized.contains(it) }
    }

    /** A long run of letters and digits with both kinds present: the shape of keys, tokens and signatures. */
    fun looksLikeToken(value: String): Boolean {
        if (value.length < TOKEN_MIN_CHARS) return false
        if (!value.all { it.isLetterOrDigit() || it == '_' || it == '-' }) return false
        return value.any { it.isDigit() } && value.any { it.isLetter() }
    }

    /**
     * Why a loaded page is a wall rather than data: a login form, a captcha or bot check, or an HTTP status
     * that says so. Null when the page may be read. Nothing is done to get past a wall. A page full of public text that
     * also carries a login box or a captcha for its contact form is not a wall: only the visible text is judged.
     */
    fun wallReason(
        status: Int?,
        html: String,
        title: String,
    ): String? {
        if (status != null && status in BLOCKED_STATUS) return "the site asks for a login or blocks automated reading (HTTP $status)"
        val titleLower = title.lowercase(Locale.ROOT)
        val visible = HIDDEN_TEXT.replace(html, " ").replace(Regex("\\s+"), " ").trim()
        val littleText = visible.length < LITTLE_TEXT_CHARS
        if (LOGIN_FORM.containsMatchIn(html) && (littleText || LOGIN_TITLE.any { titleLower.contains(it) })) return "the page is a login form"
        if (WALL_MARKERS.any { titleLower.contains(it) }) return "the page is a captcha or bot check"
        val bodyLower = visible.lowercase(Locale.ROOT)
        return if (littleText && WALL_MARKERS.any { bodyLower.contains(it) }) "the page is a captcha or bot check" else null
    }

    /** Public unicast only: the resolved addresses of a host must all pass [PublicAddresses]. */
    fun allPublic(addresses: List<InetAddress>): Boolean = addresses.isNotEmpty() && addresses.all { PublicAddresses.isPublic(it) }
}

/** `robots.txt` rules for one host (RFC 9309 subset): longest match wins, Allow beats Disallow on a tie. */
class SiteRobotsRules internal constructor(
    private val rules: List<Rule>,
    /** The pause the site asks for between two calls; 0 when it asks for none. */
    val delayMs: Long = 0L,
) {
    internal data class Rule(val allow: Boolean, val pattern: String, val regex: Regex)

    fun allowed(path: String): Boolean {
        var best: Rule? = null
        for (rule in rules) {
            if (!rule.regex.containsMatchIn(path)) continue
            val current = best
            val longer = current == null || rule.pattern.length > current.pattern.length
            val tie = current != null && rule.pattern.length == current.pattern.length && rule.allow
            if (longer || tie) best = rule
        }
        return best?.allow ?: true
    }
}

object SiteRobots {
    const val AGENT_TOKEN = "claventsiteapi"

    /** Rules for this agent: its own group when there is one, else the wildcard group, else everything is allowed. */
    private class Group(val agents: MutableList<String>, val rules: MutableList<Pair<Boolean, String>>, var delayMs: Long = 0L)

    private const val MAX_DELAY_SECONDS = 60.0
    private const val MS = 1000

    fun parse(text: String): SiteRobotsRules {
        val groups = mutableListOf<Group>()
        var open: Group? = null
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val key = line.substringBefore(':', "").trim().lowercase(Locale.ROOT)
            val value = line.substringAfter(':', "").trim()
            when (key) {
                // Consecutive user-agent lines share one group; one after a rule opens a new group.
                "user-agent" -> {
                    val current = open
                    if (current == null || current.rules.isNotEmpty() || current.delayMs > 0) {
                        open = Group(mutableListOf(value.lowercase(Locale.ROOT)), mutableListOf()).also { groups += it }
                    } else {
                        current.agents += value.lowercase(Locale.ROOT)
                    }
                }
                "allow", "disallow" -> {
                    // An empty value means "nothing" in robots.txt, so it adds no rule.
                    if (value.isNotEmpty()) open?.rules?.add((key == "allow") to value)
                }
                "crawl-delay" -> value.toDoubleOrNull()?.takeIf { it > 0 }?.let { open?.delayMs = (it.coerceAtMost(MAX_DELAY_SECONDS) * MS).toLong() }
            }
        }
        val mine = groups.firstOrNull { g -> g.agents.any { it == AGENT_TOKEN } }
        val wildcard = groups.firstOrNull { g -> g.agents.any { it == "*" } }
        val group = mine ?: wildcard
        return SiteRobotsRules(group?.rules.orEmpty().map { (allow, p) -> SiteRobotsRules.Rule(allow, p, compile(p)) }, group?.delayMs ?: 0L)
    }

    private fun compile(pattern: String): Regex {
        val anchored = pattern.endsWith("$")
        val body = if (anchored) pattern.dropLast(1) else pattern
        val escaped = body.split('*').joinToString(".*") { Regex.escape(it) }
        return Regex(if (anchored) "^$escaped$" else "^$escaped")
    }
}
