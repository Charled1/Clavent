package dev.clavent.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The app's icon set: 24 dp, 1.75 px round strokes, drawn here because the material-icons artifact is not a dependency.
 * Tint comes from the Icon that shows them.
 */
object CpIcons {
    val Menu by icon("M4 7h16", "M4 12h16", "M4 17h10")
    val Plus by icon("M12 5v14", "M5 12h14")
    val Close by icon("M6 6l12 12", "M18 6L6 18")
    val Check by icon("M5 12.5l4.5 4.5L19 7.5")
    val ArrowUp by icon("M12 19V5", "M6 11l6-6 6 6")
    val ArrowDown by icon("M12 5v14", "M6 13l6 6 6-6")
    val ArrowBack by icon("M19 12H5", "M11 6l-6 6 6 6")
    val ChevronRight by icon("M9 6l6 6-6 6")
    val ChevronDown by icon("M6 9l6 6 6-6")
    val MoreVertical by icon("M12 5.5v.01", "M12 12v.01", "M12 18.5v.01", width = 2.5f)
    val Stop by icon("M7.5 7.5h9v9h-9z")
    val Pause by icon("M9 6v12", "M15 6v12")
    val Camera by icon("M4 8h3l2-3h6l2 3h3v11H4z", "M12 10.5a3 3 0 1 1 0 6 3 3 0 0 1 0-6z")
    val Image by icon(
        "M5 4h14a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z",
        "M4 16l4.5-4.5 4 4 2.5-2.5L20 18",
        "M15 9v.01",
    )
    val Attach by icon("M20 11.5l-7.8 7.8a5 5 0 0 1-7-7l8.3-8.4a3.3 3.3 0 0 1 4.7 4.7l-8.3 8.3a1.7 1.7 0 0 1-2.4-2.3l7.6-7.7")
    val Mic by icon("M12 3a3 3 0 0 1 3 3v5a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3z", "M5.5 11a6.5 6.5 0 0 0 13 0", "M12 17.5V21")

    /** Stitch 26: speaker with sound waves (spoken replies on). */
    val Volume by icon(
        "M4 9.5v5h3.5L12 19V5L7 9.5H4z",
        "M15.5 9.3a3.8 3.8 0 0 1 0 5.4",
        "M18.1 6.9a7.3 7.3 0 0 1 0 10.2",
    )

    /** Stitch 26: speaker with a cross (spoken replies hushed). */
    val VolumeOff by icon(
        "M4 9.5v5h3.5L12 19V5L7 9.5H4z",
        "M16 9.8l4.6 4.4",
        "M20.6 9.8L16 14.2",
    )

    /** Stitch 26: keyboard (type instead). */
    val Keyboard by icon(
        "M3 7.5h18v9H3z",
        "M6.3 10.3h.01",
        "M10 10.3h.01",
        "M13.7 10.3h.01",
        "M17.4 10.3h.01",
        "M8 13.8h8",
    )
    val Copy by icon(
        "M9 9h10a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1V10a1 1 0 0 1 1-1z",
        "M5 15H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1h10a1 1 0 0 1 1 1v1",
    )
    val Share by icon("M12 15V4", "M8 8l4-4 4 4", "M5 13v6a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-6")
    val Refresh by icon("M20 12a8 8 0 1 1-2.6-5.9", "M20 4v5h-5")
    val Edit by icon("M4 20h4L19 9l-4-4L4 16v4z", "M13.5 6.5l4 4")
    val Search by icon("M11 4a7 7 0 1 1 0 14 7 7 0 0 1 0-14z", "M16 16l4.5 4.5")
    val Trash by icon("M4 7h16", "M9 7V4h6v3", "M6.5 7l1 13h9l1-13", "M10 11v5", "M14 11v5")
    val Pin by icon("M9 4h6l-1 6 3 3H7l3-3-1-6z", "M12 13v7")
    val Sliders by icon("M4 7h9", "M17 7h3", "M15 5v4", "M4 17h3", "M11 17h9", "M9 15v4")
    val Expand by icon("M14 4h6v6", "M20 4l-7 7", "M10 20H4v-6", "M4 20l7-7")
    val Collapse by icon("M20 10h-6V4", "M14 10l6-6", "M4 14h6v6", "M10 14l-6 6")
    val OpenInNew by icon("M9 5H5v14h14v-4", "M13 5h6v6", "M19 5l-8 8")
    val Clock by icon("M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18z", "M12 7.5V12l3 2")
    val Moon by icon("M20 13.9A8.4 8.4 0 1 1 10.1 4 6.8 6.8 0 0 0 20 13.9z")
    val Info by icon("M12 21a9 9 0 1 1 0-18 9 9 0 0 1 0 18z", "M12 11.5V16", "M12 8v.01", width = 2f)
    val Bell by icon("M6 16v-5a6 6 0 1 1 12 0v5l1.5 2h-15z", "M10 20a2 2 0 0 0 4 0")
    val Play by icon("M8 5.5v13l10.5-6.5z")
    val Chart by icon("M4 19h16", "M6 15l4-4 3 3 5-6")
    val Notebook by icon("M6.5 3H17a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H6.5z", "M6.5 3v18", "M10 8.5h5", "M10 12.5h5")
    val Wallet by icon("M4 7h16v12H4z", "M4 10h16", "M15 14h2.5")
    val Shield by icon("M12 3l7 3v5.5c0 4.2-2.9 7.6-7 9-4.1-1.4-7-4.8-7-9V6l7-3z", "M9 12l2.2 2.2L15 10.5")

    /** Sports: a ball with its centre panel and seams. */
    val Ball by icon(
        "M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18z",
        "M12 8.5l3.3 2.4-1.3 3.9h-4l-1.3-3.9z",
        "M12 8.5V3.6",
        "M15.3 10.9l4.4-1.6",
        "M14 14.8l2.6 3.9",
        "M10 14.8l-2.6 3.9",
        "M8.7 10.9L4.3 9.3",
    )
    val Globe by icon(
        "M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18z",
        "M3.5 9h17",
        "M3.5 15h17",
        "M12 3c3 2.6 4.5 5.6 4.5 9s-1.5 6.4-4.5 9c-3-2.6-4.5-5.6-4.5-9s1.5-6.4 4.5-9z",
    )

    /** 2.0 stitch: calendar page with hangers and a header line. */
    val Calendar by icon("M4 6.5h16v13H4z", "M4 10.5h16", "M8 3.5V7", "M16 3.5V7")

    /** 2.0 stitch: heart outline (health). */
    val Heart by icon(
        "M19 14c1.5-1.5 3-3.3 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.8 0-3.4 1-4.5 2.5C10.9 4 9.3 3 7.5 3" +
            "A5.5 5.5 0 0 0 2 8.5c0 2.2 1.5 4 3 5.5l7 7z",
    )

    /** 2.0 stitch: lightning bolt (pending work / automation). */
    val Bolt by icon("M13 2L3 14h9l-1 8 10-12h-9l1-8z")

    /** 2.0 stitch: bulleted list (day summary). */
    val List by icon(
        "M8.5 6H21",
        "M8.5 12H21",
        "M8.5 18H21",
        "M3.5 6v.01",
        "M3.5 12v.01",
        "M3.5 18v.01",
        width = 2.5f,
    )

    /** 2.0 stitch: ticked list (reminders). */
    val ListChecks by icon("M3 17l2 2 4-4", "M3 7l2 2 4-4", "M13 6h8", "M13 12h8", "M13 18h8")

    /** 2.0 stitch: database cylinder (memory). */
    val Database by icon(
        "M12 8c4.4 0 8-1.1 8-2.5S16.4 3 12 3 4 4.1 4 5.5 7.6 8 12 8z",
        "M4 5.5V12c0 1.4 3.6 2.5 8 2.5s8-1.1 8-2.5V5.5",
        "M4 12v6.5c0 1.4 3.6 2.5 8 2.5s8-1.1 8-2.5V12",
    )

    /** 2.0 stitch: droplet (water / mini-app glyphs). */
    val Droplet by icon("M12 3s6 6.5 6 11a6 6 0 0 1-12 0c0-4.5 6-11 6-11z")

    /** 2.0 stitch: two-way arrows (currency exchange). */
    val Exchange by icon("M8 3L4 7l4 4", "M4 7h16", "M16 21l4-4-4-4", "M20 17H4")

    /** 2.0 stitch: four-square grid (apps). */
    val Grid by icon("M4 4h6v6H4z", "M14 4h6v6h-6z", "M4 14h6v6H4z", "M14 14h6v6h-6z")

    /** 2.0 stitch: hourglass (waiting approval). */
    val Hourglass by icon(
        "M5.5 2.5h13",
        "M5.5 21.5h13",
        "M6.5 2.5v4.2L12 12l5.5-5.3V2.5",
        "M6.5 21.5v-4.2L12 12l5.5 5.3v4.2",
    )

    /** 2.0 stitch: two candlesticks (futures area). */
    val Candles by icon("M7 3.5V8", "M7 16v4.5", "M17 3.5V8", "M17 16v4.5", "M4.5 8h5v8h-5z", "M14.5 8h5v8h-5z")

    /** Shell terminal: a prompt chevron over an underscore inside a window. */
    val Terminal by icon(
        "M5 4h14a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z",
        "M8.5 10l3 2.5-3 2.5",
        "M13.5 15.5h3.5",
    )

    /** Accessibility person: head, outstretched arms, two legs. */
    val Person by icon(
        "M12 3.8a1.4 1.4 0 1 1 0 2.8 1.4 1.4 0 0 1 0-2.8z",
        "M4 9.5h16",
        "M12 9.5V14",
        "M12 14l-3.5 6.5",
        "M12 14l3.5 6.5",
    )

    /** Chain link (own ADB pairing). */
    val Link by icon(
        "M10.5 13.5a4 4 0 0 0 6 0l3-3a4 4 0 0 0-6-6l-1.7 1.7",
        "M13.5 10.5a4 4 0 0 0-6 0l-3 3a4 4 0 0 0 6 6l1.7-1.7",
    )

    /** Light bulb (proactive suggestions). */
    val Bulb by icon(
        "M9.5 18h5",
        "M10.5 21h3",
        "M12 3a6 6 0 0 0-3.9 10.4c.6.6.9 1.3.9 2.1h6c0-.8.3-1.5.9-2.1A6 6 0 0 0 12 3z",
    )

    /** Stacked layers (the control layer order). */
    val Layers by icon(
        "M12 3.5l8.5 4.2L12 12 3.5 7.7z",
        "M4.8 12.3L12 15.8l7.2-3.5",
        "M4.8 16.3L12 19.8l7.2-3.5",
    )

    /** Document with folded corner and lines (status digest). */
    val Document by icon(
        "M7 3h6.5L18 7.5V21H7z",
        "M13.5 3v4.5H18",
        "M9.8 12.5h4.4",
        "M9.8 16h4.4",
    )

    /** Receipt with serrated bottom edge and lines (archive receipts, ADR-0073). */
    val Receipt by icon(
        "M6 3h12v18l-2-1.4L14 21l-2-1.4L10 21l-2-1.4L6 21z",
        "M9 8h6",
        "M9 11.5h6",
        "M9 15h4",
    )

    /** Speech bubble (incoming messages are read). */
    val Chat by icon("M5 4h14a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H9.5L5 19.5V5a1 1 0 0 1 1-1z")

    /** 2.0 stitch: four-point sparkles (learned skills). */
    val Sparkles by icon(
        "M11 4l1.7 4.8L17.5 10.5l-4.8 1.7L11 17l-1.7-4.8L4.5 10.5l4.8-1.7z",
        "M18.5 3.5l.8 2.2 2.2.8-2.2.8-.8 2.2-.8-2.2-2.2-.8 2.2-.8z",
        "M18.5 17.5l.6 1.7 1.7.6-1.7.6-.6 1.7-.6-1.7-1.7-.6 1.7-.6z",
    )

    /** 2.0 stitch: warning triangle (crash-loop guard). */
    val Warning by icon(
        "M12 4L3.5 19a1 1 0 0 0 .9 1.5h15.2a1 1 0 0 0 .9-1.5z",
        "M12 10v4.2",
        "M12 17.2v.01",
        width = 2.2f,
    )

    /** Fingerprint (device-confirmation approvals). */
    val Fingerprint by icon(
        "M12 11a3 3 0 0 1 3 3c0 2.5-.5 4.5-1.2 6.5",
        "M9 14c0 2.2.3 4.2.9 6",
        "M5.6 10.2a7 7 0 0 1 12.8 0c.3 1.8.3 3.6-.1 5.3",
        "M3.8 12.2a9 9 0 0 1 1.8-5.4",
        "M18.6 7.6a9 9 0 0 1 1.6 4.6c0 2.2-.3 4.3-.9 6.3",
    )

    /** Padlock (keys stay on this device). */
    val Lock by icon(
        "M7 10V7a5 5 0 0 1 10 0v3",
        "M5 10h14v10H5z",
        "M12 14.5v.01",
        width = 2f,
    )

    /** Eye (vision capability, Stitch 41). */
    val Eye by icon(
        "M2.5 12S6.2 5.8 12 5.8 21.5 12 21.5 12 17.8 18.2 12 18.2 2.5 12 2.5 12z",
        "M12 9.6a2.4 2.4 0 1 0 0 4.8 2.4 2.4 0 0 0 0-4.8z",
    )

    /** Folder (workspace files). */
    val Folder by icon(
        "M4 6.5h5l2 2.5h9v9.5H4z",
        "M4 6.5v12",
    )

    private fun icon(
        vararg paths: String,
        width: Float = 1.75f,
    ) = lazy(LazyThreadSafetyMode.NONE) {
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
            paths.forEach { d ->
                addPath(
                    pathData = addPathNodes(d),
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = width,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
    }
}
