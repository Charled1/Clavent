package dev.clavent.policy

import java.util.Locale

/**
 * Rules fixed in code (ADR-0002). Nothing in proot, config or a prompt can relax these.
 * The keyword lists are heuristics; extend them here, never at runtime.
 *
 * Patterns must compile on both the JVM (unit tests) and Android's ICU engine: no inline Unicode-class flag,
 * and word boundaries are written as letter lookarounds because \b treats "ö" differently on the two.
 */
object Hardline {
    private const val L = "[\\p{L}\\p{N}]"

    private fun words(alternatives: String) = Regex("(?<!$L)(?:$alternatives)(?!$L)", RegexOption.IGNORE_CASE)

    private val FINANCIAL =
        Regex(
            "bank|banka|wallet|cüzdan|cuzdan|payment|ödeme|odeme|borsa|binance|crypto|kripto|finans|yatırım|yatirim|" +
                "trade|papara|enpara|ininal|paypal|revolut|paycell|bkmexpress|" +
                // Banks whose names/packages carry none of the words above. Short names only in safe forms ("ing" ⊂ "messaging").
                "garanti|ziraat|isbank|işbank|iscep|işcep|yapikredi|yapı ?kredi|ykb|akbank|vakıf|vakif|halkbank|qnb|" +
                "finansbank|denizbank|kuveyt|albaraka|şekerbank|sekerbank|odeabank|fibabanka|hsbc|ingbank|bbva|n26|monzo|" +
                "(?<!$L)teb(?!$L)",
            RegexOption.IGNORE_CASE,
        )

    /** Words on a control that make tapping it an action towards other people or money. */
    private val OUTWARD =
        words(
            "send|gönder$L*|gonder$L*|paylaş$L*|share|post|yayınla$L*|tweet|reply|yanıtla$L*|" +
                "pay|öde$L*|satın al$L*|buy|purchase|order|sipariş$L*|sil|delete$L*|remove|kaldır$L*|" +
                // Not "ara": in Turkish it is both "search" and "call".
                "onayla$L*|confirm|transfer|call|sesli arama|görüntülü arama",
        )

    private val SEARCH_FIELD = Regex("search|ara|arama|bul|find|query", RegexOption.IGNORE_CASE)

    /** Shell commands (as the shell user via Shizuku) that never run, approval or not. */
    private val PROGRAM_BLOCKED = setOf("reboot", "shutdown", "recovery", "fastboot", "wipe", "mkfs", "locksettings", "dd")
    private val PACKAGE_BLOCKED = setOf("uninstall", "clear", "disable", "disable-user", "suspend")

    /** Beginnings of the secure settings that hold the lock screen and the accessibility services. */
    private val GUARDED_SETTINGS = listOf("enabled_accessibility", "lockscreen", "accessibility_enabled")

    /** Bare roots `rm` never touches; deleting a specific user file under /sdcard stays possible (it asks anyway). */
    private val ROOT_WORDS = listOf("sdcard", "storage", "data", "system", "vendor", "proc", "sys")

    /** Prefix areas rm refuses entirely; /data is exempt through the scratch dir. */
    private val SYSTEM_AREAS = listOf("system", "vendor", "proc", "sys", "data")

    /**
     * Checked as parsed words, not as raw text: a raw-text denylist missed `/system/bin/reboot`,
     * `cmd package uninstall` and `S=…; settings put secure $S` (PLAN §14). The single-pass
     * tokenizer (ADR-0057) honours quotes, escapes and operators the way the shell does, so the
     * rules see the words the shell will actually run. Command substitution (`$(…)`, backticks)
     * is refused in both modes; wrapper programs (`env`, `nohup`, `timeout`, `xargs`, busybox
     * applets, assignment prefixes) resolve to the real program, and `sh/bash/su -c` inner
     * commands are re-tokenized and checked unchanged.
     */
    fun blockedShell(
        command: String,
        allowVariables: Boolean = false,
    ): String? {
        // Fail-closed: without the injected own applicationId the own-package rule below could not
        // tell this app from any other package, so nothing runs until startup has set it.
        if (ownPackage.isNullOrBlank()) return "matches hardline rule: own package is not configured"
        // The engine shell runs in the app sandbox and its own floor resolves variables; $? and $HOME are ordinary there
        // (report 2026-12-05). The Shizuku shell keeps the strict rule: there a variable could hide a privileged command.
        if (!allowVariables && '$' in command) return "shell variables and substitutions are not allowed; write literal commands"
        // argv and the adb service string end at NUL, so `reboot\u0000 --help` would run `reboot` while the word
        // checks see `reboot\u0000`: control characters (newline and tab aside) are refused outright.
        if (command.any(::isHiddenControl)) return "matches hardline rule: control characters in a command"
        // F1 (security review 2.0): the engine process carries provider keys and MCP tokens in its environment,
        // and a read-only-looking command (`echo $DSH_ANDROID_KEY_…`, `jq -n env`, `node -e …process.env…`) would
        // print them without any approval card. Reading a secret env value, dumping the environment and reading
        // /proc/<pid>/{environ,cmdline,mem} are refused outright here — no approval mode lifts them.
        secretRefusal(command)?.let { return it }
        val segments = tokenizeShell(command) ?: return "matches hardline rule: command substitution is not allowed"
        for (segment in segments) blockedWords(segment)?.let { return it }
        // Once more without comments and redirections: `ls # it's⏎reboot` and `>x reboot` hid their program.
        return tokenizeShell(ShellText.plain(command)).orEmpty().firstNotNullOfOrNull { blockedWords(it) }
    }

    private fun isHiddenControl(c: Char): Boolean = c.isISOControl() && c != '\n' && c != '\t'

    /** Re-tokenizes a nested `sh -c` command with the same rules (substitution refused too). */
    private fun blockedShellInner(
        text: String,
        depth: Int,
    ): String? {
        if (depth > MAX_SHELL_DEPTH) return "matches hardline rule: nested shells too deep"
        val segments = tokenizeShell(text) ?: return "matches hardline rule: command substitution is not allowed"
        for (segment in segments) blockedWords(segment, depth)?.let { return it }
        return null
    }

    /** One command's words → the rule it violates, or null. */
    private fun blockedWords(
        words: List<String>,
        depth: Int = 0,
    ): String? {
        if (words.isEmpty()) return null
        // The keep-alive code calls ShizukuShell directly, never through this policy.
        val own = ownPackage?.takeIf { it.isNotBlank() }
        if (words.any { (own != null && it.contains(own)) || it.contains(LEGACY_OWN_PACKAGE) }) {
            return "matches hardline rule: the app's own package"
        }

        // F3 (security review 2.0): an assignment holding a blocked command word (`A=rm`, `A=reboot`) is refused
        // even before the variable is used — after expansion the program-position checks below can no longer see
        // the literal word. Leading assignment prefixes are scanned up front (the `sh -c` branch returns early).
        blockedAssignment(words.subList(0, skipAssignments(words, 0)))?.let { return it }

        // Resolve the effective program: skip assignment prefixes and wrapper programs
        // (env/nohup/exec/command/timeout/xargs/busybox/toybox) so `env FOO=1 reboot`,
        // `timeout 5 reboot` or `busybox reboot` are judged as the reboot they run.
        var index = 0
        while (true) {
            index = skipAssignments(words, index)
            if (index >= words.size) {
                // An assignment-only segment never runs anything, but a blocked value is still refused (F3).
                blockedAssignment(words)?.let { return it }
                return null
            }
            when (programName(words, index)) {
                // `env` without a following program dumps the whole environment (F1).
                "env" -> index = skipEnv(words, index + 1) ?: return "matches hardline rule: env dumps the environment"
                "nohup", "command" -> index = skipOptions(words, index + 1, emptySet())
                "exec" -> index = skipOptions(words, index + 1, setOf("-a"))
                "busybox", "toybox" -> index++
                "timeout" -> index = skipTimeout(words, index + 1) ?: return null
                "xargs" -> index = skipXargs(words, index + 1) ?: return null
                "sh", "bash", "su" -> {
                    val line = words.subList(index, words.size)
                    val su = programName(words, index) == "su"
                    val behindSu = if (su) ShellText.suCommand(line) else null
                    // A bare `-c` counts anywhere on the line; combined options (`-ec`) only where options stand.
                    val inner = setOfNotNull(if (su) null else ShellText.shellCommand(line), ShellText.afterBareC(line))
                    if (behindSu == null && inner.isEmpty()) break
                    blockedAssignment(words.subList(0, index))?.let { return it }
                    behindSu?.let { blockedWords(it, depth + 1) }?.let { return it }
                    // The inner command arrives as one quoted word; re-tokenize and check it too.
                    return inner.firstNotNullOfOrNull { blockedShellInner(it, depth + 1) }
                }
                else -> break
            }
        }

        val effective = words.subList(index, words.size)
        val program = programName(words, index)
        // Assignments hidden behind wrappers (`env A=rm …`) sit before the effective program (F3).
        blockedAssignment(words.subList(0, index))?.let { return it }
        if (program in EXPORT_LIKE) blockedAssignment(effective.drop(1))?.let { return it }
        // F3: a variable in command position runs whatever the variable holds, which the word checks cannot see
        // (`A=rm; $A -rf …`). Only a $HOME/${HOME}/$TMPDIR-prefixed path is judged literally (by its basename).
        val programWord = words[index]
        if ('$' in programWord && !isHomeProgram(programWord)) {
            return "matches hardline rule: variable in command position ($programWord)"
        }
        // F1: environment dumps and variable-driven code loading never run, in any approval mode.
        when (program) {
            "printenv" -> return "matches hardline rule: printenv dumps the environment"
            "set" -> if (effective.size == 1) return "matches hardline rule: bare set dumps shell variables"
            "export" ->
                if (effective.size == 1 || "-p" in effective) {
                    return "matches hardline rule: export dumps the environment"
                }
            "declare", "typeset", "local" ->
                if (dumpsNamedVars(effective.drop(1))) {
                    return "matches hardline rule: declare/typeset dumps shell variables"
                }
            "jq" ->
                if (effective.drop(1).any { isJqEnvArg(it) }) {
                    return "matches hardline rule: jq env dumps the environment"
                }
            "eval" ->
                if (effective.drop(1).any { '$' in it }) {
                    return "matches hardline rule: eval of a variable expansion"
                }
            "source", "." ->
                if (effective.drop(1).any { '$' in it && !isHomeProgram(it) }) {
                    return "matches hardline rule: sourcing a variable path"
                }
        }
        if (program in PROGRAM_BLOCKED) return "matches hardline rule: $program"
        when (program) {
            "rm" ->
                effective.drop(1).filter { !it.startsWith("-") }.forEach { t ->
                    // Globs and variables are not literal targets: the shell would expand them
                    // past the root/system checks below, so refuse them outright (ADR-0057).
                    if (t.any { it == '*' || it == '?' || it == '[' }) {
                        return "matches hardline rule: rm refuses glob patterns ($t)"
                    }
                    if ('$' in t) return "matches hardline rule: rm refuses variable targets ($t)"
                    val bare = t.removePrefix("./").trimEnd('/')
                    val scratch = bare.startsWith("/data/local/tmp") || bare.startsWith("data/local/tmp")
                    val root = bare == "" || ROOT_WORDS.any { bare == it || bare == "/$it" }
                    val systemArea = !scratch && SYSTEM_AREAS.any { bare.startsWith("/$it/") || bare.startsWith("$it/") }
                    if (root || ".." in bare || systemArea) return "matches hardline rule: rm refuses roots, .. and system areas ($t)"
                }
            // pm uninstall X and cmd package uninstall X are the same operation through two doors.
            "pm", "cmd" -> {
                val op =
                    when {
                        program == "pm" -> effective.getOrNull(1)
                        effective.getOrNull(1) == "package" -> effective.getOrNull(2)
                        else -> null
                    }
                if (op in PACKAGE_BLOCKED) return "matches hardline rule: package $op"
            }
            "am" -> if (effective.any { it == "MASTER_CLEAR" }) return "matches hardline rule: factory reset"
            "svc" ->
                if (effective.getOrNull(1) == "power" && effective.getOrNull(2) in listOf("shutdown", "reboot")) {
                    return "matches hardline rule: svc power"
                }
        }
        return blockedSetting(program, effective)
    }

    /**
     * `settings put secure` on the lock screen or accessibility keys, also as `cmd settings`. Android takes
     * `--user N` at any place and reads the verb and the table in any case, so neither may move or hide the key.
     */
    private fun blockedSetting(
        program: String,
        effective: List<String>,
    ): String? {
        val args =
            when {
                program == "settings" -> effective.drop(1)
                program == "cmd" && effective.getOrNull(1) == "settings" -> effective.drop(2)
                else -> emptyList()
            }
        val plain = args.filterIndexed { i, word -> word != "--user" && args.getOrNull(i - 1) != "--user" }
        val putsSecure = plain.take(2).map { it.lowercase(Locale.ROOT) } == listOf("put", "secure")
        val guarded = plain.getOrNull(2)?.let { key -> GUARDED_SETTINGS.any { key.startsWith(it) } } ?: false
        return "matches hardline rule: settings put secure accessibility/lock".takeIf { putsSecure && guarded }
    }

    /**
     * F1 raw-text floor, judged on the command as written (before any expansion): secret env names in any form
     * (`$DSH_ANDROID_KEY_…`, `${DSH_MCP_…_AUTHORIZATION}`, the bare name, indirect `${!NAME}`), `process.env`
     * reads other than a benign property (`process.env.HOME`), and `/proc/<pid>/{environ,cmdline,mem}`.
     */
    private fun secretRefusal(command: String): String? {
        val bare =
            SECRET_NAME_TEXT.find(command)?.value?.let { "matches hardline rule: secret environment variable ($it)" }
        val expansion =
            EXPANSION_NAME.findAll(command).firstOrNull { isSecretEnvName(it.groupValues[1]) }
                ?.groupValues?.get(1)?.let { "matches hardline rule: secret environment variable ($it)" }
        val indirect =
            INDIRECT_NAME.findAll(command).firstOrNull { isSecretEnvName(it.groupValues[1]) }
                ?.let { "matches hardline rule: indirect expansion of a secret environment variable" }
        val proc =
            "matches hardline rule: process environment files under /proc are off limits"
                .takeIf { PROC_SECRET_TEXT.containsMatchIn(command) }
        return bare ?: expansion ?: indirect ?: processEnvRefusal(command) ?: proc
    }

    /** Any `process.env` read that is not a benign property access (`process.env.HOME` and friends) (F1). */
    private fun processEnvRefusal(command: String): String? {
        for (m in PROCESS_ENV.findAll(command)) {
            val rest = command.substring(m.range.last + 1)
            val name = rest.removePrefix(".").takeWhile { it.isLetterOrDigit() || it == '_' }
            if (!(rest.startsWith(".") && name in BENIGN_ENV_NAMES)) {
                return "matches hardline rule: reading the process environment is refused"
            }
        }
        return null
    }

    private fun isSecretEnvName(name: String): Boolean = SECRET_ENV_NAME_FULL.matches(name)

    /** An assignment word whose value's first word (by basename) is a blocked program (`A=rm`, `A=/bin/reboot`). */
    private fun blockedAssignment(words: List<String>): String? {
        for (w in words) {
            if (!ASSIGNMENT.containsMatchIn(w)) continue
            val value = w.substringAfter('=').substringBefore(' ').trim()
            val head = value.removePrefix("./").substringAfterLast('/')
            if (head in BLOCKED_ASSIGNMENT_PROGRAMS) {
                return "matches hardline rule: assignment holds a blocked command ($head)"
            }
        }
        return null
    }

    /** `$HOME/…`, `${HOME}/…`, `$TMPDIR/…` (and the bare `$HOME`): judged by basename like a literal path. */
    private fun isHomeProgram(word: String): Boolean = HOME_PROGRAM.matches(word) && word.count { it == '$' } == 1

    /** `declare -x`/`typeset -p` with no assignment dumps named variables (F1). */
    private fun dumpsNamedVars(args: List<String>): Boolean {
        val dumps =
            args.filter { it.startsWith("-") }.any { f -> f.length > 1 && f.drop(1).any { it == 'x' || it == 'p' } }
        val hasAssignment = args.any { ASSIGNMENT.containsMatchIn(it) }
        return dumps && !hasAssignment
    }

    /** A jq filter reading the environment object (`env`, `env.HOME`, `$ENV`) (F1). */
    private fun isJqEnvArg(arg: String): Boolean =
        arg == "env" || arg.startsWith("env.") || arg.startsWith("env[") || arg.contains("\$ENV") ||
            arg.contains("\${ENV}")

    private fun programName(
        words: List<String>,
        index: Int,
    ): String = words[index].removePrefix("/").substringAfterLast('/')

    private val ASSIGNMENT = Regex("^[A-Za-z_][A-Za-z0-9_]*=")
    private val DURATION = Regex("^\\d+(\\.\\d+)?[smhd]?$")
    private const val MAX_SHELL_DEPTH = 8

    /** Programs an assignment may not hold (F3): the outright-blocked shell programs plus `rm`. */
    private val BLOCKED_ASSIGNMENT_PROGRAMS = PROGRAM_BLOCKED + "rm"

    /** Programs whose arguments are assignments (`export A=rm`, `local A=reboot`). */
    private val EXPORT_LIKE = setOf("export", "local", "declare", "typeset", "readonly")

    /** Bare secret env names as written words (F1): provider keys and MCP authorization headers. */
    private val SECRET_NAME_TEXT =
        Regex(
            "(?<!$L)(?:DSH_ANDROID_KEY[A-Za-z0-9_]*|DSH_MCP_[A-Za-z0-9_]*_AUTHORIZATION)(?!$L)",
            RegexOption.IGNORE_CASE,
        )

    /** `$NAME` / `${NAME…}` expansions; group 1 is the variable name. */
    private val EXPANSION_NAME = Regex("""[$][{]?([A-Za-z_][A-Za-z0-9_]*)""")

    /** Indirect expansions `${!NAME…}`; group 1 is the referenced name. */
    private val INDIRECT_NAME = Regex("""[$][{]!([A-Za-z_][A-Za-z0-9_]*)""")

    /** A whole env var name that is secret (F1): provider keys and authorization headers. */
    private val SECRET_ENV_NAME_FULL = Regex("DSH_ANDROID_KEY.*|.*_AUTHORIZATION")

    private val PROCESS_ENV = Regex("process\\.env")

    /** /proc/<pid>/…/{environ,cmdline,mem} and /proc/self/… forms (F1). */
    private val PROC_SECRET_TEXT = Regex("/proc/[^\\s;|&]*/(?:environ|cmdline|mem)(?!$L)")

    private val HOME_PROGRAM = Regex("""^[$][{]?(HOME|TMPDIR)[}]?(/.*)?$""")

    /** The only `process.env` properties a shell command may read (F1): ordinary, non-secret settings. */
    private val BENIGN_ENV_NAMES =
        setOf("HOME", "PATH", "TMPDIR", "USER", "LOGNAME", "SHELL", "PWD", "LANG", "LANGUAGE", "LC_ALL", "TZ", "TERM")

    private fun skipAssignments(
        words: List<String>,
        from: Int,
    ): Int {
        var index = from
        while (index < words.size && ASSIGNMENT.containsMatchIn(words[index])) index++
        return index
    }

    /** `env [NAME=value | -u NAME | options] program…` → index of the program, or null. */
    private fun skipEnv(
        words: List<String>,
        from: Int,
    ): Int? {
        var index = from
        while (index < words.size) {
            val word = words[index]
            when {
                ASSIGNMENT.containsMatchIn(word) -> index++
                word == "-u" || word == "--unset" -> index += 2
                word.startsWith("-u") && word.length > 2 -> index++
                word.startsWith("-") -> index++
                else -> return index
            }
        }
        return null
    }

    /** Skips leading `-` options (and the argument of any in [argOptions]) → program index. */
    private fun skipOptions(
        words: List<String>,
        from: Int,
        argOptions: Set<String>,
    ): Int {
        var index = from
        while (index < words.size) {
            val word = words[index]
            if (word == "--") return index + 1
            if (word in argOptions) {
                index += 2
                continue
            }
            if (!word.startsWith("-")) break
            index++
        }
        return index
    }

    /** `timeout [options] DURATION program…` → program index, or null when there is none. */
    private fun skipTimeout(
        words: List<String>,
        from: Int,
    ): Int? {
        var index = skipOptions(words, from, setOf("-k", "-s", "--kill-after", "--signal"))
        // Only a duration-shaped word is the duration; anything else is the program itself.
        if (index < words.size && DURATION.matches(words[index])) index++
        return if (index < words.size) index else null
    }

    /** `xargs [options] program…` → explicit program index, or null (xargs then defaults to echo). */
    private fun skipXargs(
        words: List<String>,
        from: Int,
    ): Int? {
        val index = skipOptions(words, from, setOf("-I", "-n", "-P", "-a", "-d", "-s", "-L", "-e", "-M", "-J"))
        return if (index < words.size) index else null
    }

    /**
     * Single-pass shell tokenizer (ADR-0057): honours single/double quotes and backslash
     * escapes, splits segments on unquoted `;`, newline, `|`, `&&`, `||` and redirection /
     * subshell brackets, and returns null when command substitution (`$(…)` or a backtick
     * outside single quotes) is present — substitution executes hidden commands the word
     * list cannot see. Plain `$VAR` passes through as word text (callers decide policy).
     */
    private fun tokenizeShell(command: String): List<List<String>>? {
        val segments = mutableListOf<List<String>>()
        var words = mutableListOf<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        var escaped = false

        fun flushWord() {
            if (cur.isNotEmpty()) {
                words.add(cur.toString())
                cur.setLength(0)
            }
        }

        fun flushSegment() {
            flushWord()
            if (words.isNotEmpty()) {
                segments.add(words)
                words = mutableListOf()
            }
        }

        var i = 0
        while (i < command.length) {
            val c = command[i]
            if (escaped) {
                cur.append(c)
                escaped = false
                i++
                continue
            }
            when (quote) {
                '\'' -> if (c == '\'') quote = null else cur.append(c)
                '"' ->
                    when (c) {
                        '"' -> quote = null
                        '\\' -> escaped = true
                        '`' -> return null
                        '$' -> {
                            if (command.getOrNull(i + 1) == '(') return null
                            cur.append(c)
                        }
                        else -> cur.append(c)
                    }
                else ->
                    when (c) {
                        '\\' -> escaped = true
                        '\'', '"' -> quote = c
                        ';', '\n' -> flushSegment()
                        '|' -> {
                            flushSegment()
                            if (command.getOrNull(i + 1) == '|') i++
                        }
                        '&' -> {
                            flushSegment()
                            if (command.getOrNull(i + 1) == '&') i++
                        }
                        '>', '<', '(', ')' -> flushSegment()
                        '`' -> return null
                        '$' -> {
                            if (command.getOrNull(i + 1) == '(') return null
                            cur.append(c)
                        }
                        else -> if (c.isWhitespace()) flushWord() else cur.append(c)
                    }
            }
            i++
        }
        flushSegment()
        return segments
    }

    fun isFinancialApp(
        packageName: String?,
        label: String?,
    ): Boolean = listOfNotNull(packageName, label).any { FINANCIAL.containsMatchIn(it) }

    private val PASSWORD_MANAGER =
        Regex("bitwarden|1password|onepassword|keepass|lastpass|dashlane|proton.?pass|enpass", RegexOption.IGNORE_CASE)

    /** Browsers: what their password fields belong to is decided by whatever site is open (ADR-0042). */
    private val BROWSER =
        Regex("browser|samsung.?internet|${words("chrome|firefox|opera|brave|duckduckgo|edge|vivaldi").pattern}", RegexOption.IGNORE_CASE)

    fun isPasswordManager(
        packageName: String?,
        label: String?,
    ): Boolean = listOfNotNull(packageName, label).any { PASSWORD_MANAGER.containsMatchIn(it) }

    fun isBrowser(
        packageName: String?,
        label: String?,
    ): Boolean = listOfNotNull(packageName, label).any { BROWSER.containsMatchIn(it) }

    /**
     * Apps the password vault never stores for or fills into (ADR-0042): banking (the user's finance exemptions apply),
     * password managers and browsers.
     */
    fun isVaultBlocked(
        packageName: String?,
        label: String?,
        financeExempt: Set<String> = emptySet(),
    ): Boolean =
        (packageName !in financeExempt && isFinancialApp(packageName, label)) ||
            isPasswordManager(packageName, label) || isBrowser(packageName, label)

    /** Send markers inside a view id, in either language (".../send", "send_btn", "sendbutton", "gönder"). */
    private val SEND_VIEW_ID_MARKERS = listOf("send", "gönder", "gonder")

    fun isOutward(
        label: String?,
        viewId: String?,
    ): Boolean =
        (label != null && OUTWARD.containsMatchIn(label)) ||
            (viewId != null && SEND_VIEW_ID_MARKERS.any { viewId.contains(it, ignoreCase = true) })

    fun isSearchField(
        hint: String?,
        viewId: String?,
    ): Boolean = listOfNotNull(hint, viewId).any { SEARCH_FIELD.containsMatchIn(it) }

    /**
     * The pre-rename applicationId. Still refused after the rename: the old install stays on the
     * phone beside the renamed one and its data holds the same secrets, so commands naming it
     * remain hardline. (The renamed id is refused through [ownPackage] below.)
     */
    const val LEGACY_OWN_PACKAGE = "dev.claudephone"

    /**
     * The running app's real applicationId, build-variant suffix included (`.forge` and friends),
     * set once at startup from the app's own BuildConfig. Null until then; [blockedShell] refuses
     * every command fail-closed while it is unset.
     */
    @Volatile var ownPackage: String? = null
}
