package dev.clavent.tools.media

import java.net.URLEncoder
import java.util.Base64

/** What came back from a [MediaEnd]: the file, or a job to ask about. */
sealed interface MediaEndReply {
    class Ready(
        val bytes: ByteArray,
        val tokens: Long,
    ) : MediaEndReply

    data class Working(
        val jobId: String,
        val state: String,
    ) : MediaEndReply
}

/** The provider said the job itself failed, so asking again is no use. */
class MediaEndFailed(
    message: String,
) : IllegalStateException(message)

/** Sends a prompt to a [MediaEnd] and reads what comes back. Blocking; call it off the main thread. */
class MediaEndRun(
    private val http: MediaHttp,
) {
    fun start(
        end: MediaEnd,
        key: String,
        model: String,
        prompt: String,
        seconds: Int? = null,
    ): MediaEndReply {
        require(MODEL.matches(model) && ".." !in model) { "\"$model\" is not a model id" }
        val body = filled(end.body, prompt, model, seconds).toString()
        val reply = http.send("POST", end.url.replace("{model}", model), headers(end, key), body)
        check(reply.code in OK) { "HTTP ${reply.code} from ${hostOf(end.url)}: ${reply.text.take(SHOWN)}" }
        val file = if (reply.code == ACCEPTED) null else textAt(reply.text, end.result)
        if (file != null) return MediaEndReply.Ready(bytesOf(file), mediaUsageTokens(reply.text))
        val id = end.job?.let { jobId(it, reply) }
        checkNotNull(id) {
            "the reply (HTTP ${reply.code}) holds nothing at \"${end.job?.id ?: end.result}\": ${reply.text.take(SHOWN)}"
        }
        return MediaEndReply.Working(id, "running")
    }

    fun ask(
        end: MediaEnd,
        key: String,
        jobId: String,
    ): MediaEndReply {
        val job = checkNotNull(end.job) { "this address has no job to ask about" }
        val reply = http.send("GET", withId(job.url, jobId), headers(end, key), null)
        check(reply.code in OK) { "HTTP ${reply.code} while asking about the job: ${reply.text.take(SHOWN)}" }
        val state = job.state?.let { textAt(reply.text, it)?.lowercase() }
        val failed = state != null && job.failed.any { it.equals(state, ignoreCase = true) }
        if (failed) throw MediaEndFailed(MediaVideoResponse.errorText(reply.text) ?: "the provider says \"$state\"")
        val ready = if (job.state == null) reply.code != ACCEPTED else job.done.any { it.equals(state, ignoreCase = true) }
        if (!ready) return MediaEndReply.Working(jobId, state ?: "running")
        val file = textAt(reply.text, end.result)
        val bytes =
            when {
                file != null -> bytesOf(file)
                job.file != null -> http.getBytes(withId(job.file, jobId), headers(end, key))
                else -> error("the job is ready but its reply holds nothing at \"${end.result}\": ${reply.text.take(SHOWN)}")
            }
        return MediaEndReply.Ready(bytes, mediaUsageTokens(reply.text))
    }

    /** [start], then [ask] every [everyMs] until the file is there or [waitMs] is over. */
    fun make(
        end: MediaEnd,
        key: String,
        model: String,
        prompt: String,
        everyMs: Long = EVERY_MS,
        waitMs: Long = WAIT_MS,
    ): MediaEndReply.Ready {
        var reply = start(end, key, model, prompt)
        val until = System.currentTimeMillis() + waitMs
        while (reply is MediaEndReply.Working) {
            check(System.currentTimeMillis() < until) { "still \"${(reply as MediaEndReply.Working).state}\" after ${waitMs / 1_000} seconds" }
            Thread.sleep(everyMs.coerceAtLeast(1))
            reply = ask(end, key, (reply as MediaEndReply.Working).jobId)
        }
        return reply as MediaEndReply.Ready
    }

    private fun headers(
        end: MediaEnd,
        key: String,
    ): Map<String, String> {
        val bearer = end.keyHeader.equals(MediaEnd.BEARER, ignoreCase = true)
        return end.headers + mapOf("Accept" to "application/json", end.keyHeader to if (bearer) "Bearer $key" else key)
    }

    private fun jobId(
        job: MediaEndJob,
        reply: MediaReply,
    ): String? =
        if (job.id.startsWith(FROM_HEADER)) {
            reply.headers[job.id.removePrefix(FROM_HEADER).lowercase()]?.takeIf { it.isNotBlank() }
        } else {
            textAt(reply.text, job.id)
        }

    private fun withId(
        url: String,
        id: String,
    ) = url.replace("{id}", URLEncoder.encode(id, "UTF-8"))

    /** The file itself: written out as base64 or a data: URI, or behind an address (fetched without the key). */
    private fun bytesOf(file: String): ByteArray =
        when {
            file.startsWith("https://") -> http.getBytes(file)
            file.startsWith("http://") -> error("the provider gave an address without https, which I do not open")
            else -> {
                val text = if (file.startsWith("data:")) file.substringAfter(',') else file
                val bytes = runCatching { Base64.getMimeDecoder().decode(text) }.getOrNull()
                checkNotNull(bytes?.takeIf { it.isNotEmpty() }) { "what the reply holds there is not a file" }
            }
        }

    private companion object {
        val OK = 200..299
        const val ACCEPTED = 202
        const val SHOWN = 400
        const val EVERY_MS = 3_000L
        const val WAIT_MS = 120_000L
        val MODEL = Regex("[A-Za-z0-9][A-Za-z0-9._:/@+-]{0,199}")
    }
}
