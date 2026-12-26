package dev.clavent.ui.chat

import dev.clavent.R

/**
 * A shell command as what it is for, not as "a command": the most telling program in the line decides, so the `ls` before
 * an `ffmpeg` is not what is told. Deleting is always told. A line nobody knows stays "a command".
 */
internal object CommandVoice {
    /** From the most telling to the least. */
    private enum class Kind(val voice: Voice) {
        DELETE(Voice(R.string.say_cmd_delete_now, R.string.say_cmd_delete_did)),
        MEDIA(Voice(R.string.say_cmd_media_now, R.string.say_cmd_media_did)),
        INSTALL(Voice(R.string.say_cmd_install_now, R.string.say_cmd_install_did)),
        NET(Voice(R.string.say_api_now, R.string.say_api_did)),
        PROGRAM(Voice(R.string.say_cmd_program_now, R.string.say_cmd_program_did)),
        TIDY(Voice(R.string.say_tidy_now, R.string.say_tidy_did)),
        APPS(Voice(R.string.say_apps_now, R.string.say_apps_did)),
        STATE(Voice(R.string.say_state_now, R.string.say_state_did)),
        LOOK(Voice(R.string.say_files_now, R.string.say_files_did)),
        WAIT(Voice(R.string.say_cmd_wait_now, R.string.say_cmd_wait_did)),
    }

    private val programs =
        mapOf(
            Kind.DELETE to "rm rmdir unlink shred",
            Kind.MEDIA to "ffmpeg magick convert sox",
            Kind.NET to "curl wget yt-dlp aria2c",
            Kind.PROGRAM to "python python3 node deno ruby perl php java",
            Kind.TIDY to "cp mv mkdir ln tar zip unzip gzip gunzip 7z touch chmod",
            Kind.APPS to "pm",
            Kind.STATE to "getprop dumpsys df free top ps uptime date uname id env",
            Kind.LOOK to "ls cat head tail find grep rg awk sed stat du wc file ffprobe which command sort jq tree diff md5sum sha256sum",
            Kind.WAIT to "sleep wait",
        ).flatMap { (kind, names) -> names.split(' ').map { it to kind } }.toMap()

    private val installers = setOf("pip", "pip3", "npm", "pnpm", "yarn", "apt", "apt-get", "apk", "pkg", "cargo", "gem")

    /** Programs that only start another one. */
    private val wrappers = setOf("sudo", "su", "nohup", "time", "exec", "env", "timeout", "nice", "then", "do", "else", "if", "while", "!", "xargs")
    private val quoted = Regex("""'[^']*'|"[^"]*"""")
    private val parts = Regex("""&&|\|\||[;|&\n(){}]""")
    private val setting = Regex("""[A-Za-z_]\w*=\S*""")
    private val duration = Regex("""\d+[smh]?""")

    fun of(command: String): Voice {
        // What stands between quotes is text the command works on, not a program.
        val kinds = command.replace(quoted, "_").split(parts).mapNotNull(::kind)
        val kind = kinds.minOrNull() ?: return Voice(R.string.say_shell_now, R.string.say_shell_did)
        val site = if (kind == Kind.NET) StepText.site(command) else null
        return if (site != null) Voice(R.string.say_page_of_now, R.string.say_page_of_did, site) else kind.voice
    }

    private fun kind(part: String): Kind? {
        val words =
            part.trim().split(' ', '\t').filter { it.isNotEmpty() }
                .dropWhile { it in wrappers || it.startsWith("-") || setting.matches(it) || duration.matches(it) }
        val name = words.firstOrNull()?.substringAfterLast('/') ?: return null
        return if (name in installers) Kind.INSTALL.takeIf { words.any { it == "install" || it == "add" || it == "i" } } else programs[name]
    }
}
