package dev.clavent.media

import uniffi.clavent_forge.ArchiveEntry as UniFfiArchiveEntry
import uniffi.clavent_forge.DiffTarget as UniFfiDiffTarget
import uniffi.clavent_forge.DocFormat as UniFfiDocFormat
import uniffi.clavent_forge.ForgeException as UniFfiForgeException
import uniffi.clavent_forge.OutputFormat as UniFfiOutputFormat
import uniffi.clavent_forge.applyUnifiedDiff as uniApplyUnifiedDiff
import uniffi.clavent_forge.archiveCreate as uniArchiveCreate
import uniffi.clavent_forge.archiveExtract as uniArchiveExtract
import uniffi.clavent_forge.checkUnifiedDiff as uniCheckUnifiedDiff
import uniffi.clavent_forge.convertImage
import uniffi.clavent_forge.cropImage
import uniffi.clavent_forge.diffTexts as uniDiffTexts
import uniffi.clavent_forge.forgePing
import uniffi.clavent_forge.imageDimensions
import uniffi.clavent_forge.renderBarChart
import uniffi.clavent_forge.renderDoc
import uniffi.clavent_forge.resizeToMaxDim as uniResizeToMaxDim
import uniffi.clavent_forge.rotateImage
import uniffi.clavent_forge.summarizeData as uniSummarizeData

/**
 * [ForgeOps] backed by the Rust forge through the generated UniFFI bindings
 * (ADR-0056). The native library arrives as `libclavent_forge.so` in jniLibs
 * (built by `native/forge/build-android.ps1`, not committed). When it is
 * absent (host unit tests, builds without the native step) every operation
 * throws [ForgeException] instead of crashing.
 */
object ForgeBridge : ForgeOps {
    /** True when `libclavent_forge.so` loaded and answers JNA calls in this process. */
    val available: Boolean by lazy {
        runCatching { forgePing() }.onFailure(::logForgeLoadFailure).getOrDefault(false)
    }

    override fun ping(): Boolean = available

    private fun <T> call(block: () -> T): T {
        if (!available) {
            throw ForgeException("media forge native library is unavailable in this build")
        }
        return try {
            block()
        } catch (e: UniFfiForgeException) {
            throw ForgeException(e.message ?: "forge operation failed", e)
        }
    }

    override fun dimensions(bytes: ByteArray): Pair<Int, Int> =
        call { imageDimensions(bytes) }.let { it.width.toInt() to it.height.toInt() }

    override fun resizeToMaxDim(
        bytes: ByteArray,
        maxDim: Int,
    ): ByteArray {
        require(maxDim > 0) { "maxDim must be positive" }
        return call { uniResizeToMaxDim(bytes, maxDim.toUInt()) }
    }

    override fun crop(
        bytes: ByteArray,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
    ): ByteArray {
        require(x >= 0 && y >= 0) { "x and y must be at least 0" }
        require(width > 0 && height > 0) { "width and height must be positive" }
        return call { cropImage(bytes, x.toUInt(), y.toUInt(), width.toUInt(), height.toUInt()) }
    }

    override fun rotate(
        bytes: ByteArray,
        quarterTurns: Int,
    ): ByteArray = call { rotateImage(bytes, quarterTurns) }

    override fun convert(
        bytes: ByteArray,
        format: String,
        quality: Int,
    ): ByteArray {
        val target =
            when (format) {
                "png" -> UniFfiOutputFormat.PNG
                "jpeg" -> UniFfiOutputFormat.JPEG
                else -> throw ForgeException("unsupported output format: $format")
            }
        require(quality in 1..100) { "quality must be within 1..100" }
        return call { convertImage(bytes, target, quality.toUByte()) }
    }

    override fun chart(
        values: List<Double>,
        width: Int,
        height: Int,
    ): ByteArray {
        require(width > 0 && height > 0) { "width and height must be positive" }
        return call { renderBarChart(values, width.toUInt(), height.toUInt()) }
    }

    override fun docRender(
        specJson: String,
        format: String,
    ): ByteArray {
        val target =
            when (format) {
                "pdf" -> UniFfiDocFormat.PDF
                "docx" -> UniFfiDocFormat.DOCX
                "xlsx" -> UniFfiDocFormat.XLSX
                "pptx" -> UniFfiDocFormat.PPTX
                else -> throw ForgeException("unsupported document format: $format")
            }
        return call { renderDoc(specJson, target) }
    }

    override fun summarizeData(
        bytes: ByteArray,
        format: String,
    ): String = call { uniSummarizeData(bytes, format) }

    override fun archiveCreate(
        entries: List<ArchiveEntryData>,
        format: String,
    ): ByteArray = call { uniArchiveCreate(entries.map { UniFfiArchiveEntry(it.name, it.data) }, format) }

    override fun archiveExtract(
        bytes: ByteArray,
        format: String,
    ): List<ArchiveEntryData> =
        call { uniArchiveExtract(bytes, format) }.map { ArchiveEntryData(it.name, it.data) }

    override fun diffTexts(
        oldText: String,
        newText: String,
        oldLabel: String,
        newLabel: String,
    ): String = call { uniDiffTexts(oldText, newText, oldLabel, newLabel) }

    override fun applyUnifiedDiff(
        targets: List<DiffTargetData>,
        patch: String,
    ): DiffApplyData {
        val result = call { uniApplyUnifiedDiff(targets.map { UniFfiDiffTarget(it.path, it.content) }, patch) }
        return DiffApplyData(
            files = result.files.map { DiffTargetData(it.path, it.content) },
            deleted = result.deleted,
        )
    }

    override fun checkUnifiedDiff(
        targets: List<DiffTargetData>,
        patch: String,
    ): String = call { uniCheckUnifiedDiff(targets.map { UniFfiDiffTarget(it.path, it.content) }, patch) }
}

/**
 * Logs why the forge library did not load (missing .so, JNA class stripped by R8, ABI mismatch) instead of
 * swallowing it: on 2026-12-13 every release forge call failed with no trace of the cause.
 */
private fun logForgeLoadFailure(t: Throwable) {
    dev.clavent.diag.DiagLog.error("forge", "media forge native library failed to load", t)
}
