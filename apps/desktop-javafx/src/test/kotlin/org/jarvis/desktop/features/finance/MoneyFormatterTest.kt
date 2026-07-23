package org.jarvis.desktop.features.finance

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class MoneyFormatterTest {

    private fun assertParses(raw: String, expected: String) {
        val parsed = MoneyFormatter.parse(raw)
        assertTrue(parsed != null, "expected '$raw' to parse")
        assertEquals(0, BigDecimal(expected).compareTo(parsed), "'$raw' -> $parsed, expected $expected")
    }

    // ---- parsing: separators -------------------------------------------------

    @Test
    fun `parses plain integer and dot decimal`() {
        assertParses("540", "540")
        assertParses("12.30", "12.30")
        assertParses("0.05", "0.05")
    }

    @Test
    fun `parses comma as a decimal separator (RU PL style)`() {
        assertParses("45,00", "45.00")
        assertParses("1,5", "1.5")
    }

    @Test
    fun `parses mixed grouping and decimal - last separator wins`() {
        assertParses("1,234.56", "1234.56")   // US: comma group, dot decimal
        assertParses("1.234,56", "1234.56")   // EU: dot group, comma decimal
        assertParses("1,234,567.89", "1234567.89")
    }

    @Test
    fun `single separator with three trailing digits is treated as thousands`() {
        assertParses("1,234", "1234")
        assertParses("1.234", "1234")
        assertParses("1.000.000", "1000000")
    }

    @Test
    fun `long decimal (four or more places) stays a decimal`() {
        assertParses("12.3456", "12.3456")
    }

    @Test
    fun `parses currency-decorated and spaced amounts`() {
        assertParses("540 RUB", "540")
        assertParses("zł 1 234,56", "1234.56")
        assertParses("  99.99  ", "99.99")
    }

    @Test
    fun `parses negative and parenthesized negatives`() {
        assertParses("-12.30", "-12.30")
        assertParses("(9.99)", "-9.99")
    }

    @Test
    fun `returns null for unparseable input`() {
        assertNull(MoneyFormatter.parse("N/A"))
        assertNull(MoneyFormatter.parse(""))
        assertNull(MoneyFormatter.parse("   "))
        assertNull(MoneyFormatter.parse(null))
        assertNull(MoneyFormatter.parse("abc"))
        assertNull(MoneyFormatter.parse("-"))
    }

    // ---- rounding + grouping -------------------------------------------------

    @Test
    fun `formats with grouping, two decimals and currency suffix`() {
        assertEquals("1,234.56 PLN", MoneyFormatter.format(BigDecimal("1234.564"), "PLN"))
        assertEquals("1,234.57 PLN", MoneyFormatter.format(BigDecimal("1234.565"), "PLN")) // HALF_UP
        assertEquals("1,000,000.00 EUR", MoneyFormatter.format(BigDecimal("1000000"), "EUR"))
    }

    @Test
    fun `formatAmount omits currency and falls back to raw when unparseable`() {
        assertEquals("1,234.56", MoneyFormatter.formatAmount("1.234,56"))
        assertEquals("N/A", MoneyFormatter.formatAmount("N/A"))
    }

    @Test
    fun `format without a currency code has no trailing space`() {
        assertEquals("42.00", MoneyFormatter.format(BigDecimal("42"), ""))
    }

    // ---- multi-currency summation -------------------------------------------

    @Test
    fun `sum ignores unparseable entries and stays Decimal-safe`() {
        val total = MoneyFormatter.sum(listOf("0.1", "0.2", "N/A", "0.3"))
        assertEquals(0, BigDecimal("0.60").compareTo(total)) // 0.1+0.2+0.3 exact, not 0.6000000001
    }

    @Test
    fun `sumByCurrency groups per currency and never mixes them`() {
        val rows = listOf(
            Triple("PLN", "45,00", 0),
            Triple("EUR", "12.30", 0),
            Triple("PLN", "5.00", 0),
            Triple("EUR", "0.70", 0),
            Triple("USD", "bad", 0),
        )
        val totals = MoneyFormatter.sumByCurrency(
            rows,
            currency = { it.first },
            amount = { it.second },
        )
        assertEquals(0, BigDecimal("50.00").compareTo(totals.getValue("PLN")))
        assertEquals(0, BigDecimal("13.00").compareTo(totals.getValue("EUR")))
        assertTrue("USD" !in totals, "an all-unparseable currency contributes no total")
    }

    @Test
    fun `sumByCurrency over 10k multi-currency fixtures produces one total per currency`() {
        val txs = FinanceFixtures.transactions(10_000, multiCurrency = true)
        val totals = MoneyFormatter.sumByCurrency(txs, currency = { it.currency }, amount = { it.amount })
        assertEquals(5, totals.size, "five distinct currencies present")
        totals.values.forEach { assertTrue(it.signum() > 0, "each currency has a positive total") }
    }

    @Test
    fun `formatTotals renders a stable per-currency line`() {
        val totals = linkedMapOf("PLN" to BigDecimal("50.00"), "EUR" to BigDecimal("13.00"))
        assertEquals("50.00 PLN · 13.00 EUR", MoneyFormatter.formatTotals(totals))
        assertEquals("—", MoneyFormatter.formatTotals(emptyMap()))
    }
}
