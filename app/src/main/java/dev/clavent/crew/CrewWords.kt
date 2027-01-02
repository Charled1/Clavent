package dev.clavent.crew

import dev.clavent.R

/** What the agents are called on the screens, by [dev.clavent.engine.CrewAgent.id]. */
internal class CrewWords(
    val name: Int,
    val job: Int,
)

internal val CREW_WORDS: Map<String, CrewWords> =
    mapOf(
        "arastirmaci" to CrewWords(R.string.crew_arastirmaci, R.string.crew_arastirmaci_job),
        "yazar" to CrewWords(R.string.crew_yazar, R.string.crew_yazar_job),
        "gorselci" to CrewWords(R.string.crew_gorselci, R.string.crew_gorselci_job),
        "ekranci" to CrewWords(R.string.crew_ekranci, R.string.crew_ekranci_job),
        "denetci" to CrewWords(R.string.crew_denetci, R.string.crew_denetci_job),
        "kanitci" to CrewWords(R.string.crew_kanitci, R.string.crew_kanitci_job),
        "gozcu" to CrewWords(R.string.crew_gozcu, R.string.crew_gozcu_job),
        "yon" to CrewWords(R.string.crew_yon, R.string.crew_yon_job),
        "piyasa" to CrewWords(R.string.crew_piyasa, R.string.crew_piyasa_job),
        "risk" to CrewWords(R.string.crew_risk, R.string.crew_risk_job),
        "fon" to CrewWords(R.string.crew_fon, R.string.crew_fon_job),
        "bilanco" to CrewWords(R.string.crew_bilanco, R.string.crew_bilanco_job),
        "kayitci" to CrewWords(R.string.crew_kayitci, R.string.crew_kayitci_job),
        "planlayici" to CrewWords(R.string.crew_planlayici, R.string.crew_planlayici_job),
        "iz" to CrewWords(R.string.crew_iz, R.string.crew_iz_job),
        "denemeci" to CrewWords(R.string.crew_denemeci, R.string.crew_denemeci_job),
        "olcumcu" to CrewWords(R.string.crew_olcumcu, R.string.crew_olcumcu_job),
        "hatirlatici" to CrewWords(R.string.crew_hatirlatici, R.string.crew_hatirlatici_job),
        "koc" to CrewWords(R.string.crew_koc, R.string.crew_koc_job),
        "gunkuran" to CrewWords(R.string.crew_gunkuran, R.string.crew_gunkuran_job),
        "spiker" to CrewWords(R.string.crew_spiker, R.string.crew_spiker_job),
        "gezgin" to CrewWords(R.string.crew_gezgin, R.string.crew_gezgin_job),
        "stratejist" to CrewWords(R.string.crew_stratejist, R.string.crew_stratejist_job),
        "yayinci" to CrewWords(R.string.crew_yayinci, R.string.crew_yayinci_job),
        "ayiklayici" to CrewWords(R.string.crew_ayiklayici, R.string.crew_ayiklayici_job),
        "gelistirici" to CrewWords(R.string.crew_gelistirici, R.string.crew_gelistirici_job),
        "sinayan" to CrewWords(R.string.crew_sinayan, R.string.crew_sinayan_job),
        "arsivci" to CrewWords(R.string.crew_arsivci, R.string.crew_arsivci_job),
        "bagci" to CrewWords(R.string.crew_bagci, R.string.crew_bagci_job),
        "gececi" to CrewWords(R.string.crew_gececi, R.string.crew_gececi_job),
    )
