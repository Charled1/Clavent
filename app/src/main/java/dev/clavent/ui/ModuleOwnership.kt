package dev.clavent.ui

import dev.clavent.ui.nav.Destination
import dev.clavent.ui.settings.SettingsPage

/** Navigation ownership never grants a role access to a settings writer. */
internal val areaOwners =
    mapOf(
        SettingsPage.BUDGET to "planlayici",
        SettingsPage.FUTURES to "risk",
        SettingsPage.HEALTH to "olcumcu",
        SettingsPage.SPORTS to "spiker",
        SettingsPage.GOALS to "koc",
        SettingsPage.AUTOMATION to "hatirlatici",
        SettingsPage.MINI_APPS to "gelistirici",
    )

/** Only existing in-app screens. Navigation grants no access and executes no agent action. */
internal val Room.moduleDestination: Destination?
    get() =
        when (this) {
            Room.BUDGET -> Destination.BUDGET
            Room.FUTURES -> Destination.FUTURES
            Room.INVEST -> Destination.INVEST
            Room.OPPORTUNITY -> Destination.OPPORTUNITY
            Room.HEALTH -> Destination.HEALTH
            Room.GOALS -> Destination.GOALS
            Room.SPORTS -> Destination.SPORTS
            Room.SOCIAL -> Destination.SOCIAL
            Room.PROACTIVE -> Destination.PROACTIVE
            Room.CALENDAR, Room.TRAVEL, Room.MAIL, Room.CODE, Room.RESEARCH, Room.DOCS -> null
        }

internal fun roomsForAgent(id: String): List<Room> = Room.entries.filter { it.moduleDestination != null && id in it.crew }

/** A direct link has no crew target. Only a screen opened from a card returns to the crew. */
internal fun navigationParent(
    shown: Destination,
    crewTarget: Destination?,
    fromSettings: Boolean,
    fromAreas: Boolean,
    fromMenu: Boolean,
): Destination? =
    when {
        shown == Destination.CHAT -> null
        shown == Destination.DIAGNOSTICS -> Destination.SETTINGS
        shown == crewTarget -> Destination.CREW
        fromSettings -> Destination.SETTINGS
        fromAreas && shown != Destination.AREAS && shown != Destination.MENU -> Destination.AREAS
        fromMenu && shown != Destination.MENU -> Destination.MENU
        else -> Destination.CHAT
    }

internal fun planRooms(
    id: String,
    working: Boolean,
): List<Room> = if (working) Room.entries.filter { id in it.crew } else emptyList()

internal val Room.planText: Int
    get() =
        when (this) {
            Room.FUTURES -> dev.clavent.R.string.crew_plan_futures
            Room.BUDGET -> dev.clavent.R.string.crew_plan_budget
            Room.HEALTH -> dev.clavent.R.string.crew_plan_health
            Room.SPORTS -> dev.clavent.R.string.crew_plan_sports
            else -> dev.clavent.R.string.crew_plan_other
        }
