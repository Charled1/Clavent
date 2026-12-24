package dev.clavent.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** E1: the "+" sheet's camera writes into a private cache folder shared only through a non-exported FileProvider. */
class CameraShotTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `a shot file lives in the camera cache folder`() {
        val cache = tmp.newFolder("cache")
        val a = CameraShot.newFile(cache)
        val b = CameraShot.newFile(cache)
        assertEquals(File(cache, CameraShot.DIR), a.parentFile)
        assertTrue(a.parentFile!!.isDirectory)
        assertTrue(a.name.endsWith(".jpg"))
        assertNotEquals(a.name, b.name)
    }

    @Test
    fun `the provider is private and only shares camera, health, budget, update and Orion download files`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val start = manifest.indexOf("android:name=\"androidx.core.content.FileProvider\"")
        assertTrue("no FileProvider", start >= 0)
        val p = manifest.substring(manifest.lastIndexOf("<provider", start), manifest.indexOf("</provider>", start))
        assertTrue(p, p.contains("android:exported=\"false\""))
        assertTrue(p, p.contains("android:grantUriPermissions=\"true\""))
        assertTrue(p, p.contains("android:authorities=\"\${applicationId}.files\""))
        assertTrue(p, p.contains("@xml/file_paths"))
        assertEquals("dev.clavent.files", CameraShot.authority("dev.clavent"))
        val paths = File("src/main/res/xml/file_paths.xml").readText()
        // Camera shots, the doctor summary PDF (ADR-0045), the budget statement PDF
        // (spec 2026-12-06), tool-produced files under Download/Orion (ADR-0056) and the private
        // cache/share/ copy of other shared-storage tool files (ToolFileUri.kt, device bug 2026-12-14)
        // and the verified update APK for the system installer (ADR-0077).
        assertEquals(7, Regex("<(cache|files|external|root)[a-z-]*path").findAll(paths).count())
        assertTrue(paths, paths.contains("path=\"health/\""))
        assertTrue(paths, paths.contains("<cache-path name=\"budget\" path=\"budget/\" />"))
        assertTrue(paths, paths.contains("<cache-path") && paths.contains("path=\"camera/\""))
        assertTrue(paths, paths.contains("<external-path name=\"shared-download\" path=\"Download/Orion/\" />"))
        assertTrue(paths, paths.contains("<external-path name=\"shared-download-clavent\" path=\"Download/Clavent/\" />"))
        assertTrue(paths, paths.contains("<cache-path name=\"share\" path=\"share/\" />"))
        assertTrue(paths, paths.contains("<cache-path name=\"update\" path=\"update/\" />"))
    }
}
