package dev.clavent.ui.nav

/** Where the app can be. Chat is home; everything else opens full screen from the drawer or Settings. */
enum class Destination {
    CHAT,
    TODAY,
    APPS,
    AUTOMATION,
    CHECKLISTS,
    BUDGET,
    INVEST,
    MEMORY,
    FUTURES,
    HEALTH,
    SPORTS,
    PROACTIVE,
    GOALS,
    OPPORTUNITY,
    SOCIAL,
    SETTINGS,
    DIAGNOSTICS,
    SETUP,

    /** The new version's own places: the menu, Alanlar, Kayıt, Kadro and the user's country. */
    MENU,
    AREAS,
    LEDGER,
    CREW,
    COUNTRY,

    /** The paired computer: who works there and what they ask (ADR-0149). */
    PC,
}
