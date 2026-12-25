package dev.clavent.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class HardlineTest {
    @Before fun setOwnPackage() {
        Hardline.ownPackage = "dev.clavent"
    }

    @Test fun `outward labels in Turkish and English`() {
        listOf("Gönder", "gönderin", "Send", "Paylaş", "Öde", "Satın al", "Sil", "Onayla", "Delete message").forEach {
            assertTrue(it, Hardline.isOutward(it, null))
        }
        assertTrue(Hardline.isOutward(null, "com.whatsapp:id/send"))
        val sendIds =
            listOf(
                "com.x:id/sendbutton",
                "com.x:id/send_btn",
                "com.x:id/send_button",
                "com.x:id/gönder",
                "com.x:id/gonder_btn",
            )
        sendIds.forEach { assertTrue(it, Hardline.isOutward(null, it)) }
    }

    @Test fun `ordinary labels are not outward`() {
        listOf("Ara", "Sohbetler", "Ayarlar", "Geri", "Ahmet", "Destroy all monsters?").forEach {
            assertFalse(it, Hardline.isOutward(it, null))
        }
    }

    @Test fun `financial apps by package or label`() {
        assertTrue(Hardline.isFinancialApp("com.akbank.android.apps.akbank_direkt", null))
        assertTrue(Hardline.isFinancialApp("com.x", "Papara"))
        assertTrue(Hardline.isFinancialApp("com.binance.dev", "Binance"))
        assertTrue(Hardline.isFinancialApp("com.garanti.cepsubesi", "Garanti BBVA Mobil"))
        assertTrue(Hardline.isFinancialApp("com.ziraat.ziraatmobil", null))
        assertTrue(Hardline.isFinancialApp("com.x", "İşCep"))
        assertFalse(Hardline.isFinancialApp("com.whatsapp", "WhatsApp"))
        assertFalse(Hardline.isFinancialApp("com.google.android.apps.messaging", "Messages"))
        assertFalse(Hardline.isFinancialApp("com.android.vending", "Google Play Store"))
    }

    /** The JVM accepts flags Android's ICU regex engine rejects at runtime; unit tests alone would not notice. */
    @Test fun `no Android-incompatible regex flags in app sources`() {
        val bad = Regex("""\(\?[a-zA-Z]*[Uu][a-zA-Z]*\)""")
        val offenders =
            File("src/main/java").walkTopDown()
                .filter { it.extension == "kt" }
                .filter { bad.containsMatchIn(it.readText()) }
                .map { it.name }
                .toList()
        assertTrue("Inline (?U)/(?u) flags crash on Android: $offenders", offenders.isEmpty())
    }

    @Test fun `blocked android shell commands`() {
        listOf(
            "reboot", "svc power shutdown", "rm -rf /sdcard", "rm -rf /data/", "pm uninstall com.whatsapp", "pm clear com.x",
            "settings put secure enabled_accessibility_services x", "locksettings clear", "am force-stop dev.clavent",
        )
            .forEach { assertTrue(it, Hardline.blockedShell(it) != null) }
        listOf(
            "settings get global airplane_mode_on",
            "dumpsys battery",
            "pm list packages",
            "input keyevent 26",
            "rm /sdcard/Download/a.tmp",
        )
            .forEach { assertTrue(it, Hardline.blockedShell(it) == null) }
    }

    /** The classic bypasses of a raw-text denylist (PLAN §14): all must be caught on the parsed words. */
    @Test fun `shell policy survives the classic bypasses`() {
        listOf(
            // path-prefixed program
            "/system/bin/reboot",
            // pm through the cmd door
            "cmd package uninstall com.x",
            // .. escape
            "rm -rf sdcard/../sdcard",
            // bare root, relative
            "rm -rf sdcard",
            // indirection
            "S=enabled_accessibility_services; settings put secure \$S x",
            // nested shell, unquoted
            "sh -c reboot",
            // nested shell, quoted
            "sh -c 'cmd package uninstall com.x'",
            // variable + chained reboot
            "echo \$HOME && reboot",
            // dd outright
            "dd if=/dev/zero of=/dev/block/mmcblk0",
            "svc power reboot",
        ).forEach { assertTrue(it, Hardline.blockedShell(it) != null) }
        listOf(
            // pipes are split, each side checked
            "dumpsys battery | grep level",
            "cmd package list packages | grep mail",
            // agent scratch space stays usable
            "rm /data/local/tmp/junk.txt",
            "settings put global airplane_mode_on 0",
        ).forEach { assertTrue(it, Hardline.blockedShell(it) == null) }
    }

    /** G0/S1: substitution, wrappers, escapes and globs must not hide the real program. */
    @Test fun `shell policy survives substitution wrapper escape and glob bypasses`() {
        listOf(
            // command substitution (also in engine mode, where plain $variables are allowed)
            "`reboot`",
            "$(reboot)",
            "echo $(svc power reboot)",
            // wrappers and assignment prefixes resolve to the real program
            "env reboot",
            "env FOO=1 reboot",
            "nohup reboot",
            "exec reboot",
            "command reboot",
            "timeout 5 reboot",
            "timeout -k 5 10 reboot",
            "xargs reboot",
            "xargs -I{} reboot {}",
            "FOO=bar reboot",
            "busybox reboot",
            // escapes and glued operators
            "reb\\oot",
            "reboot>/sdcard/x",
            "(reboot)",
            // nested shells through wrappers and chains
            "sh -c 'echo hi; reboot'",
            "su -c reboot",
            "env sh -c reboot",
            "nohup sh -c 'pm uninstall com.x'",
            // rm globs never reach the root/system checks literally
            "rm -rf /sd?ard",
            "rm -rf /*",
            "rm -rf /sdcard/*",
        ).forEach { assertTrue(it, Hardline.blockedShell(it) != null) }
        // Substitution stays refused even where plain variables are allowed (engine shell).
        assertTrue(Hardline.blockedShell("$(reboot)", allowVariables = true) != null)
        assertTrue(Hardline.blockedShell("`reboot`", allowVariables = true) != null)
        listOf(
            "echo '; reboot'",
            "printf '%s\\n' hello",
            "ls /sdcard/Download/*.tmp",
            "timeout 5 ls /sdcard",
            "env FOO=1 ls /sdcard",
            "sh -c 'ls /sdcard'",
        ).forEach { assertTrue(it, Hardline.blockedShell(it) == null) }
        assertTrue(Hardline.blockedShell("echo " + "$" + "HOME", allowVariables = true) == null)
    }

    /** ADR-0117 keeps programs visible in the command blocked; `-c` may be combined with other options. */
    @Test fun `combined shell options do not hide the inner command`() {
        listOf(
            "sh -ec \"reboot\"",
            "sh -ce reboot",
            "bash -lc 'echo hi; reboot'",
            "sh -e -xc 'pm uninstall com.x'",
            "sh -eo pipefail -c reboot",
            "bash -o pipefail -ec reboot",
            "sh +e -uc reboot",
            "sh -c -e reboot",
            "sh -ec -- reboot",
            "/system/bin/sh -ec reboot",
            "env sh -ec reboot",
            "sh -ec \"sh -xc 'reboot'\"",
            "su -lc reboot",
            "su root -lc reboot",
            "su --command reboot",
            "su --command=reboot",
            "su -creboot",
            "su 0 sh -ec reboot",
            "su 0 sh -c reboot",
        ).forEach {
            assertTrue(it, Hardline.blockedShell(it) != null)
            assertTrue(it, Hardline.blockedShell(it, allowVariables = true) != null)
        }
        listOf(
            "sh -ec 'ls /sdcard'",
            "bash -lc 'dumpsys battery | grep level'",
            "bash -eo pipefail -c 'ls /sdcard'",
            "sh -e /sdcard/bot.sh",
            "sh /sdcard/bot.sh",
            // The script's own arguments are not shell options (scripts are free, ADR-0117).
            "sh /sdcard/bot.sh -rc reboot",
            "su -lc 'input tap 5 5'",
            "su 0 sh -ec 'input tap 5 5'",
            "su 0 find /sdcard -exec ls {} +",
        ).forEach { assertTrue(it, Hardline.blockedShell(it) == null) }
    }

    @Test fun `lock and accessibility settings stay blocked wherever the user option stands`() {
        listOf(
            "settings put secure lockscreen.disabled 1",
            "settings put --user 0 secure lockscreen.disabled 1",
            "settings --user 0 put secure enabled_accessibility_services x",
            "settings put secure --user current accessibility_enabled 1",
            "settings put secure lockscreen.disabled 1 --user 0",
            "settings PUT Secure lockscreen.disabled 1",
            "cmd settings put secure lockscreen.disabled 1",
            "cmd settings put --user 0 secure enabled_accessibility_services x",
            "sh -ec 'settings put --user 0 secure lockscreen.disabled 1'",
        ).forEach {
            assertTrue(it, Hardline.blockedShell(it) != null)
            assertTrue(it, Hardline.blockedShell(it, allowVariables = true) != null)
        }
        listOf(
            "settings put --user 0 secure screensaver_enabled 1",
            "settings put --user 0 system screen_brightness 80",
            "settings get --user 0 secure lockscreen.disabled",
            "settings get secure enabled_accessibility_services",
            "settings list --user 0 secure",
            "settings put --user",
            "cmd settings put global airplane_mode_on 0",
        ).forEach { assertTrue(it, Hardline.blockedShell(it) == null) }
    }

    @Test fun `search fields`() {
        assertTrue(Hardline.isSearchField("Ara…", null))
        assertTrue(Hardline.isSearchField(null, "com.google:id/search_box"))
        assertFalse(Hardline.isSearchField("Mesaj", "com.whatsapp:id/entry"))
    }

    @Test fun `vault blocks banks, password managers and browsers`() {
        listOf(
            "com.garanti.cepsubesi" to "Garanti BBVA",
            "com.x8bit.bitwarden" to "Bitwarden",
            "com.android.chrome" to "Chrome",
            "org.mozilla.firefox" to "Firefox",
            "com.microsoft.emmx" to "Edge",
        ).forEach { (p, l) -> assertTrue(p, Hardline.isVaultBlocked(p, l)) }
        listOf(
            "com.instagram.android" to "Instagram",
            "com.spotify.music" to "Spotify",
            "com.example.notes" to "Knowledge",
        ).forEach { (p, l) -> assertFalse(p, Hardline.isVaultBlocked(p, l)) }
        val wallet = "com.droid4you.application.wallet"
        assertTrue(Hardline.isVaultBlocked(wallet, "Wallet"))
        assertFalse(Hardline.isVaultBlocked(wallet, "Wallet", setOf(wallet)))
        assertTrue(Hardline.isPasswordManager("com.x8bit.bitwarden", null))
        assertTrue(Hardline.isBrowser("com.android.chrome", null))
    }

    /** Review of P0-02: argv and the adb service string end at NUL, so `reboot\u0000 --help` runs `reboot`. */
    @Test fun `control characters cannot hide a blocked command`() {
        val hidden =
            listOf("reboot\u0000 --help", "rm -rf /data\u0000x", "settings get global x\u0000;reboot", "reboot\u0007")
        for (cmd in hidden) {
            assertTrue(cmd, Hardline.blockedShell(cmd) != null)
            assertTrue(cmd, Hardline.blockedShell(cmd, allowVariables = true) != null)
        }
        // Newlines separate commands and tabs separate words: both stay allowed for ordinary commands.
        assertTrue(Hardline.blockedShell("settings get global adb_wifi_enabled\ndumpsys battery") == null)
        assertTrue(Hardline.blockedShell("settings\tget global adb_wifi_enabled") == null)
    }

    /** F1: engine secrets sit in the shell environment; reading them or dumping the environment is refused. */
    @Test fun `secret env names and environment dumps are refused`() {
        listOf(
            "echo \$DSH_ANDROID_KEY_OPENAI",
            "echo \${DSH_MCP_PHONE_AUTHORIZATION}",
            "echo \${DSH_MCP_DOCS_AUTHORIZATION}",
            "printf '%s' \"\$DSH_ANDROID_KEY_KIMI\"",
            "echo \$MY_CUSTOM_AUTHORIZATION",
            "echo \${!DSH_ANDROID_KEY*}",
            "env",
            "env FOO=1",
            "printenv",
            "printenv HOME",
            "export -p",
            "export",
            "set",
            "declare -x",
            "jq -n env",
            "jq -n env.HOME",
            "jq -n '\$ENV'",
            "node -e 'console.log(process.env)'",
            "node -e 'console.log(process.env.DSH_ANDROID_KEY_OPENAI)'",
            "node -e 'console.log(process.env[\"DSH_MCP_PHONE_AUTHORIZATION\"])'",
            "cat /proc/self/environ",
            "cat /proc/1234/cmdline",
        ).forEach { assertTrue(it, Hardline.blockedShell(it, allowVariables = true) != null) }
        listOf(
            // Ordinary variables and benign env reads stay usable in the engine shell.
            "echo \$HOME",
            "false; echo after=\$?",
            "ls \$HOME",
            "echo environment",
            "env FOO=1 ls /sdcard",
            "set -e; ls",
            "export FOO=1; ls \$FOO",
            "node -e 'console.log(process.env.HOME)'",
        ).forEach { assertTrue(it, Hardline.blockedShell(it, allowVariables = true) == null) }
    }

    /** F3: a variable in command position (or an assignment holding a blocked word) must not hide the program. */
    @Test fun `variables in command position and blocked assignments are refused`() {
        listOf(
            "A=rm; \$A -rf /data",
            "X=reboot; \$X",
            "A=rm",
            "A=/system/bin/reboot; echo hi",
            "A=dd; echo hi",
            "export A=reboot; \$A",
            "env \$CMD ls",
            "ls | \$CMD",
            "A=ls; \$A -la",
            "A=rm \$A -rf /data",
            "sh -c '\$A'",
            "eval \$A",
            "command \$A",
        ).forEach { assertTrue(it, Hardline.blockedShell(it, allowVariables = true) != null) }
        listOf(
            "echo \$HOME",
            "ls \$HOME/bin",
            "\$HOME/bin/tool --help",
            "A=ls; echo \$A",
            "export FOO=bar; ls \$FOO",
        ).forEach { assertTrue(it, Hardline.blockedShell(it, allowVariables = true) == null) }
    }
}
