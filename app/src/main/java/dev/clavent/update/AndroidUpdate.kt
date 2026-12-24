package dev.clavent.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import dev.clavent.BuildConfig
import dev.clavent.diag.DiagLog
import dev.clavent.mcp.AndroidDeviceGuard
import dev.clavent.policy.Approvals
import dev.clavent.policy.Decision
import dev.clavent.policy.PolicyEngine
import dev.clavent.policy.TaskCalls
import dev.clavent.tools.apps.InstalledApps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

private const val CONNECT_TIMEOUT_MS = 15_000
private const val READ_TIMEOUT_MS = 30_000
private const val DOWNLOAD_READ_TIMEOUT_MS = 60_000
private const val DOWNLOAD_BUFFER_SIZE = 8192
private const val HTTP_OK_FIRST = 200
private const val HTTP_OK_LAST = 299
private const val PERCENT_WHOLE = 100

/**
 * ADR-0077 §1: plain `HttpURLConnection` GETs, the same pattern the futures/voice modules already use —
 * no new dependency. Redirects stay on (GitHub asset URLs redirect to storage); bodies are never logged.
 */
class UrlConnectionUpdateFetcher : UpdateFetcher {
    private companion object {
        const val TAG = "update"
    }

    override suspend fun fetchText(url: String): String? =
        withContext(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                connection = openConnection(url, READ_TIMEOUT_MS)
                if (connection.responseCode !in HTTP_OK_FIRST..HTTP_OK_LAST) {
                    null
                } else {
                    connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                }
            } catch (e: IOException) {
                DiagLog.log(TAG, "release fetch io failure " + e.javaClass.simpleName)
                null
            } finally {
                connection?.disconnect()
            }
        }

    override suspend fun downloadTo(
        url: String,
        dest: File,
        sizeLimitBytes: Long,
        onProgress: (Int) -> Unit,
    ): DownloadResult =
        withContext(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                connection = openConnection(url, DOWNLOAD_READ_TIMEOUT_MS)
                if (connection.responseCode !in HTTP_OK_FIRST..HTTP_OK_LAST) {
                    DownloadResult.NETWORK_ERROR
                } else {
                    val total = connection.contentLengthLong
                    if (total > sizeLimitBytes) {
                        DownloadResult.TOO_LARGE
                    } else {
                        dest.parentFile?.mkdirs()
                        connection.inputStream.use { input ->
                            dest.outputStream().use { output ->
                                copyLimited(input, output, total, sizeLimitBytes, onProgress)
                            }
                        }
                    }
                }
            } catch (e: IOException) {
                DiagLog.log(TAG, "apk download io failure " + e.javaClass.simpleName)
                DownloadResult.NETWORK_ERROR
            } finally {
                connection?.disconnect()
            }
        }

    private fun copyLimited(
        input: InputStream,
        output: OutputStream,
        totalBytes: Long,
        limitBytes: Long,
        onProgress: (Int) -> Unit,
    ): DownloadResult {
        val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
        var done = 0L
        var lastPercent = -1
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return DownloadResult.OK
            done += read
            if (done > limitBytes) return DownloadResult.TOO_LARGE
            output.write(buffer, 0, read)
            if (totalBytes > 0) {
                val percent = (done * PERCENT_WHOLE / totalBytes).toInt()
                if (percent != lastPercent) {
                    lastPercent = percent
                    onProgress(percent)
                }
            }
        }
    }

    private fun openConnection(
        url: String,
        readTimeoutMs: Int,
    ): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = readTimeoutMs
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Clavent-Android")
        }
}

/** Reads the downloaded APK and our own signing certificate through PackageManager (ADR-0077 §3). */
class PackageManagerArchiveReader(
    context: Context,
) : ApkArchiveReader {
    private val packageManager: PackageManager = context.packageManager
    private val ownPackageName: String = context.packageName

    override fun readArchive(file: File): ArchiveInfo? {
        val info =
            if (file.isFile) {
                packageManager.getPackageArchiveInfo(
                    file.absolutePath,
                    PackageManager.GET_SIGNING_CERTIFICATES,
                )
            } else {
                null
            }
        val cert = info?.let { signingCertSha256(it) }
        return if (info != null && cert != null) {
            ArchiveInfo(info.packageName, info.longVersionCode.toInt(), cert)
        } else {
            null
        }
    }

    override fun installedSigningCertSha256(): String? {
        val info =
            runCatching {
                packageManager.getPackageInfo(ownPackageName, PackageManager.GET_SIGNING_CERTIFICATES)
            }.getOrNull() ?: return null
        return signingCertSha256(info)
    }

    private fun signingCertSha256(info: PackageInfo): String? {
        val first = info.signingInfo?.apkContentsSigners?.firstOrNull()
        return first?.let { sha256Hex(it.toByteArray()) }
    }
}

/** The system-installer handoff (ADR-0077 §5): the existing FileProvider shares only `cache/update/`. */
object UpdateInstaller {
    fun canRequestInstalls(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun installIntent(
        context: Context,
        file: File,
    ): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun unknownAppsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
}

/**
 * Production wiring for About: the same [Approvals] the agent cards use, but the check runs under
 * `TaskCalls.UserOnly` — full approval, a task grant and the quiet window can never answer this one
 * (ADR-0077 §4). The tool itself is UI-only and is never registered with the MCP handler.
 */
fun createUpdateController(
    context: Context,
    approvals: Approvals,
): UpdateController =
    UpdateController(
        deps =
            UpdateDependencies(
                fetcher = UrlConnectionUpdateFetcher(),
                archiveReader = PackageManagerArchiveReader(context),
                policyCheck = { label ->
                    val engine = PolicyEngine(AndroidDeviceGuard(context, InstalledApps(context)), approvals)
                    withContext(TaskCalls.UserOnly()) { engine.check(UpdateInstallTool(label)) } is Decision.Allow
                },
                canInstall = { UpdateInstaller.canRequestInstalls(context) },
            ),
        installed =
            InstalledAppInfo(
                packageName = context.packageName,
                versionCode = BuildConfig.VERSION_CODE,
                versionName = BuildConfig.VERSION_NAME,
            ),
        updateDir = File(context.cacheDir, "update"),
    )
