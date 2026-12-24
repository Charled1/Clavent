package dev.clavent.voice

import com.google.protobuf.CodedInputStream
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream

data class ImportedVoice(val id: String, val name: String)

/** Private staging folder per import. Only fully checked, atomically renamed folders are selectable. */
class PiperImports(private val root: File) {
    private val marker = File(root, "selected")

    fun list(): List<ImportedVoice> =
        root.listFiles().orEmpty().filter { it.isDirectory && ID.matches(it.name) }.mapNotNull {
            val name = File(it, "name").takeIf(File::isFile)?.readText() ?: return@mapNotNull null
            ImportedVoice(it.name, name)
        }.sortedBy { it.name }

    fun selected(): ImportedVoice? {
        val id = marker.takeIf(File::isFile)?.readText() ?: return null
        return list().find { it.id == id }
    }

    fun select(voice: ImportedVoice?) {
        if (voice == null) {
            marker.delete()
        } else {
            require(voice in list())
            val next = File(root, "selected.tmp")
            next.writeText(voice.id)
            check(next.renameTo(marker))
        }
    }

    fun folder(voice: ImportedVoice): File {
        require(ID.matches(voice.id))
        return File(root, voice.id)
    }

    fun remove(voice: ImportedVoice) {
        if (voice == selected()) select(null)
        check(folder(voice).deleteRecursively())
    }

    fun install(input: InputStream): ImportedVoice {
        val id = UUID.randomUUID().toString()
        val stage = File(root, ".$id")
        check(stage.mkdirs())
        try {
            val name = ZipInputStream(input.buffered()).use { extract(it, stage) }
            check(REQUIRED.all { File(stage, it).length() > 0 })
            val model = File(stage, PiperCatalog.MODEL)
            model.inputStream().use { verifyPiper(CodedInputStream.newInstance(it)) }
            require(
                File(stage, PiperCatalog.TOKENS).useLines { lines ->
                    lines.take(TOKEN_SAMPLE).count { it.substringAfterLast(' ').toIntOrNull() != null } >= MIN_TOKENS
                },
            )
            File(stage, "name").writeText(name)
            check(stage.renameTo(File(root, id)))
            return ImportedVoice(id, name)
        } finally {
            stage.deleteRecursively()
        }
    }

    // Read ModelProto metadata_props only. Never allocate the graph or load native code during import.
    private fun verifyPiper(input: CodedInputStream) {
        val meta = mutableMapOf<String, String>()
        var graph = false
        while (!input.isAtEnd) {
            val tag = input.readTag()
            when (tag) {
                GRAPH_TAG -> {
                    val length = input.readRawVarint32()
                    require(length >= ONE_MIB && !graph)
                    input.skipRawBytes(length)
                    graph = true
                }
                METADATA_TAG -> {
                    val length = input.readRawVarint32()
                    require(length in 1..MAX_METADATA_BYTES && meta.size < MAX_PROPERTIES)
                    val limit = input.pushLimit(length)
                    require(input.readTag() == KEY_TAG)
                    val key = input.readStringRequireUtf8()
                    require(input.readTag() == VALUE_TAG)
                    meta[key] = input.readStringRequireUtf8()
                    require(input.bytesUntilLimit == 0)
                    input.popLimit(limit)
                }
                else -> require(input.skipField(tag))
            }
        }
        require(graph && meta["model_type"] == "vits" && meta["comment"] == "piper")
        require(meta["voice"]?.matches(Regex("[a-zA-Z0-9_-]+")) == true)
        require(meta["sample_rate"]?.toIntOrNull() in MIN_RATE..MAX_RATE)
    }

    private fun extract(
        zip: ZipInputStream,
        stage: File,
    ): String {
        val files = ArchiveFiles(stage)
        var left = MAX_UNPACKED
        val buffer = ByteArray(COPY_BUFFER)
        repeat(MAX_FILES) {
            val entry = zip.nextEntry ?: return requireNotNull(files.name)
            val path = entry.name
            require(path.length <= MAX_PATH && !path.startsWith('/') && '\\' !in path && ':' !in path)
            require(path.split('/').none { it == ".." || it == "." })
            if (entry.isDirectory) {
                require(zip.read() == -1)
                return@repeat
            }
            val output = files.destination(path)
            var size = 0L
            output?.outputStream().use { dest ->
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    left -= n
                    size += n
                    require(left >= 0 && (output?.name != PiperCatalog.TOKENS || size <= ONE_MIB))
                    dest?.write(buffer, 0, n)
                }
            }
        }
        error("Archive entry limit")
    }

    private class ArchiveFiles(private val stage: File) {
        private var prefix: String? = null
        var name: String? = null
            private set

        fun destination(path: String): File? {
            val leaf = path.substringAfterLast('/')
            val relative =
                when {
                    path.startsWith("espeak-ng-data/") || "/espeak-ng-data/" in path ->
                        "espeak-ng-data/" + path.substringAfter("espeak-ng-data/")
                    leaf.endsWith(".onnx") || leaf == PiperCatalog.TOKENS -> leaf
                    else -> null
                }
            var output: File? = null
            if (relative != null) {
                val base = path.removeSuffix(relative)
                require(prefix == null || prefix == base)
                prefix = base
                val target =
                    if (relative.endsWith(".onnx")) {
                        require(name == null)
                        name = leaf.removeSuffix(".onnx").filter { it.isLetterOrDigit() || it in " -_." }.trim().take(MAX_LABEL)
                        require(!name.isNullOrBlank())
                        PiperCatalog.MODEL
                    } else {
                        relative
                    }
                output = File(stage, target)
                require(!output.exists() && output.canonicalPath.startsWith(stage.canonicalPath + File.separator))
                output.parentFile?.mkdirs()
            }
            return output
        }
    }

    private companion object {
        const val GRAPH_TAG = 58
        const val METADATA_TAG = 114
        const val KEY_TAG = 10
        const val VALUE_TAG = 18
        const val MAX_METADATA_BYTES = 4096
        const val MAX_PROPERTIES = 128
        const val MIN_RATE = 8000
        const val MAX_RATE = 96000
        const val ONE_MIB = 1_048_576
        const val MAX_UNPACKED = 384L * ONE_MIB
        const val MAX_FILES = 4096
        const val MAX_PATH = 512
        const val MAX_LABEL = 80
        const val MIN_TOKENS = 10
        const val TOKEN_SAMPLE = 2048
        const val COPY_BUFFER = 65536
        val ID = Regex("[a-f0-9-]{36}")
        val REQUIRED =
            listOf(
                "tokens.txt",
                "espeak-ng-data/phontab",
                "espeak-ng-data/phonindex",
                "espeak-ng-data/phondata",
                "espeak-ng-data/intonations",
            )
    }
}
