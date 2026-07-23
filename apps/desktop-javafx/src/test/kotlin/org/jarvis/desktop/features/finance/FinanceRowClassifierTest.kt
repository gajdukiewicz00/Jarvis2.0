package org.jarvis.desktop.features.finance

import org.jarvis.desktop.features.finance.FinanceReadModel.Transaction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FinanceRowClassifierTest {

    private fun tx(
        amount: String = "10.00",
        currency: String = "PLN",
        merchant: String = "Lidl",
        occurredAt: String = "2026-07-01",
        status: String = "",
    ) = Transaction(
        amount = amount, currency = currency, category = "groceries",
        description = "", createdAt = "2026-07-01T10:00:00Z",
        merchant = merchant, occurredAt = occurredAt, status = status,
    )

    @Test
    fun `unparseable amount or missing currency is INVALID`() {
        assertTrue(FinanceRowClassifier.isInvalid(tx(amount = "N/A")))
        assertTrue(FinanceRowClassifier.isInvalid(tx(currency = "")))
        assertEquals(RowKind.INVALID, FinanceRowClassifier.classify(tx(amount = "N/A"), emptySet()))
    }

    @Test
    fun `backend status flags win`() {
        assertEquals(RowKind.INVALID, FinanceRowClassifier.classify(tx(status = "INVALID"), emptySet()))
        assertEquals(RowKind.DUPLICATE, FinanceRowClassifier.classify(tx(status = "DUPLICATE"), emptySet()))
        assertEquals(RowKind.REVIEW, FinanceRowClassifier.classify(tx(status = "NEEDS_REVIEW"), emptySet()))
    }

    @Test
    fun `duplicate keys are detected across identical rows`() {
        val a = tx(merchant = "Duplicate Co", amount = "99.99", occurredAt = "2026-01-01")
        val b = tx(merchant = "Duplicate Co", amount = "99.99", occurredAt = "2026-01-01")
        val unique = tx(merchant = "Solo", amount = "1.00", occurredAt = "2026-02-02")
        val keys = FinanceRowClassifier.duplicateKeys(listOf(a, b, unique))

        assertTrue(FinanceRowClassifier.keyOf(a) in keys)
        assertTrue(FinanceRowClassifier.keyOf(unique) !in keys)
        assertEquals(RowKind.DUPLICATE, FinanceRowClassifier.classify(a, keys))
        assertEquals(RowKind.OK, FinanceRowClassifier.classify(unique, keys))
    }

    @Test
    fun `amount is normalized before keying so 99,99 and 99_99 collide`() {
        val comma = tx(amount = "99,99")
        val dot = tx(amount = "99.99")
        assertEquals(FinanceRowClassifier.keyOf(comma), FinanceRowClassifier.keyOf(dot))
    }

    @Test
    fun `plain valid row is OK`() {
        assertEquals(RowKind.OK, FinanceRowClassifier.classify(tx(), emptySet()))
    }

    @Test
    fun `fixtures with duplicates and invalids classify into the expected buckets`() {
        val txs = FinanceFixtures.transactions(1000, withInvalid = true, withDuplicates = true)
        val keys = FinanceRowClassifier.duplicateKeys(txs)
        val kinds = txs.groupingBy { FinanceRowClassifier.classify(it, keys) }.eachCount()

        assertTrue((kinds[RowKind.INVALID] ?: 0) > 0, "expected some invalid rows")
        assertTrue((kinds[RowKind.DUPLICATE] ?: 0) > 0, "expected some duplicate rows")
        assertTrue((kinds[RowKind.OK] ?: 0) > 0, "expected some clean rows")
    }
}
