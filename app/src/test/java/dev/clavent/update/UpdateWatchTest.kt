package dev.clavent.update

import dev.clavent.settings.AppSettings.UpdateMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** ADR-0126: what happens by itself, how often, and that it stops before the install. */
class UpdateWatchTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_800_000_000_000L
    private val bytes = "fake-apk-bytes".toByteArray()
    private val cert = "c".repeat(64)
    private val told = mutableListOf<UpdateNews>()
    private var metered = false
    private var asks = 0
    private val dir by lazy { File(tmp.root, "update") }

    private val memory =
        object : UpdateMemory {
            override var mode = UpdateMode.TELL
            override var nextAt = 0L
            override var told = ""
        }

    private val net =
        object : UpdateFetcher {
            var tag = "v1.2.0"
            var up = true
            var downloads = 0
            var result = DownloadResult.OK

            override suspend fun fetchText(url: String): String? =
                when {
                    !up -> null
                    url.endsWith(".sha256") -> sha256Hex(bytes) + "  app.apk"
                    else -> {
                        asks++
                        """{"tag_name":"$tag","assets":[{"name":"app.apk","browser_download_url":"https://e.invalid/a.apk","size":14},""" +
                            """{"name":"app.apk.sha256","browser_download_url":"https://e.invalid/a.apk.sha256","size":74}]}"""
                    }
                }

            override suspend fun downloadTo(
                url: String,
                dest: File,
                sizeLimitBytes: Long,
                onProgress: (Int) -> Unit,
            ): DownloadResult {
                downloads++
                dest.writeBytes(bytes)
                return result
            }
        }

    private fun controller(archiveCert: String = cert) =
        UpdateController(
            UpdateDependencies(
                net,
                object : ApkArchiveReader {
                    override fun readArchive(file: File) = ArchiveInfo("dev.clavent", 2000, archiveCert)

                    override fun installedSigningCertSha256() = cert
                },
                policyCheck = { error("the watch must never get to the install") },
                canInstall = { true },
            ),
            InstalledAppInfo("dev.clavent", 1742, "1.1.0-abc1234"),
            dir,
            UpdateChannelState(true, "https://e.invalid/latest"),
        )

    private fun watch(controller: UpdateController) = UpdateWatch(controller, memory, { metered }) { told += it }

    private fun look(
        controller: UpdateController,
        at: Long = now,
        hour: Int = 12,
    ) = runBlocking { watch(controller).look(at, hour) }

    @Test fun `a new version is told about once and nothing is downloaded`() {
        val c = controller()
        look(c)
        look(c, now + 1)
        assertEquals("twice a day at most", 1, asks)
        look(c, now + UpdateRule.EVERY_MS)
        assertEquals(2, asks)
        assertEquals(listOf(UpdateNews("v1.2.0", false)), told)
        assertEquals(0, net.downloads)
        net.tag = "v1.3.0"
        look(c, now + 2 * UpdateRule.EVERY_MS)
        assertEquals("v1.3.0", told.last().version)
    }

    @Test fun `off and the night ask nobody`() {
        look(controller(), hour = 3)
        memory.mode = UpdateMode.OFF
        look(controller())
        assertEquals(0, asks)
    }

    @Test fun `no network says nothing and is tried again sooner`() {
        net.up = false
        val c = controller()
        look(c)
        assertEquals(UpdateUiState.Idle, c.state.value)
        assertEquals(now + UpdateRule.RETRY_MS, memory.nextAt)
        assertTrue(told.isEmpty())
    }

    @Test fun `downloading ends at a verified file that waits for the user`() {
        memory.mode = UpdateMode.DOWNLOAD
        val c = controller()
        look(c)
        assertTrue(c.state.value is UpdateUiState.Ready)
        assertEquals(listOf(UpdateNews("v1.2.0", true)), told)
        look(c, now + UpdateRule.EVERY_MS)
        assertEquals("the same file is not fetched twice", 1, net.downloads)
        assertEquals(1, told.size)
    }

    @Test fun `mobile data only gets the news, the file comes later`() {
        memory.mode = UpdateMode.DOWNLOAD
        metered = true
        val c = controller()
        look(c)
        assertEquals(0, net.downloads)
        metered = false
        look(c, now + UpdateRule.EVERY_MS)
        assertEquals(listOf(false, true), told.map { it.downloaded })
    }

    @Test fun `a file signed by somebody else is deleted and not announced`() {
        memory.mode = UpdateMode.DOWNLOAD
        val c = controller(archiveCert = "d".repeat(64))
        look(c)
        assertEquals(UpdateUiState.Failed(UpdateFailure.SIGNING_MISMATCH), c.state.value)
        assertTrue(told.isEmpty())
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test fun `a download that breaks off still leaves the news`() {
        memory.mode = UpdateMode.DOWNLOAD
        net.result = DownloadResult.NETWORK_ERROR
        val c = controller()
        look(c)
        assertTrue(c.state.value is UpdateUiState.Available)
        assertEquals(listOf(UpdateNews("v1.2.0", false)), told)
    }

    @Test fun `after a restart the page finds the file again`() {
        memory.mode = UpdateMode.DOWNLOAD
        look(controller())
        val fresh = controller()
        runBlocking { watch(fresh).resume("1.1.0-abc1234") }
        assertTrue(fresh.state.value is UpdateUiState.Ready)
        assertEquals(1, net.downloads)
        val updated = controller()
        runBlocking { watch(updated).resume("1.2.0-def5678") }
        assertEquals(UpdateUiState.Idle, updated.state.value)
    }

    @Test fun `the old file goes once the version is installed`() {
        memory.mode = UpdateMode.DOWNLOAD
        look(controller())
        net.tag = "v1.1.0"
        look(controller(), now + UpdateRule.EVERY_MS)
        assertFalse(dir.listFiles().orEmpty().any())
    }
}
