package dev.clavent.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** P0-12: a data section is Loading, Content, Empty or Error — never a silent blank. */
class StatesTest {
    @Test
    fun `ofNullable maps null to loading and a value to content`() {
        assertEquals(UiState.Loading, UiState.ofNullable<String>(null))
        assertEquals(UiState.Content("x"), UiState.ofNullable("x"))
    }

    @Test
    fun `contentOrEmpty maps an empty value to empty`() {
        assertEquals(UiState.Empty, UiState.contentOrEmpty(emptyList<String>()) { it.isEmpty() })
        assertEquals(UiState.Content(listOf("a")), UiState.contentOrEmpty(listOf("a")) { it.isEmpty() })
    }

    @Test
    fun `fromResult maps success to content`() {
        assertEquals(UiState.Content(listOf(1)), UiState.fromResult(Result.success(listOf(1))) { it.isEmpty() })
    }

    @Test
    fun `fromResult maps an empty success to empty`() {
        assertEquals(UiState.Empty, UiState.fromResult(Result.success(emptyList<Int>())) { it.isEmpty() })
    }

    @Test
    fun `fromResult maps failure to error carrying the cause`() {
        val boom = IllegalStateException("boom")
        val state = UiState.fromResult(Result.failure<List<Int>>(boom)) { it.isEmpty() }
        assertTrue(state is UiState.Error)
        assertSame(boom, (state as UiState.Error).cause)
    }

    @Test
    fun `fromResult without an emptiness check keeps an empty success as content`() {
        assertEquals(UiState.Content(emptyList<Int>()), UiState.fromResult(Result.success(emptyList<Int>())))
    }
}
