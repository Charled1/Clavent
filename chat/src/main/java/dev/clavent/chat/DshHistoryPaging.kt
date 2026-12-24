package dev.clavent.chat

import java.io.File
import java.io.RandomAccessFile

internal const val PAGE_CHUNK_BYTES = 64 * 1024

/** One complete log line: its byte offset in the file and its raw bytes without the newline. */
internal data class LogLine(
    val offset: Long,
    val bytes: ByteArray,
)

/** Splits [bytes] (starting at file offset [base]) on newlines; the last piece is the EOF tail. */
internal fun splitLogLines(
    bytes: ByteArray,
    base: Long,
): List<LogLine> {
    val out = mutableListOf<LogLine>()
    var start = 0
    for (i in bytes.indices) {
        if (bytes[i] == '\n'.code.toByte()) {
            out += LogLine(base + start, bytes.copyOfRange(start, i))
            start = i + 1
        }
    }
    out += LogLine(base + start, bytes.copyOfRange(start, bytes.size))
    return out
}

internal fun readLogRange(
    file: File,
    start: Long,
    end: Long,
): ByteArray {
    val size = (end - start).toInt()
    val out = ByteArray(size)
    if (size == 0) return out
    RandomAccessFile(file, "r").use { raf ->
        raf.seek(start)
        raf.readFully(out)
    }
    return out
}
