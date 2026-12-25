package dev.clavent.siteapi

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.UUID

/**
 * ADR-0102 §1: the real [PageProbe]. The page is loaded by [SiteProbeService] in a process of its own; the answer comes
 * back through a file in the cache, because a page is larger than a message may be. One page at a time.
 */
class AndroidPageProbe(
    context: Context,
) : PageProbe {
    private val app = context.applicationContext
    private val turn = Mutex()

    override suspend fun load(pageUrl: String): ProbeOutcome =
        turn.withLock {
            val folder = File(app.cacheDir, "siteprobe").apply { mkdirs() }
            val out = File(folder, UUID.randomUUID().toString())
            val answered = CompletableDeferred<Boolean>()
            val link = Link(pageUrl, out, answered)
            try {
                val bound =
                    withContext(Dispatchers.Main) { app.bindService(Intent(app, SiteProbeService::class.java), link, Context.BIND_AUTO_CREATE) }
                val done = bound && withTimeout(TOTAL_MS) { answered.await() }
                if (done) withContext(Dispatchers.IO) { read(out.readText()) } else ProbeOutcome.Failed("the page could not be opened")
            } catch (e: TimeoutCancellationException) {
                ProbeOutcome.Failed("the page did not finish loading in time")
            } finally {
                // Unbinding ends the process; what it could not write down is gone with it.
                runCatching { app.unbindService(link) }
                out.delete()
            }
        }

    private class Link(
        private val url: String,
        private val out: File,
        private val answered: CompletableDeferred<Boolean>,
    ) : ServiceConnection {
        private val replies =
            Messenger(
                object : Handler(Looper.getMainLooper()) {
                    override fun handleMessage(msg: Message) {
                        answered.complete(msg.what == SiteProbeService.DONE)
                    }
                },
            )

        override fun onServiceConnected(
            name: ComponentName?,
            service: IBinder?,
        ) {
            val ask =
                Message.obtain().apply {
                    data =
                        Bundle().apply {
                            putString(SiteProbeService.URL, url)
                            putString(SiteProbeService.OUT, out.path)
                        }
                    replyTo = replies
                }
            runCatching { Messenger(service).send(ask) }.onFailure { answered.complete(false) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            answered.complete(false)
        }

        override fun onNullBinding(name: ComponentName?) {
            answered.complete(false)
        }
    }

    internal companion object {
        private const val TOTAL_MS = 30_000L

        fun read(text: String): ProbeOutcome {
            val page = runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: return ProbeOutcome.Failed("the page could not be read")
            page["error"]?.let { return ProbeOutcome.Failed(it.jsonPrimitive.content) }

            fun field(name: String) = page[name]?.jsonPrimitive?.content.orEmpty()
            return ProbeOutcome.Loaded(
                PageEvidence(
                    finalUrl = field("url"),
                    status = page["status"]?.jsonPrimitive?.intOrNull,
                    title = field("title"),
                    html = field("html"),
                    resourceUrls = (page["resources"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty(),
                ),
            )
        }
    }
}
