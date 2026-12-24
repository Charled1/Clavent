package dev.clavent.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FormerPathsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val own = "dev.clavent"

    @Test fun `both spellings of the app folder are pointed at this install`() {
        assertEquals(
            """{"cwd":"/data/user/0/dev.clavent/files/home","a":"/data/data/dev.clavent"}""",
            FormerPaths.rewriteLine("""{"cwd":"/data/user/0/dev.claudephone/files/home","a":"/data/data/dev.claudephone"}""", own),
        )
        assertEquals("""\/data\/user\/0\/dev.clavent\/files""", FormerPaths.rewriteLine("""\/data\/user\/0\/dev.claudephone\/files""", own))
    }

    @Test fun `other apps and the bare name stay`() {
        for (line in listOf("/data/user/0/dev.claudephone.forge/files", "/data/user/0/dev.claudephonex", "dev.claudephone", "/sdcard/dev.claudephone/a")) {
            assertEquals(line, FormerPaths.rewriteLine(line, own))
        }
    }

    @Test fun `only text files change and every other byte stays`() {
        val extracted = tmp.newFolder("extracted")
        val chat = File(extracted, "files/dsh-log/a.jsonl").apply { parentFile!!.mkdirs() }
        chat.writeText("İlk satır\r\n/data/user/0/dev.claudephone/files/home/ş.txt\nson")
        val picture = File(extracted, "files/home/b.png")
        picture.parentFile!!.mkdirs()
        val bytes = byteArrayOf(1, 0, 2) + "/data/user/0/dev.claudephone/".toByteArray()
        picture.writeBytes(bytes)
        val session = File(extracted, "files/dsh-home/sessions/p/s/session.jsonl.zstd")
        session.parentFile!!.mkdirs()
        session.writeText("raw frame /data/user/0/dev.claudephone/files")
        // Stored under the digest of its own bytes: one changed letter and the engine calls it broken.
        val attached = File(extracted, "files/dsh-home/attachments/v1/files/ab/abc/note.txt")
        attached.parentFile!!.mkdirs()
        attached.writeText("see /data/user/0/dev.claudephone/files")
        val manifest =
            BackupManifest(
                format = BackupManifest.FORMAT,
                appVersion = "1",
                createdAtEpochMs = 1,
                files =
                    listOf(
                        "files/dsh-log/a.jsonl",
                        "files/home/b.png",
                        "files/dsh-home/sessions/p/s/session.jsonl.zstd",
                        "files/dsh-home/attachments/v1/files/ab/abc/note.txt",
                    ).map { BackupManifest.FileEntry(it, 1) },
            )
        FormerPaths.rewrite(extracted, manifest, File(tmp.root, "dev.clavent/files"))
        assertEquals("İlk satır\r\n/data/user/0/dev.clavent/files/home/ş.txt\nson", chat.readText())
        assertArrayEquals(bytes, picture.readBytes())
        assertEquals("raw frame /data/user/0/dev.claudephone/files", session.readText())
        assertEquals("see /data/user/0/dev.claudephone/files", attached.readText())
        assertEquals(1, chat.parentFile!!.list()!!.size)
    }
}
