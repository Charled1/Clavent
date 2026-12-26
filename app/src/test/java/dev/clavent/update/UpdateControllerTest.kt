package dev.clavent.update

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** ADR-0077 flow with fakes: no network while the channel is closed; a failed check deletes the file. */
class UpdateControllerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val apkBytes = "fake-apk-bytes".toByteArray()
    private val apkSha = sha256Hex(apkBytes)
    private val cert = "c".repeat(64)
    private val releaseJson =
        """{"tag_name":"v1.2.0","name":"Clavent v1.2.0","body":"notes","assets":[""" +
            """{"name":"app.apk","browser_download_url":"https://example.invalid/app.apk","size":14},""" +
            """{"name":"app.apk.sha256","browser_download_url":"https://example.invalid/app.apk.sha256","size":74}]}"""

    private inner class FakeFetcher(
        var releaseText: String? = releaseJson,
        var shaText: String? = "$apkSha  app.apk\n",
        var download: DownloadResult = DownloadResult.OK,
    ) : UpdateFetcher {
        var calls = 0

        override suspend fun fetchText(url: String): String? {
            calls++
            return if (url.endsWith(".sha256")) shaText else releaseText
        }

        override suspend fun downloadTo(
            url: String,
            dest: File,
            sizeLimitBytes: Long,
            onProgress: (Int) -> Unit,
        ): DownloadResult {
            calls++
            dest.parentFile?.mkdirs()
            dest.writeBytes(apkBytes)
            onProgress(100)
            return download
        }
    }

    private inner class FakeArchiveReader(
        var archive: ArchiveInfo? = ArchiveInfo("dev.clavent", 2000, cert),
    ) : ApkArchiveReader {
        override fun readArchive(file: File): ArchiveInfo? = archive

        override fun installedSigningCertSha256(): String? = cert
    }

    private fun controller(
        fetcher: UpdateFetcher = FakeFetcher(),
        reader: ApkArchiveReader = FakeArchiveReader(),
        enabled: Boolean = true,
        policyAllows: Boolean = true,
        canInstall: Boolean = true,
    ) = UpdateController(
        deps =
            UpdateDependencies(
                fetcher = fetcher,
                archiveReader = reader,
                policyCheck = { policyAllows },
                canInstall = { canInstall },
            ),
        installed = InstalledAppInfo("dev.clavent", 1742, "1.1.0-abc1234"),
        updateDir = File(tmp.root, "update"),
        channel =
            UpdateChannelState(
                enabled = enabled,
                latestReleaseUrl = "https://example.invalid/releases/latest",
            ),
    )

    @Test fun `closed channel makes no network call`() {
        val fetcher = FakeFetcher()
        val controller = controller(fetcher = fetcher, enabled = false)
        runBlocking { controller.checkForUpdate() }
        assertEquals(0, fetcher.calls)
        assertEquals(UpdateUiState.ChannelClosed, controller.state.value)
    }

    @Test fun `check surfaces the available candidate`() {
        val controller = controller()
        runBlocking { controller.checkForUpdate() }
        val state = controller.state.value
        assertTrue(state is UpdateUiState.Available)
        assertEquals("v1.2.0", (state as UpdateUiState.Available).candidate.tag)
    }

    @Test fun `verified download becomes ready and keeps the file`() {
        val controller = controller()
        runBlocking {
            controller.checkForUpdate()
            val candidate = (controller.state.value as UpdateUiState.Available).candidate
            controller.downloadAndVerify(candidate)
        }
        val state = controller.state.value
        assertTrue(state is UpdateUiState.Ready)
        assertTrue((state as UpdateUiState.Ready).file.isFile)
    }

    @Test fun `sha mismatch deletes the file and fails`() {
        val fetcher = FakeFetcher(shaText = "${"b".repeat(64)}  app.apk\n")
        val controller = controller(fetcher = fetcher)
        runBlocking {
            controller.checkForUpdate()
            val candidate = (controller.state.value as UpdateUiState.Available).candidate
            controller.downloadAndVerify(candidate)
        }
        assertEquals(UpdateUiState.Failed(UpdateFailure.SHA256_MISMATCH), controller.state.value)
        assertFalse(File(tmp.root, "update").listFiles().orEmpty().any())
    }

    @Test fun `wrong package deletes the file and fails`() {
        val reader = FakeArchiveReader(ArchiveInfo("dev.claudephone", 2000, cert))
        val controller = controller(reader = reader)
        runBlocking {
            controller.checkForUpdate()
            val candidate = (controller.state.value as UpdateUiState.Available).candidate
            controller.downloadAndVerify(candidate)
        }
        assertEquals(UpdateUiState.Failed(UpdateFailure.WRONG_PACKAGE), controller.state.value)
        assertFalse(File(tmp.root, "update").listFiles().orEmpty().any())
    }

    private fun readyController(
        policyAllows: Boolean = true,
        canInstall: Boolean = true,
    ): UpdateController {
        val controller = controller(policyAllows = policyAllows, canInstall = canInstall)
        runBlocking {
            controller.checkForUpdate()
            val candidate = (controller.state.value as UpdateUiState.Available).candidate
            controller.downloadAndVerify(candidate)
        }
        return controller
    }

    @Test fun `denied policy blocks the installer`() {
        val controller = readyController(policyAllows = false)
        val preparation = runBlocking { controller.prepareInstall() }
        assertEquals(InstallPreparation.Denied, preparation)
        assertEquals(UpdateUiState.Failed(UpdateFailure.POLICY_DENIED), controller.state.value)
    }

    @Test fun `allowed policy without install permission goes to the unknown-apps settings`() {
        val controller = readyController(canInstall = false)
        val preparation = runBlocking { controller.prepareInstall() }
        assertEquals(InstallPreparation.OpenUnknownAppsSettings, preparation)
        assertTrue(controller.state.value is UpdateUiState.NeedsInstallPermission)
    }

    @Test fun `allowed policy with permission opens the verified file`() {
        val controller = readyController()
        val preparation = runBlocking { controller.prepareInstall() }
        assertTrue(preparation is InstallPreparation.OpenInstaller)
        assertTrue((preparation as InstallPreparation.OpenInstaller).file.isFile)
    }
}
