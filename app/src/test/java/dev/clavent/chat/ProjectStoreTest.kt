package dev.clavent.chat

import dev.clavent.ui.typedText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Tasarım 5 · çekmece: projects are a name plus a shared folder under the engine's home; chats link to one. */
class ProjectStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store() = ProjectStore(File(tmp.root, "projects.json"), File(tmp.root, "home"))

    @Test fun slugFoldsTurkishLettersAndPunctuation() {
        assertEquals("ev-tasinma-isleri", ProjectStore.slug("Ev Taşınma  İşleri!"))
        assertEquals("proje", ProjectStore.slug("  ???  "))
        assertEquals(40, ProjectStore.slug("a".repeat(90)).length)
    }

    @Test fun createMakesTheSharedFolderAndKeepsNamesApart() {
        val s = store()
        val a = s.create("Tatil")
        val b = s.create("tatil")
        assertEquals("tatil", a.slug)
        assertEquals("tatil-2", b.slug)
        assertTrue(s.folder(a).isDirectory)
        assertEquals(File(tmp.root, "home/projects/tatil"), s.folder(a))
        assertEquals(listOf("Tatil", "tatil"), s.list().map { it.name })
    }

    @Test fun projectsSurviveARestartAndRemoveKeepsTheFiles() {
        val a = store().create("Kitap")
        File(store().folder(a), "not.txt").writeText("x")
        val again = store()
        assertEquals(listOf("Kitap"), again.list().map { it.name })
        again.remove(a.slug)
        assertTrue(again.list().isEmpty())
        assertTrue(File(tmp.root, "home/projects/kitap/not.txt").exists())
        assertNull(again.get(a.slug))
    }

    @Test fun aBrokenFileReadsAsNoProjects() {
        File(tmp.root, "projects.json").writeText("{bozuk")
        assertTrue(store().list().isEmpty())
        assertTrue(tmp.root.listFiles()!!.any { it.name.startsWith("projects.json.corrupt-") })
    }

    @Test fun contextLineNamesTheProjectAndItsFolderAndTypedTextDropsIt() {
        val s = store()
        val p = s.create("Tatil")
        val line = ProjectStore.contextLine(p.name, s.folder(p).path)
        assertTrue(line.startsWith("[Bağlam:"))
        assertTrue(line.endsWith("]\n"))
        assertTrue(line.contains("\"Tatil\"") && line.contains(s.folder(p).path))
        val sent = line + "[Bağlam: kullanıcı şu an X uygulamasında.]\n" + "otel bak"
        assertEquals("otel bak", typedText(sent))
    }
}
