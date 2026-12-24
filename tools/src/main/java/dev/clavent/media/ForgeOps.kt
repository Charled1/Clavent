package dev.clavent.media

/** Any forge failure (unavailable library, undecodable bytes, bad geometry) with its reason. */
class ForgeException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * The forge operations the media tools use (ADR-0056). Implementations throw
 * [ForgeException] with a human-readable reason instead of returning nulls,
 * so tools can show why a call failed. [ForgeBridge] is the UniFFI-backed
 * implementation; tests substitute fakes.
 */
interface ForgeOps {
    /** True when the native library is loaded and answering. */
    fun ping(): Boolean

    /** Pixel dimensions (width to height) of encoded image bytes. */
    fun dimensions(bytes: ByteArray): Pair<Int, Int>

    /** Downscale so both sides fit [maxDim] (never upscale); PNG out. */
    fun resizeToMaxDim(
        bytes: ByteArray,
        maxDim: Int,
    ): ByteArray

    /** Crop the ([x], [y], [width] x [height]) rectangle; PNG out. */
    fun crop(
        bytes: ByteArray,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
    ): ByteArray

    /** Rotate clockwise by [quarterTurns] * 90 degrees; PNG out. */
    fun rotate(
        bytes: ByteArray,
        quarterTurns: Int,
    ): ByteArray

    /** Re-encode as [format] ("png" or "jpeg"; [quality] 1..100 for JPEG). */
    fun convert(
        bytes: ByteArray,
        format: String,
        quality: Int,
    ): ByteArray

    /** Bar chart of [values] as PNG bytes of exactly [width] x [height]. */
    fun chart(
        values: List<Double>,
        width: Int,
        height: Int,
    ): ByteArray

    /**
     * Render a document from a JSON spec (title + blocks: heading, paragraph,
     * bullet, table, chart) to [format] ("pdf", "docx", "xlsx" or "pptx").
     */
    fun docRender(
        specJson: String,
        format: String,
    ): ByteArray

    /** Summarize tabular/log bytes ("csv", "tsv", "xlsx" or "jsonl") as JSON text. */
    fun summarizeData(
        bytes: ByteArray,
        format: String,
    ): String

    /** Pack named files into a ZIP or TAR archive. */
    fun archiveCreate(
        entries: List<ArchiveEntryData>,
        format: String,
    ): ByteArray

    /** Unpack a ZIP or TAR archive held in memory; entry names are path-safe. */
    fun archiveExtract(
        bytes: ByteArray,
        format: String,
    ): List<ArchiveEntryData>

    /** Unified diff of two texts (3 context lines); empty when identical. */
    fun diffTexts(
        oldText: String,
        newText: String,
        oldLabel: String,
        newLabel: String,
    ): String

    /** Apply a unified diff to the given contents, verifying every context line. */
    fun applyUnifiedDiff(
        targets: List<DiffTargetData>,
        patch: String,
    ): DiffApplyData

    /** Dry-run a unified diff: one OK/FAIL line per file, nothing written. */
    fun checkUnifiedDiff(
        targets: List<DiffTargetData>,
        patch: String,
    ): String
}

/** One named file inside an archive (create input / extract output). */
data class ArchiveEntryData(
    val name: String,
    val data: ByteArray,
)

/** One file a diff applies to (path + current content; empty content = new file). */
data class DiffTargetData(
    val path: String,
    val content: String,
)

/** The outcome of applying a patch: new contents plus deleted paths. */
data class DiffApplyData(
    val files: List<DiffTargetData>,
    val deleted: List<String>,
)
