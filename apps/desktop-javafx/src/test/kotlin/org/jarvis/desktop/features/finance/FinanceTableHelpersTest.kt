package org.jarvis.desktop.features.finance

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Pure (no-FX) coverage for the truncation/tooltip decision the table cell factory relies on. */
class FinanceTableHelpersTest {

    @Test
    fun `short text is neither truncated nor tooltipped`() {
        val short = "Lidl"
        assertEquals(short, FinanceTable.truncate(short, FinanceTable.MAX_CELL_CHARS))
        assertFalse(FinanceTable.needsTooltip(short, FinanceTable.MAX_CELL_CHARS))
    }

    @Test
    fun `long RU text is ellipsized and flagged for a tooltip`() {
        val long = "Общество с ограниченной ответственностью «Кофейня на Тверском бульваре»"
        val truncated = FinanceTable.truncate(long, FinanceTable.MAX_CELL_CHARS)

        assertTrue(long.length > FinanceTable.MAX_CELL_CHARS)
        assertTrue(FinanceTable.needsTooltip(long, FinanceTable.MAX_CELL_CHARS))
        assertTrue(truncated.length <= FinanceTable.MAX_CELL_CHARS)
        assertTrue(truncated.endsWith("…"))
    }

    @Test
    fun `text exactly at the limit is not truncated`() {
        val exact = "x".repeat(FinanceTable.MAX_CELL_CHARS)
        assertEquals(exact, FinanceTable.truncate(exact, FinanceTable.MAX_CELL_CHARS))
        assertFalse(FinanceTable.needsTooltip(exact, FinanceTable.MAX_CELL_CHARS))
    }
}
