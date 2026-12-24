package dev.clavent.owntool

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import dev.clavent.tools.own.OwnAnswer
import dev.clavent.tools.own.OwnAsk
import dev.clavent.tools.own.OwnEnd
import dev.clavent.tools.own.OwnJob
import dev.clavent.tools.own.OwnSandbox
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** One line from the box, read the same way on every path; anything unreadable is an end with a reason. */
internal sealed interface BoxLine {
    data class Ask(val id: Long, val ask: OwnAsk) : BoxLine

    data class End(val end: OwnEnd) : BoxLine

    companion object {
        fun of(text: String): BoxLine {
            val o = runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: return broken()
            val kind = o.text("ask")
            return when (kind) {
                "read", "write" -> {
                    val args = o["args"] as? JsonObject ?: return broken()
                    Ask((o["id"] as? JsonPrimitive)?.longOrNull ?: 0, OwnAsk(kind == "write", o.text("tool"), args))
                }
                "end" -> End(end(o))
                else -> broken()
            }
        }

        private fun end(o: JsonObject): OwnEnd {
            val ok = (o["ok"] as? JsonPrimitive)?.booleanOrNull == true
            val output: JsonElement? = o["output"].takeUnless { it is JsonNull }
            return if (ok && output != null) OwnEnd.Done(output) else OwnEnd.Failed(o.text("why"))
        }

        private fun broken() = End(OwnEnd.Failed("the box said something unreadable"))

        private fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
    }
}

internal fun boxJob(job: OwnJob): String =
    buildJsonObject {
        putJsonObject("job") {
            put("code", job.code)
            put("check", job.check)
            put("input", job.input)
        }
    }.toString()

internal fun boxAnswer(
    id: Long,
    answer: OwnAnswer,
): String =
    buildJsonObject {
        put("id", id)
        val text = answer.text
        if (text != null) put("text", text) else put("why", answer.why)
    }.toString()

/**
 * The real [OwnSandbox]: binds [OwnToolService], hands it the job and answers what the code asks. Leaving, for whatever
 * reason, unbinds the service, which ends its process and any code still running in it.
 */
class AndroidOwnSandbox(context: Context) : OwnSandbox {
    private val app = context.applicationContext

    override suspend fun run(
        job: OwnJob,
        ask: suspend (OwnAsk) -> OwnAnswer,
    ): OwnEnd {
        val link = Link()
        try {
            val intent = Intent(app, OwnToolService::class.java)
            val bound = withContext(Dispatchers.Main) { app.bindService(intent, link, Context.BIND_AUTO_CREATE) }
            if (!bound) return OwnEnd.Failed("the box could not be opened")
            for (event in link.events) {
                when (event) {
                    is Event.Open -> if (!event.box.tell(OwnToolService.START, boxJob(job), link.replies)) return GONE
                    is Event.Said ->
                        when (val line = BoxLine.of(event.text)) {
                            is BoxLine.End -> return line.end
                            is BoxLine.Ask -> {
                                val answer = ask(line.ask)
                                if (!line.ask.write && link.box?.tell(OwnToolService.ANSWER, boxAnswer(line.id, answer), link.replies) != true) return GONE
                            }
                        }
                    Event.Lost -> return GONE
                }
            }
            return GONE
        } finally {
            withContext(NonCancellable) {
                withContext(Dispatchers.Main) { runCatching { app.unbindService(link) } }
                // A run that starts while the old process is still ending counts as a crash, and Android holds it back for seconds.
                if (link.box != null) withTimeoutOrNull(CLOSING_MS) { link.closed.await() }
            }
        }
    }

    private sealed interface Event {
        class Open(val box: Messenger) : Event

        class Said(val text: String) : Event

        data object Lost : Event
    }

    private class Link : ServiceConnection {
        /** Unlimited: the box waits for an answer before it can ask much, and the desk ends a run that asks too often. */
        val events = Channel<Event>(Channel.UNLIMITED)
        var box: Messenger? = null
            private set
        val closed = CompletableDeferred<Unit>()
        val replies =
            Messenger(
                object : Handler(Looper.getMainLooper()) {
                    override fun handleMessage(msg: Message) {
                        msg.data.getString(OwnToolService.TEXT)?.let { events.trySend(Event.Said(it)) }
                    }
                },
            )

        override fun onServiceConnected(
            name: ComponentName?,
            service: IBinder?,
        ) {
            runCatching { service?.linkToDeath({ closed.complete(Unit) }, 0) }.onFailure { closed.complete(Unit) }
            val opened = Messenger(service).also { box = it }
            events.trySend(Event.Open(opened))
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            events.trySend(Event.Lost)
        }

        override fun onNullBinding(name: ComponentName?) {
            events.trySend(Event.Lost)
        }
    }

    private companion object {
        const val CLOSING_MS = 3_000L
        val GONE = OwnEnd.Failed("the box closed before the tool was done")

        fun Messenger.tell(
            what: Int,
            text: String,
            replies: Messenger,
        ): Boolean = runCatching { send(OwnToolService.message(what, text).apply { replyTo = replies }) }.isSuccess
    }
}
