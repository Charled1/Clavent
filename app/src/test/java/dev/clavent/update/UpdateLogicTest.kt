package dev.clavent.update

import dev.clavent.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0077 pure rules: release parsing, version comparison, .sha256 format and the four download checks. */
class UpdateLogicTest {
    private val hash = "a".repeat(64)

    private fun releaseJson(
        tag: String = "v1.2.0",
        apkName: String = "claude-phone-v1.2.0-release.apk",
        withApk: Boolean = true,
        withSha: Boolean = true,
        body: String = "notes",
    ): String {
        val assets = mutableListOf<String>()
        if (withApk) {
            assets += """{"name":"$apkName",""" +
                """"browser_download_url":"https://example.invalid/$apkName","size":12345}"""
        }
        if (withSha) {
            assets += """{"name":"$apkName.sha256",""" +
                """"browser_download_url":"https://example.invalid/$apkName.sha256","size":80}"""
        }
        return """{"tag_name":"$tag","name":"Clavent $tag","body":"$body","assets":[${assets.joinToString(",")}]}"""
    }

    @Test fun `newer tag becomes an available candidate with apk and sha assets`() {
        val decision = parseLatestRelease(releaseJson(), installedVersionName = "1.1.0-abc1234")
        assertTrue(decision is ReleaseDecision.Available)
        val candidate = (decision as ReleaseDecision.Available).candidate
        assertEquals("v1.2.0", candidate.tag)
        assertEquals("notes", candidate.notes)
        assertEquals("claude-phone-v1.2.0-release.apk", candidate.apk.name)
        assertEquals("claude-phone-v1.2.0-release.apk.sha256", candidate.sha256.name)
        assertEquals(12345L, candidate.apk.sizeBytes)
    }

    @Test fun `equal tag is up to date`() {
        val decision = parseLatestRelease(releaseJson(tag = "v1.1.0"), installedVersionName = "1.1.0-abc1234")
        assertEquals(ReleaseDecision.UpToDate, decision)
    }

    @Test fun `older tag is up to date`() {
        val decision = parseLatestRelease(releaseJson(tag = "v1.0.9"), installedVersionName = "1.1.0-abc1234")
        assertEquals(ReleaseDecision.UpToDate, decision)
    }

    @Test fun `missing sha256 asset is invalid`() {
        val decision = parseLatestRelease(releaseJson(withSha = false), installedVersionName = "1.1.0-x")
        assertEquals(ReleaseDecision.Invalid(InvalidRelease.MISSING_SHA256_ASSET), decision)
    }

    @Test fun `missing apk asset is invalid`() {
        val decision = parseLatestRelease(releaseJson(withApk = false), installedVersionName = "1.1.0-x")
        assertEquals(ReleaseDecision.Invalid(InvalidRelease.MISSING_APK_ASSET), decision)
    }

    @Test fun `malformed json is invalid`() {
        assertEquals(
            ReleaseDecision.Invalid(InvalidRelease.MALFORMED_JSON),
            parseLatestRelease("{not json", installedVersionName = "1.1.0-x"),
        )
        assertEquals(
            ReleaseDecision.Invalid(InvalidRelease.MALFORMED_JSON),
            parseLatestRelease("""{"assets":[]}""", installedVersionName = "1.1.0-x"),
        )
    }

    @Test fun `the release channel asks the project's own repository`() {
        assertEquals("Charled1/Clavent", UpdateChannel.REPO)
        // The trial beside it never looks for a release to put over itself.
        val trial = BuildConfig.APPLICATION_ID.endsWith(".yeni")
        assertEquals(!trial, UpdateChannel.isEnabled)
        assertEquals("https://api.github.com/repos/Charled1/Clavent/releases/latest".takeIf { !trial }, UpdateChannel.latestReleaseUrl())
    }

    @Test fun `sha256 file in the user-test-build format parses`() {
        assertEquals(hash, parseSha256File("$hash  claude-phone.apk\n", "claude-phone.apk"))
        assertEquals(hash, parseSha256File(hash.uppercase(), "claude-phone.apk"))
    }

    @Test fun `sha256 file with the wrong file name or shape is rejected`() {
        assertNull(parseSha256File("$hash  other.apk", "claude-phone.apk"))
        assertNull(parseSha256File("abc123  claude-phone.apk", "claude-phone.apk"))
        assertNull(parseSha256File("", "claude-phone.apk"))
        assertNull(parseSha256File("$hash  claude-phone.apk extra", "claude-phone.apk"))
    }

    @Test fun `version codes compare newer equal older`() {
        assertEquals(VersionRelation.NEWER, compareVersionCodes(9, 8))
        assertEquals(VersionRelation.EQUAL, compareVersionCodes(8, 8))
        assertEquals(VersionRelation.OLDER, compareVersionCodes(7, 8))
    }

    private fun downloaded(
        packageName: String = "dev.clavent",
        versionCode: Int = 2000,
        cert: String = "c".repeat(64),
        fileSha: String = hash,
    ) = DownloadedApk(packageName, versionCode, cert, fileSha)

    private fun verify(apk: DownloadedApk) =
        verifyDownload(
            downloaded = apk,
            ownPackage = "dev.clavent",
            installedVersionCode = 1742,
            installedCertSha256 = "c".repeat(64),
            expectedFileSha256 = hash,
        )

    @Test fun `a download passing all four checks is ready`() {
        assertEquals(VerifyOutcome.Ready, verify(downloaded()))
    }

    @Test fun `wrong package is rejected`() {
        assertEquals(
            VerifyOutcome.Rejected(VerifyRejection.WRONG_PACKAGE),
            verify(downloaded(packageName = "dev.claudephone")),
        )
    }

    @Test fun `not newer is rejected`() {
        assertEquals(VerifyOutcome.Rejected(VerifyRejection.NOT_NEWER), verify(downloaded(versionCode = 1742)))
        assertEquals(VerifyOutcome.Rejected(VerifyRejection.NOT_NEWER), verify(downloaded(versionCode = 1000)))
    }

    @Test fun `sha mismatch is rejected`() {
        assertEquals(
            VerifyOutcome.Rejected(VerifyRejection.SHA256_MISMATCH),
            verify(downloaded(fileSha = "b".repeat(64))),
        )
    }

    @Test fun `different signing certificate is rejected`() {
        assertEquals(
            VerifyOutcome.Rejected(VerifyRejection.SIGNING_CERT_MISMATCH),
            verify(downloaded(cert = "d".repeat(64))),
        )
    }
}
