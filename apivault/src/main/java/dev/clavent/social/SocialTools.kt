package dev.clavent.social

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException

fun socialTools(
    desk: SocialDesk,
    zone: () -> ZoneId = ZoneId::systemDefault,
): List<PhoneTool> =
    listOf(
        object : SimpleTool(
            "social_draft",
            "social",
            Risk.SENSITIVE,
            """
            Gives a finished post to the user's own choice for that account: the agent posts it through the official connection
            after a notice, or it is laid ready in the network's app for the user's own tap. It never replies, deletes or reads
            messages. Write only on the subject the user gave, in their words; never tap a post button on the screen yourself.
            Policy: may ask.
            """.trimIndent(),
            {
                string("network", "x, bluesky, youtube, linkedin, instagram or tiktok", required = true)
                string("text", "The whole post; on YouTube the first line is the title", required = true)
                string("subject", "What the user said the post is about, in their words", required = true)
                string("at", "Wished local time, 2027-01-31T19:00; default the account's next free hour")
                string("media", "Absolute path of one picture or video")
            },
        ) {
            override suspend fun run(args: Args): ToolResult {
                val n = Network.of(args.reqStr("network")) ?: return ToolResult("unknown network", Effect.FAILED)
                val at =
                    try {
                        args.str("at")?.let { LocalDateTime.parse(it).atZone(zone()).toInstant().toEpochMilli() }
                    } catch (_: DateTimeParseException) {
                        return ToolResult("at must look like 2027-01-31T19:00", Effect.FAILED)
                    }
                return desk.draft(n, args.reqStr("text"), args.reqStr("subject"), at, args.str("media")).fold(
                    { p -> ToolResult("Post ${p.id}: ${said(desk.state(), p.id)}", Effect.CHANGED) },
                    { ToolResult(it.message.orEmpty(), Effect.FAILED) },
                )
            }
        },
        object : SimpleTool(
            "social_status",
            "social",
            Risk.READ,
            "Lists the accounts' rules and the last posts with how they stand.\nPolicy: runs directly.",
        ) {
            override suspend fun run(args: Args): ToolResult {
                val s = desk.state()
                val rules = Network.entries.joinToString("\n") { n -> "${n.id}: " + rule(desk, n, s.rule(n)) }
                return ToolResult(rules + "\n" + s.posts.takeLast(20).joinToString("\n") { "${it.id} ${it.network.id} \"${it.text.take(60)}\": ${said(s, it.id)}" }, Effect.NO_CHANGE)
            }
        },
    )

private fun rule(
    desk: SocialDesk,
    n: Network,
    r: PostRules,
) = when {
    !n.agent || !desk.agentMay(n) -> "only the user posts; you prepare it, no sign-in is needed"
    r.poster == null -> "not chosen yet, asked at the first post"
    r.poster == Poster.ME -> "the user posts"
    else -> "the agent posts, at most ${r.perDay} a day, between ${r.from}:00 and ${r.to}:00"
}

/** What is true now, in words that promise nothing. */
private fun said(
    s: SocialState,
    id: String,
): String =
    when (s.posts.firstOrNull { it.id == id }?.state) {
        PostState.ASKING -> "waits; the user is asked once who posts on this account"
        PostState.WAITING -> "waits for its time, not posted yet"
        PostState.TOLD -> "the user was told, it goes out in ten minutes unless stopped, not posted yet"
        PostState.SENDING -> "being sent"
        PostState.READY -> "lies ready for the user's own tap, not posted"
        PostState.SENT -> "posted"
        PostState.STOPPED -> "stopped by the user; do not send it again"
        PostState.FAILED -> "not posted: ${s.posts.first { it.id == id }.why}"
        PostState.UNSURE -> "no answer came; it may be posted, the user has to look; do not send it again"
        null -> "unknown"
    }
