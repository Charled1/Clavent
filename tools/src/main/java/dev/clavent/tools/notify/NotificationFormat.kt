package dev.clavent.tools.notify

/** One notification as a single tool-result line (extracted from NotifyTools.kt, G2/A1). */
fun formatNotification(n: NotificationEntry) =
    "${n.packageName} | ${n.title} | ${n.text}" + if (n.replyable) " | reply key=${n.key}" else ""
