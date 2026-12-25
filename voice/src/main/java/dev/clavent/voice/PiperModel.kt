package dev.clavent.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** One file of a Piper voice: its path inside the voice folder, its size and its pinned SHA-256 (ADR-0052). */
data class PiperFile(
    val path: String,
    val size: Long,
    val sha256: String,
)

/** ADR-0052: the CC0 Fahrettin voice and the Turkish espeak-ng-data subset, pinned to one Hugging Face commit. */
object PiperCatalog {
    const val VOICE_ID = "tr_TR-fahrettin-medium"
    const val MODEL = "$VOICE_ID.onnx"
    const val TOKENS = "tokens.txt"
    const val DATA_DIR = "espeak-ng-data"
    const val BASE_URL =
        "https://huggingface.co/csukuangfj/vits-piper-tr_TR-fahrettin-medium/resolve/ec73b891c2f4f9b14b1f14dab62b90ea0eb983ad/"

    val FILES =
        listOf(
            PiperFile(MODEL, 63_201_422, "5809ca3765979ec7bb419ef67a86e0348bcf605cc70a9818417c62d473059c0c"),
            PiperFile(TOKENS, 954, "620e1aecf1a68fea3ba5850d137b0138fa2037c9b372dad13b95a2a215d0849a"),
            PiperFile("$DATA_DIR/phontab", 55_796, "886f3fa402cb0ba73d483aa8ad000af47a6b7cc06293c75a97913fba68a530f6"),
            PiperFile("$DATA_DIR/phonindex", 39_074, "3ca7b8fa3b42624e4b0f152707e7a39245fce569aa99ea47c055d9e622fcf0c4"),
            PiperFile("$DATA_DIR/phondata", 550_424, "4e0288957874029a8c3c9f41a8f517ad4bf18127046decbdd4b9d1d6807ce3a3"),
            PiperFile("$DATA_DIR/intonations", 2_040, "3f8af65fd3eda9759a10f021d61361c120871f463515229c925995c7f90918cc"),
            PiperFile("$DATA_DIR/tr_dict", 46_793, "311b0557059f2dab5ee2faabb51361f5033368f0e2a54c4bdfe45e730674f26e"),
            PiperFile("$DATA_DIR/lang/trk/tr", 25, "490eb5a2f777a2f3396f3a824ed8021bd77a94be801214411461bde6689738c9"),
        )

    val TOTAL_BYTES: Long = FILES.sumOf { it.size }

    /** Opens a pinned HTTPS URL; redirects to the Hugging Face CDN are followed (still HTTPS, still hash-checked). */
    fun open(url: String): InputStream {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        val code = connection.responseCode
        if (code !in 200..299) {
            connection.disconnect()
            throw IOException("HTTP $code")
        }
        return connection.inputStream
    }
}

/** A Piper voice folder: which files are in place, downloading the missing ones with SHA-256 checks, deleting. */
class PiperModel(
    val dir: File,
    private val files: List<PiperFile> = PiperCatalog.FILES,
) {
    private fun target(file: PiperFile): File {
        val root = dir.canonicalFile
        val out = File(root, file.path).canonicalFile
        require(out.path.startsWith(root.path + File.separator)) { "path escapes the voice folder" }
        return out
    }

    /** Size check only: every file was hash-checked when it was written. */
    fun missing(): List<PiperFile> = files.filter { target(it).let { f -> !f.isFile || f.length() != it.size } }

    fun ready(): Boolean = missing().isEmpty()

    fun bytesPresent(): Long = files.filter { it !in missing() }.sumOf { it.size }

    /**
     * Downloads every missing file from [baseUrl]. True when the voice is complete. A file whose hash or size does not
     * match, or whose download fails, is removed; the files already verified stay.
     */
    suspend fun download(
        baseUrl: String,
        open: (String) -> InputStream = PiperCatalog::open,
        onProgress: (done: Long, total: Long) -> Unit = { _, _ -> },
    ): Boolean =
        withContext(Dispatchers.IO) {
            val total = files.sumOf { it.size }
            var done = bytesPresent()
            onProgress(done, total)
            for (file in missing()) {
                val out = target(file)
                val part = File(out.path + ".part")
                out.parentFile?.mkdirs()
                val ok =
                    runCatching {
                        val digest = MessageDigest.getInstance("SHA-256")
                        var written = 0L
                        open(baseUrl + file.path).use { input ->
                            part.outputStream().use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    ensureActive()
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    written += n
                                    if (written > file.size) return@runCatching false
                                    digest.update(buffer, 0, n)
                                    output.write(buffer, 0, n)
                                    onProgress(done + written, total)
                                }
                            }
                        }
                        val hex = digest.digest().joinToString("") { "%02x".format(it) }
                        written == file.size && hex == file.sha256
                    }.getOrElse { error ->
                        part.delete()
                        if (error is CancellationException) throw error
                        false
                    }
                if (!ok || !part.renameTo(out)) {
                    part.delete()
                    out.delete()
                    return@withContext false
                }
                done += file.size
                onProgress(done, total)
            }
            true
        }

    fun delete() {
        dir.deleteRecursively()
    }
}
