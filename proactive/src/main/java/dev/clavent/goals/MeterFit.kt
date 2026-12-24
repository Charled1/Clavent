package dev.clavent.goals

import dev.clavent.assistant.SuggestionRules

/**
 * The phone's own reading of which records a sentence is about. The model picks the meter; when its pick differs from this
 * one it has to say why ([GoalTools]), because a goal on the wrong records looks measured and is not. Null: the sentence
 * alone does not settle it.
 */
object MeterFit {
    private val rules: List<Pair<MeterKind, List<Regex>>> =
        listOf(
            MeterKind.PHONE_LEFT to
                listOf(
                    """\b(foto|fotograf|galeri|ekran goruntu|indirilen|screenshot|photo|download)""",
                    """\b(temizle|ayikla|azalt|topla|bosalt|duzenle|sil|clean|sort|delete|tidy|clear)""",
                ),
            MeterKind.SAVING to listOf("""(biriktir|birikim|kenara (para )?(koy|ayir)|para ayir|tasarruf|\bsave\b|\bsaving|put aside|set aside)"""),
            MeterKind.CATEGORY_LIMIT to
                listOf(
                    """(harca|masraf|gider|\bpara\b|\blira|spend|budget|butce|alisveris|market|yemek)""",
                    """(\bas(ma|may|sin|ma)|gecme|sinir|\bkis|azalt|dusur|en fazla|en cok|altinda|under|limit|below|at most|cut|less)""",
                ),
            MeterKind.DAYS_PER_WEEK to
                listOf("""(\bsu ic|(litre|bardak) su|\bsu(yu|yumu)? (daha|yeterince)|\bwater\b|\d+ ?(bin )?adim|adim at|\byuru(?!t)|\bsteps? a day|\bwalk|\buyu|\buyku|\bsleep)"""),
            MeterKind.SPORTS to listOf("""\b(mac|fikstur|match|game|fixture)""", """(kacir|izle|takip|hatirlat|haber|miss|watch|follow|remind)"""),
            MeterKind.CALENDAR to listOf("""(takvim|calendar)"""),
            MeterKind.STEPS_DONE to
                listOf("""(yenile|basvur|bitir|tamamla|hazirla|tasin|kaydol|kur(ul|mak)|teslim|\brenew|\bfinish|\bapply|\bsubmit|\bprepare|\bmove (out|house))"""),
            MeterKind.USER_WORD to
                listOf("""(sigara|meditasyon|kitap oku|gunluk tut|gitar|dua|nefes|smok|meditat|\bread(ing)? |journal|guitar|birak|\bquit)"""),
        ).map { (kind, all) -> kind to all.map(::Regex) }

    fun of(words: String): MeterKind? {
        val text = SuggestionRules.fold(words)
        return rules.firstOrNull { (_, all) -> all.all { it.containsMatchIn(text) } }?.first
    }
}
