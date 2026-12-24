package dev.clavent.tools.own

/**
 * What the reading tools answer, with made-up content. A tool written by night is tried only on answers its writer made
 * up; without the real form it would pass its own trials and stop at its first real job. So the night may read only
 * with the tools whose form stands here (tests hold them against the real ones).
 */
object OwnToolFormats {
    private val WRAPPER = Regex("(?m)^</?untrusted[^>]*>\\n?")

    private const val LINES = "KIRTASİYE\nDefter 45,50\nKalem 12,00\nTOPLAM 57,50"

    val ANSWERS: Map<String, String> =
        mapOf(
            "calendar_events" to "- 24 Ara 10:00–11:00: Diş hekimi @ Merkez [event 7]\n- 25 Ara (tüm gün): Tatil [event 8]",
            "fund_prices" to "ZQX, 2026-11-23 to 2026-11-25: change 0.05 %; 3 daily prices.\ndate,price\n2026-11-23,0.400000\n2026-11-24,0.400100\n2026-11-25,0.400200",
            "health_query" to
                "Last 7 days\nblood_pressure: 2 readings; latest 122/80 mmHg at 2026-12-22 09:00 (manual); average 121/79 mmHg; " +
                "highest 122/80 mmHg; lowest 120/78 mmHg\nno data: steps",
            "document_text" to LINES,
            "image_ocr" to LINES,
            "file_read" to "tarih;tutar\n2026-12-01;120,50\n2026-12-02;80,00",
        )

    /** What an empty answer looks like, where the tool says it in words. */
    val EMPTY: Map<String, String> = mapOf("calendar_events" to "Bu aralıkta etkinlik yok.", "health_query" to "Last 7 days\nno data: steps")

    /** Code gets the bare text; the wrapper is for the model and comes back around the tool's answer. */
    fun plain(text: String): String = text.replace(WRAPPER, "").trim()
}
