package dev.clavent.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.clavent.ClaventApp
import dev.clavent.mcp.ToolRegistry
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.Approvals
import dev.clavent.policy.TaskCalls
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.shizuku.ShizukuState
import dev.clavent.tools.screen.PhoneAccessibilityService
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * ADR-0127: a page in the device's real Chrome, opened, read, filled and tapped with the tools the agent has.
 * Needs Shizuku; the page is served by the test itself.
 */
@RunWith(AndroidJUnit4::class)
class ChromeOnTheAgentScreenTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ClaventApp
    private val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
    private val asked = mutableListOf<String>()

    private val approvals =
        object : Approvals {
            override suspend fun request(
                tool: String,
                title: String,
                detail: String,
            ): Boolean {
                asked += "$tool: $title $detail"
                return "Gönder" !in title + detail
            }
        }
    private val handler by lazy { ToolRegistry.handler(app, approvals, agent = app.agentScreen) }

    @Before fun serve() {
        assumeTrue("Shizuku is not running or not allowed", ShizukuShell.refresh() == ShizukuState.READY)
        // Starting a test stops the app, and Android then leaves its service off until it is switched again.
        val service = "${app.packageName}/${PhoneAccessibilityService::class.java.name}"
        val list = "settings put secure enabled_accessibility_services"
        runBlocking { ShizukuShell.exec("$list null; sleep 1; $list $service; settings put secure accessibility_enabled 1", 10_000) }
        repeat(20) { if (PhoneAccessibilityService.instance == null) Thread.sleep(500) }
        assumeTrue("the accessibility service is off", PhoneAccessibilityService.instance != null)
        thread(isDaemon = true) {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { s ->
                        s.getInputStream().bufferedReader().readLine()
                        val body = PAGE.toByteArray()
                        val head = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                        s.getOutputStream().write(head.toByteArray() + body)
                    }
                }
            }
        }
    }

    @After fun close() = server.close()

    private fun call(
        name: String,
        vararg args: Pair<String, String>,
    ): ToolResult =
        runBlocking { handler.call(name, JsonObject(args.associate { it.first to JsonPrimitive(it.second) })) }
            .also { println("ChromeTest $name ${it.effect}: ${it.text.take(700)}") }

    private fun reads(word: String): Boolean =
        (1..12).any {
            val there = word in call("screen_read").text
            if (!there) Thread.sleep(700)
            there
        }

    /** Inside a running task, as the background screen closes by itself when nobody works on it. */
    @Test fun theAgentWorksInChrome() =
        TaskCalls.shared.task {
            call("app_open", "uri" to "http://127.0.0.1:${server.localPort}/", "package" to "com.android.chrome")
            assertTrue("the page is read", reads("Deneme sayfası"))
            call("screen_tap", "text" to "Devamı")
            assertTrue("a tap reaches the page", reads("Devamı açıldı"))
            call("screen_tap", "text" to "Gönder")
            assertFalse("a sending control waits for the user: $asked", "Gönderildi" in call("screen_read").text)
            assertTrue(asked.toString(), asked.any { "Gönder" in it })
        }

    private companion object {
        const val PAGE =
            "<!doctype html><meta name=viewport content='width=device-width'><title>Deneme</title><h1>Deneme sayfası</h1>" +
                "<button onclick=\"d.textContent='Devamı açıldı'\">Devamı</button><p id=d></p>" +
                "<button onclick=\"g.textContent='Gönderildi'\">Gönder</button><p id=g></p>"
    }
}
