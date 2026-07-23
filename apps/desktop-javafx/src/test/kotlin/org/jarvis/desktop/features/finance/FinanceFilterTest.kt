package org.jarvis.desktop.features.finance

import org.jarvis.desktop.features.finance.FinanceReadModel.Transaction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FinanceFilterTest {

    private fun tx(
        amount: String = "10.00",
        currency: String = "PLN",
        category: String = "groceries",
        merchant: String = "Lidl",
        occurredAt: String = "2026-07-01",
        description: String = "",
    ) = Transaction(
        amount = amount, currency = currency, category = category,
        description = description, createdAt = "2026-07-01T10:00:00Z",
        merchant = merchant, occurredAt = occurredAt,
    )

    private val sample = listOf(
        tx(merchant = "Lidl", category = "groceries", currency = "PLN", occurredAt = "2026-07-01"),
        tx(merchant = "Uber", category = "transport", currency = "EUR", occurredAt = "2026-07-15"),
        tx(merchant = "Żabka", category = "groceries", currency = "PLN", occurredAt = "2026-06-20"),
        tx(merchant = "Netflix", category = "entertainment", currency = "USD", occurredAt = "2026-07-30"),
    )

    @Test
    fun `empty query returns the full list unchanged`() {
        assertEquals(sample, FinanceFilter.apply(sample, FinanceQuery()))
    }

    @Test
    fun `month filter matches the effective date prefix`() {
        val july = FinanceFilter.apply(sample, FinanceQuery(month = "2026-07"))
        assertEquals(3, july.size)
        assertTrue(july.none { it.merchant == "Żabka" })
    }

    @Test
    fun `category and currency filters are case-insensitive`() {
        val groceriesPln = FinanceFilter.apply(sample, FinanceQuery(category = "GROCERIES", currency = "pln"))
        assertEquals(2, groceriesPln.size)
        assertTrue(groceriesPln.all { it.category == "groceries" && it.currency == "PLN" })
    }

    @Test
    fun `search matches across merchant, category, currency and amount`() {
        assertEquals(1, FinanceFilter.apply(sample, FinanceQuery(search = "uber")).size)
        assertEquals(1, FinanceFilter.apply(sample, FinanceQuery(search = "netflix")).size)
        assertEquals(2, FinanceFilter.apply(sample, FinanceQuery(search = "groceries")).size)
    }

    @Test
    fun `combined filters intersect`() {
        val result = FinanceFilter.apply(sample, FinanceQuery(month = "2026-07", currency = "PLN"))
        assertEquals(1, result.size)
        assertEquals("Lidl", result.first().merchant)
    }

    @Test
    fun `distinct option extractors are sorted and de-duplicated`() {
        assertEquals(listOf("2026-07", "2026-06"), FinanceFilter.months(sample))
        assertEquals(listOf("entertainment", "groceries", "transport"), FinanceFilter.categories(sample))
        assertEquals(listOf("EUR", "PLN", "USD"), FinanceFilter.currencies(sample))
    }

    @Test
    fun `dateOf and merchantOf prefer occurred over created and merchant over description`() {
        val t = tx(merchant = "", description = "fallback desc", occurredAt = "")
        assertEquals("2026-07-01T10:00:00Z", FinanceFilter.dateOf(t))
        assertEquals("fallback desc", FinanceFilter.merchantOf(t))
    }

    @Test
    fun `filtering 10k fixtures by a single month is a strict subset`() {
        val txs = FinanceFilter.apply(FinanceFixtures.transactions(10_000), FinanceQuery(month = "2026-01"))
        assertTrue(txs.isNotEmpty())
        assertTrue(txs.all { FinanceFilter.dateOf(it).startsWith("2026-01") })
        assertFalse(txs.size == 10_000)
    }
}
