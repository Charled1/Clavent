package dev.clavent.ui

import dev.clavent.engine.Crew
import dev.clavent.engine.CrewArea
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.nav.MainTab
import dev.clavent.ui.nav.tabOf
import dev.clavent.ui.settings.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ModuleOwnershipTest {
    @Test fun allFormerAreaLinksHaveKnownOwnersEvenWhenPaused() {
        assertEquals(SettingsPage.entries.filter { it.group == dev.clavent.ui.settings.SettingsGroup.AREAS }.toSet(), areaOwners.keys)
        assertTrue(areaOwners.values.all { Crew.byId(it) != null })
        assertEquals("risk", areaOwners[SettingsPage.FUTURES])
    }

    @Test fun fourTabsKeepHistoryInChatAndAgentsOnTheirOwnTab() {
        assertEquals(listOf(MainTab.HOME, MainTab.CHAT, MainTab.AGENTS, MainTab.LEDGER), MainTab.entries.toList())
        assertEquals(MainTab.AGENTS, tabOf(Destination.CREW, false))
        assertEquals(MainTab.CHAT, tabOf(Destination.MENU, false))
        assertEquals(MainTab.HOME, tabOf(Destination.CHAT, true))
        assertEquals(MainTab.CHAT, tabOf(Destination.CHAT, false))
    }

    @Test fun fourVisibleTeamsPreserveEveryAgentAndItsActualPolicyArea() {
        assertEquals(listOf(CrewArea.MONEY, CrewArea.LIFE, CrewArea.WORK, CrewArea.CORE), crewSections.keys.toList())
        assertEquals(Crew.all.map { it.id }.sorted(), crewSections.values.flatten().map { it.id }.sorted())
        assertTrue(crewSections.getValue(CrewArea.CORE).any { it.area == CrewArea.PROACTIVE })
    }

    @Test fun `migration inventory covers every screen and settings page exactly once`() {
        val inventory = File("../docs/2.0-erisim.md").readText()

        fun ids(section: String) =
            inventory.substringAfter("| $section |").substringBefore("## ").lineSequence()
                .filter { it.startsWith("| ") }
                .flatMap { it.substringAfter("| ").substringBefore(" |").split(", ") }
                .sorted().toList()
        assertEquals(Destination.entries.map { it.name }.sorted(), ids("Destination"))
        assertEquals(SettingsPage.entries.map { it.name }.sorted(), ids("SettingsPage"))
    }

    @Test fun `each module has known agents and opens its own screen`() {
        val ids = Crew.all.map { it.id }.toSet()
        for (room in Room.entries) {
            assertTrue(room.name, room.crew.isNotEmpty() && room.crew.all { it in ids })
            val native = room !in Room.chatOnly && room != Room.CALENDAR
            assertEquals(room.name, if (native) Destination.valueOf(room.name) else null, room.moduleDestination)
            for (id in ids) {
                assertEquals("$id $room", native && id in room.crew, room in roomsForAgent(id))
            }
        }
    }

    @Test fun `back follows the card only for its target and preserves the earlier route`() {
        for (target in Room.entries.mapNotNull { it.moduleDestination }) {
            assertEquals(Destination.CREW, navigationParent(target, target, true, false, false))
            assertEquals(Destination.CREW, navigationParent(target, target, false, true, true))
            assertEquals(Destination.CHAT, navigationParent(target, null, false, false, false))
        }
        assertEquals(Destination.SETTINGS, navigationParent(Destination.CREW, null, true, false, false))
        assertEquals(Destination.AREAS, navigationParent(Destination.CREW, null, false, true, true))
        assertEquals(Destination.MENU, navigationParent(Destination.AREAS, null, false, true, true))
        assertEquals(Destination.CHAT, navigationParent(Destination.HEALTH, Destination.FUTURES, false, false, false))
    }

    @Test fun planningRespectsRosterAndPause() {
        for (room in Room.entries) for (id in room.crew) {
            assertTrue(room in planRooms(id, true))
            assertTrue(planRooms(id, false).isEmpty())
        }
        assertTrue(planRooms("unknown", true).isEmpty())
        assertEquals(4, listOf(Room.HEALTH, Room.BUDGET, Room.SPORTS, Room.FUTURES).map { it.planText }.distinct().size)
    }

    @Test fun `shared agents keep every module and unknown agents get none`() {
        assertEquals(listOf(Room.FUTURES, Room.INVEST, Room.OPPORTUNITY), roomsForAgent("denetci"))
        assertEquals(listOf(Room.FUTURES), roomsForAgent("risk"))
        assertTrue(roomsForAgent("unknown").isEmpty())
    }
}
