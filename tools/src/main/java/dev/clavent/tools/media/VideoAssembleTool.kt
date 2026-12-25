package dev.clavent.tools.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import dev.clavent.tools.files.AgentFolder
import dev.clavent.tools.files.FileRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlin.math.max

/**
 * Slideshow/timelapse video from still pictures (ADR-0056 P3): frames are
 * decoded, fitted to the first picture's size (max 1280x720), optionally
 * overlaid with title/caption text, and encoded as a silent H.264 MP4.
 * Byte-buffer input formats the chipset actually supports are probed first
 * (semi-planar, then planar); devices that only take surfaces fall back to
 * paced surface input. The result shows in chat as a tappable video card.
 * Optional narration is synthesised locally with Android TTS, encoded as an
 * AAC track and muxed with the silent video; when the speech runs longer than
 * the planned pictures, the last picture is held so the words are not cut off.
 */
class VideoAssembleTool(
    private val rulesLazy: Lazy<FileRules>,
    private val hasStoragePermission: () -> Boolean,
    private val narrationSynthesizer: NarrationSynthesizer? = null,
) : SimpleTool(
        "video_assemble",
        "files",
        Risk.WRITE,
        "Assemble an MP4 slideshow/timelapse on the phone from pictures in shared storage: inputs (1 to 20 " +
            "image paths, e.g. from gallery_list), optional title drawn on every frame, optional caption bar at the " +
            "bottom, seconds_per_image (0.2 to 5, default 1; total at most 60 seconds), optional narration text spoken " +
            "by the on-device voice over the pictures (if it runs longer, the last picture is held; the result stays " +
            "within 60 seconds), optional output path (default Clavent's download folder). Frames fit " +
            "the first picture's aspect ratio; the result shows in chat as a tappable video card.\nPolicy: may ask.",
        {
            stringArray("inputs", "Image paths, e.g. [\"/sdcard/DCIM/a.jpg\", \"/sdcard/DCIM/b.jpg\"]", required = true)
            string("title", "Title text drawn at the top of every frame")
            string("caption", "Caption text drawn in a bar at the bottom of every frame")
            number("seconds_per_image", "Seconds each picture stays on screen (default 1)")
            string("narration", "Optional text spoken by the on-device voice as an AAC audio track")
            string("output", "Where to write, e.g. /sdcard/Download/Clavent/timelapse.mp4")
        },
    ) {
    private val rules get() = rulesLazy.value

    override fun summarize(args: JsonObject): String {
        val count = (args["inputs"] as? JsonArray)?.size ?: 0
        val narration = (args["narration"] as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }
        return "video_assemble: $count frames" + if (narration != null) ", with narration" else ""
    }

    override suspend fun run(args: Args): ToolResult {
        if (!hasStoragePermission()) return storageNeeded()
        val rawInputs = args.jsonArray("inputs") ?: throw ToolArgumentException("inputs is required")
        val paths =
            rawInputs.map { el ->
                // Accept plain path strings; also tolerate {"path": "..."} objects,
                // which models sometimes emit despite the string-array schema.
                val path =
                    when (el) {
                        is JsonPrimitive -> el.takeIf { it.isString }?.content
                        is JsonObject -> (el["path"] as? JsonPrimitive)?.content
                        else -> null
                    }
                path?.takeIf { it.isNotBlank() }
                    ?: throw ToolArgumentException("inputs entries must be non-empty path strings")
            }
        if (paths.isEmpty() || paths.size > MAX_INPUTS) {
            throw ToolArgumentException("inputs must hold 1 to $MAX_INPUTS image paths")
        }
        val secondsPerImage = args.double("seconds_per_image") ?: 1.0
        if (secondsPerImage !in 0.2..5.0) {
            throw ToolArgumentException("seconds_per_image must be within 0.2..5.0")
        }
        if (paths.size * secondsPerImage > MAX_TOTAL_SECONDS) {
            throw ToolArgumentException("total video length must be at most $MAX_TOTAL_SECONDS seconds")
        }
        val narrationText = args.str("narration")?.trim()?.takeIf { it.isNotEmpty() }
        if (narrationText != null) {
            if (narrationText.length > MAX_NARRATION_CHARS) {
                throw ToolArgumentException("narration must be at most $MAX_NARRATION_CHARS characters")
            }
            if (narrationSynthesizer == null) {
                return ToolResult(
                    "FAILED: narration requested but text-to-speech is unavailable in this build",
                    Effect.FAILED,
                )
            }
        }
        val files =
            paths.map { p ->
                val f = rules.resolve(p) ?: return refused(p)
                if (!f.isFile) return ToolResult("NOT_FOUND: $p", Effect.FAILED)
                f
            }
        val explicit = args.str("output")
        val output =
            if (explicit != null) {
                val target = rules.resolve(explicit) ?: return refused(explicit)
                if (files.any { it.canonicalFile == target.canonicalFile }) {
                    return ToolResult("FAILED: output must differ from every input", Effect.FAILED)
                }
                target
            } else {
                File(rules.root, "${AgentFolder.PATH}/video-${UUID.randomUUID().toString().take(8)}.mp4")
            }
        val narrationAudio =
            if (narrationText == null) {
                null
            } else {
                val synthesizer =
                    narrationSynthesizer
                        ?: return ToolResult(
                            "FAILED: narration requested but text-to-speech is unavailable in this build",
                            Effect.FAILED,
                        )
                try {
                    withContext(Dispatchers.IO) { synthesizer.synthesize(narrationText) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return ToolResult("FAILED: narration synthesis failed: ${e.message}", Effect.FAILED)
                }
            }
        if (narrationAudio != null) {
            val effectiveSeconds =
                max(paths.size * secondsPerImage, narrationAudio.durationSeconds + NARRATION_TAIL_SECONDS)
            if (effectiveSeconds > MAX_TOTAL_SECONDS) {
                return ToolResult(
                    "FAILED: narration is longer than 60 seconds; shorten the text or use fewer pictures",
                    Effect.FAILED,
                )
            }
        }
        val encoded =
            try {
                withContext(Dispatchers.IO) {
                    encode(
                        files,
                        output,
                        secondsPerImage,
                        args.str("title"),
                        args.str("caption"),
                        narrationAudio,
                        narrationAudio?.let { it.durationSeconds + NARRATION_TAIL_SECONDS } ?: 0.0,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val where = e.stackTraceToString().lineSequence().take(4).joinToString(" <- ")
                return ToolResult("FAILED: ${e.javaClass.simpleName}: ${e.message} ($where)", Effect.FAILED)
            }
        return ToolResult(
            "Wrote ${shownPath(rules, output)} (${encoded.width}x${encoded.height}, ${encoded.frames} frames, " +
                "${String.format(Locale.US, "%.1f", encoded.seconds)} s, mp4, ${if (narrationAudio != null) "with narration" else "silent"}).",
            Effect.CHANGED,
            verification = Verification.VERIFIED,
        )
    }

    private fun refused(path: String) = ToolResult("REFUSED: $path is outside shared storage or inside another app's private folder.", Effect.FAILED)

    private data class Encoded(
        val width: Int,
        val height: Int,
        val frames: Int,
        val seconds: Double,
    )

    private data class EncodedSample(
        val data: ByteArray,
        val ptsUs: Long,
        val flags: Int,
    )

    private fun encode(
        files: List<File>,
        output: File,
        secondsPerImage: Double,
        title: String?,
        caption: String?,
        narration: PcmAudio? = null,
        minimumDurationSeconds: Double = 0.0,
    ): Encoded {
        val bounds =
            BitmapFactory.Options().apply {
                inJustDecodeBounds = true
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        BitmapFactory.decodeFile(files.first().path, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "${files.first().name} is not a decodable image" }
        val (targetW, targetH) = VideoFrames.targetSize(bounds.outWidth, bounds.outHeight)
        val plan = VideoFrames.plan(files.size, secondsPerImage, FPS, minimumDurationSeconds)
        val bitmaps = files.map { file -> loadFrameBitmap(file, targetW, targetH, title, caption) }
        val videoOutput =
            if (narration == null) {
                output
            } else {
                val dir = output.absoluteFile.parentFile ?: File(".")
                File(dir, ".clavent-silent-${UUID.randomUUID().toString().take(8)}.mp4")
            }
        val silent: Encoded
        try {
            videoOutput.parentFile?.mkdirs()
            // Chipsets differ in accepted byte-buffer formats (some reject both
            // semi-planar and planar at configure); fall through to surface input,
            // which every hardware encoder accepts.
            val attempts: List<() -> Encoded> =
                listOf(
                    {
                        encodeBytes(
                            videoOutput,
                            targetW,
                            targetH,
                            plan,
                            bitmaps,
                            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,
                        )
                    },
                    {
                        encodeBytes(
                            videoOutput,
                            targetW,
                            targetH,
                            plan,
                            bitmaps,
                            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar,
                        )
                    },
                    { encodeSurface(videoOutput, targetW, targetH, plan, bitmaps) },
                )
            var lastError: Exception? = null
            var encodedSilent: Encoded? = null
            for (attempt in attempts) {
                try {
                    encodedSilent = attempt()
                    break
                } catch (e: Exception) {
                    lastError = e
                    videoOutput.delete()
                }
            }
            silent = encodedSilent ?: throw lastError ?: IllegalStateException("video encode failed")
        } finally {
            bitmaps.forEach { if (!it.isRecycled) it.recycle() }
        }
        if (narration == null) return silent
        try {
            return muxNarration(videoOutput, output, narration, silent)
        } finally {
            videoOutput.delete()
        }
    }

    /**
     * Copies the silent video track into the final file and adds the AAC
     * narration track. Audio is encoded first (small, held in memory), then
     * both sample streams are written in presentation-time order.
     */
    private fun muxNarration(
        silent: File,
        output: File,
        narration: PcmAudio,
        silentInfo: Encoded,
    ): Encoded {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(silent.absolutePath)
            val track =
                (0 until extractor.trackCount).firstOrNull { index ->
                    extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
                } ?: throw IllegalStateException("silent video has no video track")
            extractor.selectTrack(track)
            val (audioFormat, audioSamples) = encodeAudioTrack(narration)
            output.parentFile?.mkdirs()
            output.delete()
            val mediaMuxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mediaMuxer
            val videoTrack = mediaMuxer.addTrack(extractor.getTrackFormat(track))
            val audioTrack = mediaMuxer.addTrack(audioFormat)
            mediaMuxer.start()

            val capacity = maxOf(1 shl 21, extractor.sampleSize.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            val buffer = ByteBuffer.allocate(capacity)

            fun nextVideoSample(): EncodedSample? {
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) return null
                check(size <= capacity) { "compressed video sample exceeds the read buffer" }
                val bytes = ByteArray(size)
                buffer.position(0)
                buffer.get(bytes)
                val sample =
                    EncodedSample(
                        data = bytes,
                        ptsUs = extractor.sampleTime,
                        flags = extractor.sampleFlags.coerceAtLeast(0),
                    )
                extractor.advance()
                return sample
            }

            fun write(
                trackIndex: Int,
                sample: EncodedSample,
            ) {
                val info =
                    MediaCodec.BufferInfo().apply {
                        set(0, sample.data.size, sample.ptsUs, sample.flags)
                    }
                mediaMuxer.writeSampleData(trackIndex, ByteBuffer.wrap(sample.data), info)
            }

            var videoSample = nextVideoSample()
            var audioIndex = 0
            var frames = 0
            while (videoSample != null || audioIndex < audioSamples.size) {
                val audioSample = audioSamples.getOrNull(audioIndex)
                if (videoSample == null || (audioSample != null && audioSample.ptsUs <= videoSample.ptsUs)) {
                    write(audioTrack, audioSample ?: break)
                    audioIndex++
                } else {
                    write(videoTrack, videoSample)
                    frames++
                    videoSample = nextVideoSample()
                }
            }
            mediaMuxer.stop()
            return Encoded(
                width = silentInfo.width,
                height = silentInfo.height,
                frames = if (frames > 0) frames else silentInfo.frames,
                seconds = max(silentInfo.seconds, narration.durationSeconds),
            )
        } catch (e: Exception) {
            output.delete()
            throw e
        } finally {
            runCatching { extractor.release() }
            runCatching { muxer?.release() }
        }
    }

    /** Encodes PCM narration to AAC samples in memory (at most a minute of speech). */
    private fun encodeAudioTrack(pcm: PcmAudio): Pair<MediaFormat, List<EncodedSample>> {
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            val format =
                MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, pcm.sampleRate, pcm.channels).apply {
                    setInteger(MediaFormat.KEY_BIT_RATE, if (pcm.channels == 1) 96_000 else 128_000)
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
                }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            var outputFormat: MediaFormat? = null
            val samples = mutableListOf<EncodedSample>()
            var sawEnd = false

            fun drain(endOfStream: Boolean) {
                val info = MediaCodec.BufferInfo()
                while (!sawEnd) {
                    val index = codec.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
                    when {
                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> outputFormat = codec.outputFormat
                        index >= 0 -> {
                            val buffer = codec.getOutputBuffer(index)
                            if (buffer != null && info.size > 0 &&
                                info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                            ) {
                                buffer.position(info.offset)
                                val bytes = ByteArray(info.size)
                                buffer.get(bytes)
                                samples += EncodedSample(bytes, info.presentationTimeUs, 0)
                            }
                            codec.releaseOutputBuffer(index, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) sawEnd = true
                        }
                        else -> return
                    }
                }
            }

            var frame = 0
            while (frame < pcm.frameCount) {
                val count = minOf(1024, pcm.frameCount - frame)
                val bytes = ByteArray(count * pcm.channels * 2)
                val chunk = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until count * pcm.channels) {
                    chunk.putShort(pcm.samples[frame * pcm.channels + i])
                }
                val inputIndex = codec.dequeueInputBuffer(10_000)
                check(inputIndex >= 0) { "AAC encoder input buffer timed out" }
                val inputBuffer = codec.getInputBuffer(inputIndex)
                check(inputBuffer != null) { "AAC encoder input buffer unavailable" }
                inputBuffer.clear()
                inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
                inputBuffer.put(bytes)
                codec.queueInputBuffer(
                    inputIndex,
                    0,
                    bytes.size,
                    frame.toLong() * 1_000_000L / pcm.sampleRate,
                    0,
                )
                drain(false)
                frame += count
            }
            val eosIndex = codec.dequeueInputBuffer(10_000)
            check(eosIndex >= 0) { "AAC encoder end-of-stream buffer timed out" }
            codec.queueInputBuffer(
                eosIndex,
                0,
                0,
                pcm.frameCount.toLong() * 1_000_000L / pcm.sampleRate,
                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
            )
            while (!sawEnd) drain(true)
            val resolvedFormat = outputFormat ?: throw IllegalStateException("AAC encoder produced no output format")
            return resolvedFormat to samples
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }
    }

    private class MuxerSink(
        val muxer: MediaMuxer,
    ) {
        var started = false
        var trackIndex = -1

        fun drain(
            codec: MediaCodec,
            endOfStream: Boolean,
        ) {
            val info = MediaCodec.BufferInfo()
            while (true) {
                val index = codec.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        trackIndex = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        started = true
                    }
                    index >= 0 -> {
                        val outBuffer = codec.getOutputBuffer(index)
                        if (outBuffer != null && info.size > 0 && started) {
                            outBuffer.position(info.offset)
                            outBuffer.limit(info.offset + info.size)
                            muxer.writeSampleData(trackIndex, outBuffer, info)
                        }
                        codec.releaseOutputBuffer(index, false)
                        if (endOfStream && info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                    else -> return
                }
            }
        }
    }

    private fun videoFormat(
        width: Int,
        height: Int,
        colorFormat: Int,
    ): MediaFormat =
        MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFormat)
            setInteger(MediaFormat.KEY_BIT_RATE, 2_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

    private fun encodeBytes(
        output: File,
        targetW: Int,
        targetH: Int,
        plan: List<Pair<Int, Long>>,
        bitmaps: List<Bitmap>,
        colorFormat: Int,
    ): Encoded {
        val convert: (IntArray) -> ByteArray =
            if (colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar) {
                { pixels -> VideoFrames.toNv12(pixels, targetW, targetH) }
            } else {
                { pixels -> VideoFrames.toI420(pixels, targetW, targetH) }
            }
        val frames =
            bitmaps.map { bmp ->
                val pixels = IntArray(targetW * targetH)
                bmp.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
                convert(pixels)
            }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val sink = MuxerSink(muxer)
        try {
            codec.configure(videoFormat(targetW, targetH, colorFormat), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            for ((sourceIndex, ptsUs) in plan) {
                val inputIndex = codec.dequeueInputBuffer(10_000)
                check(inputIndex >= 0) { "encoder input buffer timed out" }
                val frame = frames[sourceIndex]
                val inputBuffer = codec.getInputBuffer(inputIndex)
                check(inputBuffer != null) { "encoder input buffer unavailable" }
                inputBuffer.clear()
                inputBuffer.put(frame)
                codec.queueInputBuffer(inputIndex, 0, frame.size, ptsUs, 0)
                sink.drain(codec, false)
            }
            val lastPts = plan.last().second + 1_000_000L / FPS
            val eosIndex = codec.dequeueInputBuffer(10_000)
            check(eosIndex >= 0) { "encoder end-of-stream buffer timed out" }
            codec.queueInputBuffer(eosIndex, 0, 0, lastPts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            sink.drain(codec, true)
            codec.stop()
            if (sink.started) muxer.stop()
            return Encoded(targetW, targetH, plan.size, lastPts / 1_000_000.0)
        } finally {
            runCatching { muxer.release() }
            runCatching { codec.release() }
        }
    }

    private fun encodeSurface(
        output: File,
        targetW: Int,
        targetH: Int,
        plan: List<Pair<Int, Long>>,
        bitmaps: List<Bitmap>,
    ): Encoded {
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val sink = MuxerSink(muxer)
        var surface: android.view.Surface? = null
        try {
            codec.configure(
                videoFormat(targetW, targetH, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface),
                null,
                null,
                MediaCodec.CONFIGURE_FLAG_ENCODE,
            )
            surface = codec.createInputSurface()
            codec.start()
            // Surface input timestamps come from the display clock, so pace
            // the frames in real time to land on the planned presentation times.
            val startNs = System.nanoTime()
            for ((sourceIndex, ptsUs) in plan) {
                val waitMs = ptsUs / 1_000 - (System.nanoTime() - startNs) / 1_000_000
                if (waitMs > 0) Thread.sleep(waitMs)
                val canvas = surface.lockCanvas(null)
                try {
                    canvas.drawBitmap(bitmaps[sourceIndex], 0f, 0f, null)
                } finally {
                    surface.unlockCanvasAndPost(canvas)
                }
                sink.drain(codec, false)
            }
            codec.signalEndOfInputStream()
            sink.drain(codec, true)
            val lastPts = plan.last().second + 1_000_000L / FPS
            codec.stop()
            if (sink.started) muxer.stop()
            return Encoded(targetW, targetH, plan.size, lastPts / 1_000_000.0)
        } finally {
            runCatching { surface?.release() }
            runCatching { muxer.release() }
            runCatching { codec.release() }
        }
    }

    /** Decodes one picture fitted to exactly [targetW] x [targetH] (caller recycles). */
    private fun loadFrameBitmap(
        file: File,
        targetW: Int,
        targetH: Int,
        title: String?,
        caption: String?,
    ): Bitmap {
        val bounds =
            BitmapFactory.Options().apply {
                inJustDecodeBounds = true
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        BitmapFactory.decodeFile(file.path, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "${file.name} is not a decodable image" }
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        val targetLongest = maxOf(targetW, targetH)
        while (longest / (sample * 2) >= targetLongest * 2) sample *= 2
        val opts =
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        var bmp =
            BitmapFactory.decodeFile(file.path, opts)
                ?: throw IllegalArgumentException("could not decode ${file.name}")
        if (bmp.width != targetW || bmp.height != targetH) {
            val scaled = Bitmap.createScaledBitmap(bmp, targetW, targetH, true)
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        if (!title.isNullOrBlank() || !caption.isNullOrBlank()) {
            val copy = bmp.copy(Bitmap.Config.ARGB_8888, true) ?: bmp
            drawOverlay(copy, title, caption)
            if (copy !== bmp) bmp.recycle()
            bmp = copy
        }
        return bmp
    }

    private fun drawOverlay(
        bitmap: Bitmap,
        title: String?,
        caption: String?,
    ) {
        val canvas = Canvas(bitmap)
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        if (!title.isNullOrBlank()) {
            val paint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = minOf(w, h) * 0.07f
                    typeface = Typeface.DEFAULT_BOLD
                    setShadowLayer(6f, 0f, 2f, Color.BLACK)
                }
            val textWidth = paint.measureText(title)
            canvas.drawText(title, ((w - textWidth) / 2).coerceAtLeast(8f), h * 0.12f, paint)
        }
        if (!caption.isNullOrBlank()) {
            val barH = maxOf(36f, h * 0.12f)
            val bg = Paint().apply { color = Color.argb(170, 0, 0, 0) }
            canvas.drawRect(0f, h - barH, w, h, bg)
            val paint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = barH * 0.5f
                }
            val textWidth = paint.measureText(caption)
            canvas.drawText(caption, ((w - textWidth) / 2).coerceAtLeast(8f), h - barH / 2 + barH * 0.18f, paint)
        }
    }

    private companion object {
        const val FPS = 30
        const val MAX_INPUTS = 20
        const val MAX_TOTAL_SECONDS = 60.0
        const val MAX_NARRATION_CHARS = 1_500
        const val NARRATION_TAIL_SECONDS = 0.25
    }
}
