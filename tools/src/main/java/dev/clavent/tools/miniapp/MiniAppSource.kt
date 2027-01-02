package dev.clavent.tools.miniapp

import dev.clavent.brain.MiniAnswer
import dev.clavent.brain.MiniEngine
import dev.clavent.brain.MiniEvent
import dev.clavent.brain.MiniPart
import dev.clavent.brain.MiniWant
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import dev.clavent.tools.workspace.WorkspaceGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

/** The source of a light mini app: it runs on Clavent's own small engine, with no browser page behind it. */
const val MINI_SOURCE = "app.mini"

/** Null when [file] opens on the engine; otherwise the line and what is wrong there. */
internal fun miniSourceProblem(file: File): String? =
    when {
        file.length() > MiniEngine.MAX_SOURCE -> "$MINI_SOURCE is larger than ${MiniEngine.MAX_SOURCE} bytes"
        !MiniEngine.available -> null
        else -> (MiniEngine.run(file.readText(), "", MiniEvent.Open) as? MiniAnswer.Broken)?.let { "$MINI_SOURCE does not open: ${it.why}" }
    }

/** The page in words, the way the agent reads it. */
internal fun miniPageText(page: MiniAnswer.Page): String = (page.parts.map(::partText) + page.wants.map(::wantText)).joinToString("\n").ifEmpty { "(empty page)" }

private fun partText(part: MiniPart): String =
    when (part) {
        is MiniPart.Title -> "# ${part.text}"
        is MiniPart.Text -> part.text
        is MiniPart.Big -> "** ${part.text} **"
        is MiniPart.Bar -> "bar ${part.value} of ${part.of}"
        is MiniPart.Button -> "[${part.text}]"
        is MiniPart.Check -> "(${if (part.on) "x" else " "}) ${part.text}"
        is MiniPart.Field -> "${part.text}: <${part.value}>"
        MiniPart.Draw -> "(drawing)"
    }

private fun wantText(want: MiniWant) = "asks for ${want.tool} ${want.args}"

internal fun miniSourceTools(workspaceApps: File): List<PhoneTool> = listOf(MiniAppGuideTool(), MiniAppTryTool(workspaceApps))

internal class MiniAppGuideTool :
    SimpleTool(
        name = "miniapp_guide",
        risk = Risk.READ,
        group = "miniapp",
        description = "How to write a light mini app or a small game: the language of app.mini in one page. Read it before writing one.\nPolicy: runs directly.",
    ) {
    override suspend fun run(
        args: Args,
        ctx: ToolContext,
    ): ToolResult = ToolResult(GUIDE, Effect.NO_CHANGE)
}

internal class MiniAppTryTool(private val workspaceApps: File) :
    SimpleTool(
        name = "miniapp_try",
        risk = Risk.READ,
        group = "miniapp",
        description =
            """
            Runs app.mini from a folder under workspace/apps without installing it and tells what its page shows, after touching
            the given buttons in order. Nothing is kept and no phone tool is called. Use it until the app does what was asked,
            then miniapp_install.
            Policy: runs directly.
            """.trimIndent(),
        build = {
            string("source", "Folder under workspace/apps holding app.mini", required = true)
            stringArray("touch", "Labels to touch in order; for a field write Label=what is typed")
        },
    ) {
    override suspend fun run(
        args: Args,
        ctx: ToolContext,
    ): ToolResult =
        withContext(Dispatchers.IO) {
            val source = args.str("source").orEmpty()
            val dir = runCatching { WorkspaceGuard.resolveInWorkspace(workspaceApps, source) }.getOrNull()
            val file = dir?.let { File(it, MINI_SOURCE) }
            when {
                file == null || !file.isFile || file.canonicalFile.parentFile != dir -> failed("no $MINI_SOURCE in workspace/apps/$source")
                file.length() > MiniEngine.MAX_SOURCE -> failed("$MINI_SOURCE is larger than ${MiniEngine.MAX_SOURCE} bytes")
                else -> play(file.readText(), args.jsonArray("touch").orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
            }
        }

    private fun play(
        source: String,
        touches: List<String>,
    ): ToolResult {
        var answer = MiniEngine.run(source, "", MiniEvent.Open)
        for (touch in touches.take(MAX_TOUCHES)) {
            val page = answer as? MiniAnswer.Page ?: break
            val at = page.parts.indexOfFirst { label(it)?.let { l -> touch == l || (it is MiniPart.Field && touch.startsWith("$l=")) } == true }
            if (at < 0) return failed("nothing to touch is called '$touch'. The page was:\n${untrusted("miniapp", miniPageText(page))}")
            val name = label(page.parts[at]).orEmpty()
            answer = MiniEngine.run(source, page.state, MiniEvent.Touch(at, name, touch.removePrefix(name).removePrefix("=")))
        }
        return when (val last = answer) {
            is MiniAnswer.Broken -> failed(last.why)
            is MiniAnswer.Page -> ToolResult("The page now:\n" + untrusted("miniapp", miniPageText(last)), Effect.NO_CHANGE)
        }
    }

    private fun label(part: MiniPart): String? =
        when (part) {
            is MiniPart.Button -> part.text
            is MiniPart.Check -> part.text
            is MiniPart.Field -> part.text
            else -> null
        }

    private fun failed(message: String) = ToolResult("Mini app not run: $message", Effect.FAILED)

    private companion object {
        const val MAX_TOUCHES = 40
    }
}

private val GUIDE =
    """
    app.mini looks like JavaScript, but only what is written here exists. No object methods, no classes, no arrow functions,
    no imports, no DOM. Write the texts in the user's language and keep the page short.

    let count = 0          // a top-level let is remembered after the app is closed
    const goal = 8         // const is not remembered; use it for fixed values
    let items = [{ name: "Milk", done: false }]
    function add() { count += 1 }
    function toggle(i) { items[i].done = !items[i].done }
    function typed(t) { items.push({ name: t, done: false }) }
    function view() {      // required; draws the whole page again after every touch
      title("Water")
      big(count + " glasses")
      bar(count, goal)
      text(`${'$'}{goal - count} left`)
      button("Add", add)
      field("New", "", typed)                       // typed(text) runs when the user confirms
      for (let i = 0; i < items.length; i++) { check(items[i].name, items[i].done, toggle, i) }
    }

    Page: title(t) text(t) big(t) bar(value, of) button(label, fn, arg?) check(label, on, fn, arg?) field(label, value, fn, arg?)
      fn is a function's name, not a call. fn gets arg; a field's fn gets (text, arg). Labels on one page should differ.
    Words: let const function return if else while for (;;) for (const x of list) break continue ? : && || ! `text ${'$'}{value}`
    Values: numbers, "text", true false null, [lists], { objects }. list[i] list.length list.push(x) object.key object[key]
    Ready functions: remove(list, i) round(n, digits?) floor min max abs sqrt sin cos random() fixed(n, digits) number(text)
      number(text) is null when it is no number. today() is "2027-01-31", clock() "09:05", seconds() counts on from second to second.
    A clock: function tick() {} runs once a second while the app is open. Nothing runs while it is closed.
    Phone tools: tool("notify", { title: "Hi", text: "Drink" }, answer) asks Clavent to run a phone tool and gives its text to
      answer(text). Every such tool must stand under "tools" in manifest.json; the user's approval rules decide. Never call tool()
      inside view(). There is no other way to the phone or to the internet.
    A game: write function step(dt, x) as well. It runs for every frame; dt is seconds, x is the finger from -3 to 3. function tap() {}
      runs for a short touch. In view() draw with box(x,y,z,width,height,depth,r,g,b) ball(x,y,z,size,r,g,b) plate(x,y,width,height,shade)
      label(x,y,size,text). x is left to right, y is up, z is towards the player; the screen shows x -3.5 to 3.5 and y 0 to 13. A box's
      place is its middle. Colors are 0 to 1; plate (a dark panel) and label use the screen from 0 to 1, size about 0.035. There is no
      title(), text(), button(), today() or tool() in a game. Always show the points and a way to start again.

    Files in workspace/apps/<folder>: app.mini and manifest.json (see miniapp_install). Then miniapp_try until it is right, then
    miniapp_install. To change an installed app keep the names of its let values, or what the user saved is lost.
    """.trimIndent()
