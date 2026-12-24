package dev.clavent.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tasarım 5 · şablon "Dene": reading steps really run, changing steps only say what they would do. */
class TemplateTryTest {
    private val t =
        TaskTemplate(
            "t1",
            "Akşam kapanışı",
            listOf(TaskStep("Harcamalar", "Bugünkü harcamaları özetle"), TaskStep("Alarm", "Yarın 07:30 alarm kur")),
            allowedTools = listOf("budget_status", "mcp__phone__alarm_set", "mcp__phone__notif_read"),
        )
    private val readOnly = setOf("budget_status", "notif_read")

    @Test fun onlyReadingToolsStayAllowed() {
        val dry = TemplateTry.of(t) { it in readOnly }
        assertEquals(listOf("budget_status", "mcp__phone__notif_read"), dry.allowedTools)
    }

    @Test fun everyStepIsToldItIsATrialAndTheRunIsNamedSo() {
        val dry = TemplateTry.of(t) { it in readOnly }
        assertTrue(dry.steps.all { it.prompt.startsWith(TemplateTry.PREFIX) })
        assertTrue(dry.steps[1].prompt.endsWith("Yarın 07:30 alarm kur"))
        assertEquals("try:t1", dry.id)
        assertEquals(t.steps.map { it.name }, dry.steps.map { it.name })
    }

    @Test fun theStoredTemplateIsUntouched() {
        TemplateTry.of(t) { it in readOnly }
        assertEquals(3, t.allowedTools.size)
    }
}
