package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/** Mikrokosmos states, Turkish matching, label rule and reduced motion (COMPOSE-SPEC §3, §6, §7). */
class MikrokosmosMatchTest {
    private val labels =
        listOf(
            "Mesajlar",
            "Fotoğraflar",
            "Takvim",
            "Hesap",
            "Hesap Makinesi",
            "Işıklar",
            "Ev",
        )

    @Test fun modePriorityIsWaitingThenWorkingThenTypingThenIdle() {
        assertEquals(MikrokosmosMode.IDLE, MikrokosmosState.resolve("", busy = false, waiting = false))
        assertEquals(MikrokosmosMode.TYPING, MikrokosmosState.resolve("mesaj", busy = false, waiting = false))
        assertEquals(MikrokosmosMode.WORKING, MikrokosmosState.resolve("mesaj", busy = true, waiting = false))
        assertEquals(MikrokosmosMode.WAITING, MikrokosmosState.resolve("mesaj", busy = true, waiting = true))
        assertEquals(MikrokosmosMode.WAITING, MikrokosmosState.resolve("", busy = false, waiting = true))
    }

    @Test fun primaryNodeFollowsTheMode() {
        assertEquals(2, MikrokosmosState.primary(MikrokosmosMode.IDLE, lit = 2, matched = 5, active = 6))
        assertEquals(5, MikrokosmosState.primary(MikrokosmosMode.TYPING, lit = 2, matched = 5, active = 6))
        assertEquals(-1, MikrokosmosState.primary(MikrokosmosMode.TYPING, lit = 2, matched = -1, active = 6))
        assertEquals(6, MikrokosmosState.primary(MikrokosmosMode.WORKING, lit = 2, matched = 5, active = 6))
        assertEquals(6, MikrokosmosState.primary(MikrokosmosMode.WAITING, lit = 2, matched = 5, active = 6))
    }

    @Test fun onlyThePrimaryNodeIsEverLabelled() {
        // Idle labels the lit node; typing labels only a real match; intro labels nobody.
        fun labelled(
            mode: MikrokosmosMode,
            matched: Int,
            intro: Boolean,
        ): Int = MikrokosmosState.labelled(mode, lit = 2, matched = matched, active = 6, introRunning = intro)
        assertEquals(2, labelled(MikrokosmosMode.IDLE, matched = 5, intro = false))
        assertEquals(5, labelled(MikrokosmosMode.TYPING, matched = 5, intro = false))
        assertEquals(-1, labelled(MikrokosmosMode.TYPING, matched = -1, intro = false))
        assertEquals(6, labelled(MikrokosmosMode.WORKING, matched = 5, intro = false))
        assertEquals(6, labelled(MikrokosmosMode.WAITING, matched = 5, intro = false))
        assertEquals(-1, labelled(MikrokosmosMode.IDLE, matched = 5, intro = true))
    }

    @Test fun motionCalmsForTypingAndWaitingOnly() {
        assertEquals(1f, MikrokosmosState.motionTarget(MikrokosmosMode.IDLE), 0f)
        assertEquals(1f, MikrokosmosState.motionTarget(MikrokosmosMode.WORKING), 0f)
        assertEquals(0f, MikrokosmosState.motionTarget(MikrokosmosMode.TYPING), 0f)
        assertEquals(0f, MikrokosmosState.motionTarget(MikrokosmosMode.WAITING), 0f)
    }

    @Test fun reducedMotionSkipsIntroLoopAndPacketsButKeepsThe400msCrossfade() {
        assertEquals(0L, MikrokosmosPolicy.introMs(reduceMotion = true))
        assertEquals(1200L, MikrokosmosPolicy.introMs(reduceMotion = false))
        assertEquals(-1L, MikrokosmosPolicy.frameIntervalMs(reduceMotion = true, inTransition = false))
        assertEquals(-1L, MikrokosmosPolicy.frameIntervalMs(reduceMotion = true, inTransition = true))
        assertEquals(33L, MikrokosmosPolicy.frameIntervalMs(reduceMotion = false, inTransition = false))
        assertEquals(16L, MikrokosmosPolicy.frameIntervalMs(reduceMotion = false, inTransition = true))
        assertEquals(400L, MikrokosmosPolicy.crossfadeMs())
        val modes =
            listOf(MikrokosmosMode.IDLE, MikrokosmosMode.TYPING, MikrokosmosMode.WORKING, MikrokosmosMode.WAITING)
        modes.forEach { mode ->
            assertEquals(false, MikrokosmosPolicy.allowsPackets(mode, reduceMotion = true, frozen = false))
        }
    }

    @Test fun packetsOnlyFlowInIdleAndWorkingWhenNotFrozen() {
        fun allows(
            mode: MikrokosmosMode,
            frozen: Boolean,
        ): Boolean = MikrokosmosPolicy.allowsPackets(mode, reduceMotion = false, frozen = frozen)
        assertEquals(true, allows(MikrokosmosMode.IDLE, frozen = false))
        assertEquals(true, allows(MikrokosmosMode.WORKING, frozen = false))
        assertEquals(false, allows(MikrokosmosMode.TYPING, frozen = true))
        assertEquals(false, allows(MikrokosmosMode.WAITING, frozen = true))
        assertEquals(false, allows(MikrokosmosMode.IDLE, frozen = true))
    }

    @Test fun packetBudgetsMatchTheDesign() {
        assertEquals(14, MikrokosmosPolicy.packetBudget(MikrokosmosMode.IDLE))
        assertEquals(24, MikrokosmosPolicy.packetBudget(MikrokosmosMode.WORKING))
        assertEquals(0, MikrokosmosPolicy.packetBudget(MikrokosmosMode.TYPING))
        assertEquals(0, MikrokosmosPolicy.packetBudget(MikrokosmosMode.WAITING))
    }

    @Test fun typedAppNameLightsThatApp() {
        assertEquals(1, MikrokosmosMatch.find("Fotoğraflar'da dünden bir kare bul", labels))
        assertEquals(0, MikrokosmosMatch.find("mesaj yazmak istiyorum", labels))
        assertEquals(0, MikrokosmosMatch.find("Mesajlar", labels))
        assertEquals(2, MikrokosmosMatch.find("takvimime bak", labels))
    }

    @Test fun longestMatchWinsAndTiesGoToTheFirstApp() {
        assertEquals(4, MikrokosmosMatch.find("hesap makinesi ile %18 kdv", labels))
        assertEquals(3, MikrokosmosMatch.find("hesap aç", labels))
    }

    @Test fun turkishCasingIsHandled() {
        assertEquals(5, MikrokosmosMatch.find("IŞIK aç", labels))
        assertEquals(5, MikrokosmosMatch.find("ısıklar söndü", labels))
        assertEquals("ışık", MikrokosmosMatch.trLower("IŞIK"))
        assertEquals("istanbul", MikrokosmosMatch.trLower("İSTANBUL"))
    }

    @Test fun asciiFoldedTypingStillMatches() {
        assertEquals(1, MikrokosmosMatch.find("fotograf ara", labels))
        assertEquals(5, MikrokosmosMatch.find("isiklar", labels))
        assertEquals("fotograflar", MikrokosmosMatch.fold("FOTOĞRAFLAR"))
    }

    @Test fun noMatchGivesNoPrimaryNode() {
        assertEquals(-1, MikrokosmosMatch.find("", labels))
        assertEquals(-1, MikrokosmosMatch.find("   ", labels))
        assertEquals(-1, MikrokosmosMatch.find("bilinmeyen bir şey yaz", labels))
        assertEquals(-1, MikrokosmosMatch.find("mesaj", emptyList()))
    }

    @Test fun prototypeAliasesIncludeIntentsAndFoldedTurkish() {
        assertEquals(2, MikrokosmosMatch.find("toplantımı göster", labels))
        assertEquals(4, MikrokosmosMatch.find("KDV bul", labels))
        assertEquals(1, MikrokosmosMatch.find("yarın yagmur var mı", listOf("Maps", "Hava Durumu")))
        assertEquals(1, MikrokosmosMatch.find("Wi-Fi aç", listOf("Takvim", "Ayarlar")))
    }

    @Test fun cycleOnlyAdvancesAtRestWithMotionEnabled() {
        for (mode in MikrokosmosMode.entries) {
            assertEquals(false, MikrokosmosPolicy.cycles(mode, reduceMotion = true))
            assertEquals(mode == MikrokosmosMode.IDLE, MikrokosmosPolicy.cycles(mode, reduceMotion = false))
        }
    }

    @Test fun typingAndApprovalReachAStaticFrameAndWorkingWakesIt() {
        val holder = MikrokosmosHolder(labels, false)
        holder.attachLayout(MikrokosmosLayout.compute(366f, 558f, labels.size))
        for (mode in listOf(MikrokosmosMode.TYPING, MikrokosmosMode.WAITING)) {
            val start = mode.ordinal * 5000L
            holder.pollChange(start, mode, 2)
            repeat(120) { holder.advance(MikrokosmosFrame(start + it * 33L, 33f, mode, 2)) }
            assertEquals(true, holder.frozenSettled)
            assertEquals(true, holder.packets.isEmpty())
        }
        holder.pollChange(20000L, MikrokosmosMode.WORKING, 2)
        assertEquals(false, holder.frozenSettled)
    }
}
