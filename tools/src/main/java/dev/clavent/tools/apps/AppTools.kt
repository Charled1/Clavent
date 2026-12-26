package dev.clavent.tools.apps

import android.app.ActivityOptions
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.clavent.browser.BrowserCommand
import dev.clavent.browser.BrowserNavigationPolicy
import dev.clavent.browser.BrowserRead
import dev.clavent.browser.BrowserScripts
import dev.clavent.browser.BrowserStore
import dev.clavent.diag.DiagLog
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SchemaBuilder
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verify
import dev.clavent.mcp.schema
import dev.clavent.mcp.untrusted
import dev.clavent.policy.Hardline
import dev.clavent.tools.R
import dev.clavent.tools.screen.AgentScreen
import dev.clavent.tools.screen.OutwardApproval
import dev.clavent.tools.screen.PhoneAccessibilityService
import dev.clavent.tools.screen.ScreenSession
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

// InstalledApps lives in :tools (tools/apps/InstalledApps.kt, G2/A1); same package, no import needed.

private abstract class AppTool(
    override val name: String,
    override val risk: Risk,
    override val needsUnlock: Boolean,
    override val description: String,
    build: SchemaBuilder.() -> Unit,
) : PhoneTool {
    private val built = schema(build)
    override val inputSchema: JsonObject = built.first
    override val group = "apps"

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ) = run(Args(args, built.second))

    abstract suspend fun run(args: Args): ToolResult
}

fun appTools(
    context: Context,
    apps: InstalledApps,
    session: ScreenSession,
    agent: AgentScreen? = null,
    // G2/A1 seam: BrowserActivity (a WebView UI) stays in :app; the registry builds its intent.
    browserIntent: (Context, String, Int) -> Intent,
): List<PhoneTool> =
    listOf(
        object : AppTool(
            "app_list",
            Risk.READ,
            false,
            "List installed apps that can be opened (label and package name). Optional query filters by name.\nPolicy: read runs directly.",
            { string("query", "Filter by label or package (substring)") },
        ) {
            override suspend fun run(args: Args): ToolResult {
                val q = args.str("query")
                val list = apps.launchable().filter { q == null || it.label.contains(q, true) || it.packageName.contains(q, true) }
                if (list.isEmpty()) return ToolResult("No matching apps.", Effect.NO_CHANGE)
                return ToolResult(list.joinToString("\n") { "${it.label} — ${it.packageName}" }, Effect.NO_CHANGE)
            }
        },
        object : AppTool(
            "app_open",
            Risk.WRITE,
            true,
            "Open an app by name or package, or open a link/deep link (uri). Deep links are faster and more reliable than tapping " +
                "through screens, e.g. https://wa.me/905xxxxxxxxx?text=... opens a WhatsApp chat " +
                "with the text filled in (it does not send). If the user is currently looking at that app, it stays on " +
                "their screen and you work there; otherwise it opens on the background screen. " +
                "Returns the screen afterwards when the accessibility service is on.\nPolicy: may ask; needs unlock.",
            {
                string("name", "App label or what it is, e.g. WhatsApp, calculator")
                string("package", "Package name, e.g. com.whatsapp")
                string("uri", "Link or deep link to open (https:, tel:, geo:, mailto:, app schemes)")
            },
        ) {
            override suspend fun run(args: Args): ToolResult {
                val uri = args.str("uri")
                val pkg = args.str("package")
                val name = args.str("name")
                val target = pkg ?: name?.let { apps.find(it)?.packageName }
                // Said before anything opens: it is the name that is unknown, not an argument that is missing.
                if (uri == null && target == null && name != null) return ToolResult(apps.notFound(name), Effect.FAILED)
                // Claude Phone itself never goes to the background screen: it has no focus there and Android reports an ANR.
                if (agent != null && (uri != null || target != context.packageName)) {
                    val ok =
                        when {
                            uri != null -> agent.openUri(uri, pkg)
                            target != null -> agent.launchPackage(target)
                            else -> throw ToolArgumentException("Give name, package or uri")
                        }
                    if (ok) {
                        // Where it actually ended up: an app the user was looking at stays on their screen (M-16).
                        val where =
                            if (agent.lastStartOnUserScreen) {
                                "on the user's screen (they were looking at it)"
                            } else {
                                "on the background screen (the user does not see it)"
                            }
                        val done = "Opened ${uri ?: target} $where"
                        val service = PhoneAccessibilityService.instance
                        // O-4: the launch already happened, so return either way; falling through
                        // would open the same target again on the user's screen.
                        return if (service != null) {
                            session.after(service, null, done) {
                                Verify.foreground(target, it.packageName)
                            }
                        } else {
                            ToolResult("$done. (Accessibility service is off, so the screen cannot be read.)", Effect.CHANGED)
                        }
                    }
                    // Background display unavailable: fall through to the user's screen and say so.
                    DiagLog.log("apps", "background start failed, using main screen: ${agent.lastError.value}")
                }
                val intent =
                    when {
                        uri != null -> Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply { pkg?.let(::setPackage) }
                        pkg != null ->
                            context.packageManager.getLaunchIntentForPackage(pkg)
                                ?: return ToolResult("$pkg is not installed or has no launcher screen. Use app_list.", Effect.FAILED)
                        target != null ->
                            context.packageManager.getLaunchIntentForPackage(target)
                                ?: return ToolResult(apps.notFound(name.orEmpty()), Effect.FAILED)
                        else -> throw ToolArgumentException("Give name, package or uri")
                    }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val service = PhoneAccessibilityService.instance
                val before = service?.let { session.read(it) }
                try {
                    context.startActivity(intent)
                } catch (e: ActivityNotFoundException) {
                    return ToolResult("Nothing on the phone can open this (${uri ?: pkg ?: name}).", Effect.FAILED)
                }
                val done = "Opened ${uri ?: pkg ?: name}"
                return if (service != null) {
                    session.after(service, before, done) { Verify.foreground(target, it.packageName) }
                } else {
                    ToolResult("$done. (Accessibility service is off, so the screen cannot be read.)", Effect.CHANGED)
                }
            }
        },
        object : AppTool(
            "browser_read",
            Risk.READ,
            false,
            "Read the page browser_open opened (pass its tab_id; default the last one) as bounded URL/title/text " +
                "data, fresh from the live page after it finished loading. No cookies or credentials are returned. " +
                "If that tab never loaded or another page replaced it, the result is MISMATCH with both URLs: do not " +
                "use the shown page as the answer. The text ends with a Form fields section: current visible field " +
                "values (secrets hidden), so a browser_fill can be verified. If the page is a CAPTCHA, 403/429 or " +
                "Cloudflare challenge, the result is TAKEOVER_REQUIRED: use screen_handoff so the user can complete " +
                "it.\nPolicy: read runs directly.",
            {
                integer("maxChars", "Maximum page text characters (1000-20000)")
                integer("tab_id", "tab_id returned by browser_open (default: the last opened page)")
            },
        ) {
            override suspend fun run(args: Args): ToolResult {
                val page =
                    when (val read = BrowserStore.read(args.int("tab_id"), READ_WAIT_MS)) {
                        is BrowserRead.Page -> read.page
                        BrowserRead.NoPage ->
                            return ToolResult("No embedded browser page is open. Use browser_open first.", Effect.FAILED)
                        is BrowserRead.Mismatch ->
                            return ToolResult(
                                "MISMATCH: tab_id ${read.tabId} (${read.requestedUrl}) did not load; the browser shows " +
                                    "${read.shownUrl ?: "no page"}. Open the URL again with browser_open, or use web_fetch.",
                                Effect.FAILED,
                            )
                    }
                val maxChars = (args.int("maxChars") ?: 8_000).coerceIn(1_000, 20_000)
                // The Form fields section goes after the bounded text, so a long page cannot crowd it out.
                val pageText =
                    BrowserScripts.withFormFields(
                        page.text.take(maxChars),
                        page.formFields,
                    )
                val payload =
                    buildJsonObject {
                        put("tab_id", page.tabId)
                        put("url", page.url)
                        put("title", page.title)
                        put("text", pageText)
                        put("loading", page.loading)
                        put("blocked", page.blocked)
                        put("user_paused", page.pausedByUser)
                        page.httpStatus?.let { put("httpStatus", it) }
                        page.retryAfterMs?.let { put("retryAfterMs", it) }
                    }.toString()
                return if (page.blocked || page.pausedByUser) {
                    ToolResult("TAKEOVER_REQUIRED\n" + untrusted("web", payload), Effect.NEEDS_USER)
                } else {
                    ToolResult(untrusted("web", payload), Effect.NO_CHANGE)
                }
            }
        },
        object : AppTool(
            "browser_click",
            Risk.SENSITIVE,
            true,
            "Click the one visible link or button whose text exactly matches `text` (case-insensitive). Fails when " +
                "nothing or several elements match, or the element is disabled. The refreshed page text comes back " +
                "with the result; read it before continuing. A control that sends, posts, pays or deletes asks the user first." +
                "\nPolicy: may ask; needs unlock.",
            {
                string("text", "Visible text of the element to click", required = true)
                integer("tab_id", "tab_id returned by browser_open (default: the last opened page)")
            },
        ) {
            override suspend fun execute(
                args: JsonObject,
                ctx: ToolContext,
            ): ToolResult {
                val text = (args["text"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
                val site = BrowserStore.snapshot?.url.orEmpty().substringAfter("://").substringBefore('/')
                val asks = Hardline.isOutward(text, null)
                val title = context.getString(R.string.web_ask_title, text.take(ASKED_CHARS))
                if (asks && !OutwardApproval.ask(ctx, title, context.getString(R.string.web_ask_detail, site, text.take(ASKED_CHARS)))) {
                    return ToolResult("The user declined this click.", Effect.NEEDS_USER)
                }
                return super.execute(args, ctx)
            }

            override suspend fun run(args: Args): ToolResult {
                val text = args.reqStr("text").trim()
                if (text.isBlank()) throw ToolArgumentException("text is required")
                return runBrowserCommand(args) { target -> BrowserCommand.ClickText(target, text) }
            }
        },
        object : AppTool(
            "browser_fill",
            Risk.SENSITIVE,
            true,
            "Fill the one text field whose label, placeholder, name or id contains `label` with `value` (max 2000 " +
                "characters). Password and file fields are never filled. Fails when nothing or several fields match. " +
                "The refreshed page text comes back with the result.\nPolicy: always asks on the phone; needs unlock.",
            {
                string("label", "Label, placeholder, name or id fragment of the field", required = true)
                string("value", "Text to put in the field", required = true)
                integer("tab_id", "tab_id returned by browser_open (default: the last opened page)")
            },
        ) {
            override suspend fun run(args: Args): ToolResult {
                val label = args.reqStr("label").trim()
                if (label.isBlank()) throw ToolArgumentException("label is required")
                val value = args.reqStr("value")
                if (value.length > 2_000) throw ToolArgumentException("value is too long (max 2000 characters)")
                return runBrowserCommand(args) { target -> BrowserCommand.FillField(target, label, value) }
            }
        },
        object : AppTool(
            "browser_open",
            Risk.WRITE,
            true,
            "Open a URL in the built-in browser (desktop mode; the user's logins persist there). Prefer this over app_open " +
                "with a web link when a full desktop page is needed. Google refuses sign-in here: for a page behind the user's " +
                "Google or other account use app_open with uri and package com.android.chrome, then the screen tools: that is their " +
                "own Chrome. If it shows a sign-in page, screen_handoff it; never type a password or a code. With background mode on, the page " +
                "opens on the background screen; read the loaded DOM with browser_read, or use screen_read/screen_ocr." +
                "\nPolicy: may ask; needs unlock.",
            { string("uri", "Full https URL") },
        ) {
            override suspend fun run(args: Args): ToolResult {
                val uri =
                    BrowserNavigationPolicy.canonicalHttpUrl(args.reqStr("uri"))
                        ?: throw ToolArgumentException("uri must be a full http(s) URL")
                val tab = BrowserStore.request(uri).also { registerBrowserTurn() }
                if (agent != null) {
                    // Our own activity is not exported, so the shell cannot start it; the app launches it on the
                    // background display itself (same-app activities may choose their display).
                    val displayId = agent.ensure()
                    if (displayId != null) {
                        val intent = browserIntent(context, uri, tab)
                        val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
                        val launched = runCatching { context.startActivity(intent, options.toBundle()) }.isSuccess
                        agent.refresh(force = true)
                        if (launched) {
                            val service = PhoneAccessibilityService.instance
                            // O-4: the page already opened in the background; return either way.
                            // Falling through would open the same URL again on the user's screen.
                            return if (service != null) {
                                session.after(service, null, "Opened the browser on the background screen: $uri (tab_id $tab; read it with browser_read)")
                            } else {
                                ToolResult(
                                    "Opened the browser on the background screen: $uri (tab_id $tab; accessibility service is off, so the screen cannot be read; read it with browser_read)",
                                    Effect.CHANGED,
                                )
                            }
                        }
                        DiagLog.log("apps", "browser background start failed; using the user's screen")
                    }
                }
                val service = PhoneAccessibilityService.instance
                val before = service?.let { session.read(it) }
                context.startActivity(browserIntent(context, uri, tab))
                val done = "Opened the browser on your screen: $uri (tab_id $tab; the user can sign in there)"
                return if (service != null) {
                    session.after(service, before, done)
                } else {
                    ToolResult("$done. (Accessibility service is off.)", Effect.CHANGED)
                }
            }
        },
    )

/** browser_read waits this long for the opened tab to appear and finish loading (A1, R5). */
private const val READ_WAIT_MS = 15_000L

/** A control's text on the approval card. */
private const val ASKED_CHARS = 80

/** browser_click/browser_fill wait this long for the page to answer (U1b). */
private const val COMMAND_WAIT_MS = 15_000L

/** Runs one controlled browser command (U1b) and reports the outcome with the refreshed page text. */
private suspend fun runBrowserCommand(
    args: Args,
    make: (Int) -> BrowserCommand,
): ToolResult {
    registerBrowserTurn()
    val target =
        args.int("tab_id") ?: BrowserStore.snapshot?.tabId
            ?: return ToolResult("No embedded browser page is open. Use browser_open first.", Effect.FAILED)
    val command = make(target)
    val id = BrowserStore.requestCommand(command)
    if (id < 0) {
        val page = BrowserStore.snapshot
        return if (page?.pausedByUser == true) {
            ToolResult(
                "TAKEOVER_REQUIRED\nThe user is interacting with this page; wait for them to resume it in the browser.",
                Effect.NEEDS_USER,
            )
        } else {
            ToolResult("No page with tab_id $target is open. Use browser_open first.", Effect.FAILED)
        }
    }
    val outcome =
        BrowserStore.awaitCommand(id, COMMAND_WAIT_MS)
            ?: return ToolResult("The page did not answer the command in time.", Effect.FAILED)
    if (outcome == BrowserStore.PAUSED_OUTCOME) {
        return ToolResult(
            "TAKEOVER_REQUIRED\nThe user is interacting with this page; wait for them to resume it in the browser.",
            Effect.NEEDS_USER,
        )
    }
    val fresh = BrowserStore.read(target, 3_000)
    val pageText =
        (fresh as? BrowserRead.Page)?.page?.let { page ->
            BrowserScripts.withFormFields(page.text.take(4_000), page.formFields)
        } ?: ""
    val ok = outcome.endsWith(":ok")
    val verb = if (command is BrowserCommand.ClickText) "click" else "fill"
    val verdict = if (ok) "$verb done ($outcome)" else "$verb did not run ($outcome)"
    return ToolResult(
        "$verdict\n" + untrusted("web", pageText),
        if (ok) Effect.CHANGED else Effect.FAILED,
    )
}

/**
 * The browser this call opened or drove is registered under the owning turn, so the turn's end finishes
 * it (TurnResources): a page left running in the background after the task kept heating the phone.
 */
private suspend fun registerBrowserTurn() {
    val turn = dev.clavent.mcp.TurnResources.turnKey(currentCoroutineContext())
    dev.clavent.mcp.TurnResources.shared.register(
        turn,
        BrowserStore.RESOURCE_NAME,
        BrowserStore::requestAgentClose,
    )
}
