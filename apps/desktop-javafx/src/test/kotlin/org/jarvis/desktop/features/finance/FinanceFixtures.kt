package org.jarvis.desktop.features.finance

import org.jarvis.desktop.features.finance.FinanceReadModel.Transaction

/**
 * Deterministic transaction fixtures for large-table / filtering / money tests.
 *
 * A single factory produces the awkward shapes the Finance table must survive:
 * long merchant/category names (RU/PL), multiple currencies, invalid records
 * (unparseable amount or missing currency), and duplicate records (repeated
 * dedup key).
 */
object FinanceFixtures {

    private val CURRENCIES = listOf("PLN", "EUR", "USD", "RUB", "GBP")
    private val CATEGORIES = listOf("groceries", "transport", "eating-out", "utilities", "salary")

    private const val LONG_MERCHANT =
        "Общество с ограниченной ответственностью «Кофейня на Тверском бульваре, дом 12»"
    private const val LONG_CATEGORY =
        "продукты питания и напитки — супермаркеты и гипермаркеты (расширенная категория)"

    fun transactions(
        n: Int,
        longNames: Boolean = false,
        multiCurrency: Boolean = false,
        withInvalid: Boolean = false,
        withDuplicates: Boolean = false,
    ): List<Transaction> = (0 until n).map { i ->
        when {
            withInvalid && i % 50 == 7 -> invalidRow(i)
            withDuplicates && i % 20 == 0 -> duplicateRow(i)
            else -> normalRow(i, longNames, multiCurrency)
        }
    }

    private fun normalRow(i: Int, longNames: Boolean, multiCurrency: Boolean): Transaction {
        val whole = (i % 5000) + 1
        val cents = (i % 100).toString().padStart(2, '0')
        val month = (i % 12) + 1
        val day = (i % 28) + 1
        return Transaction(
            amount = "$whole.$cents",
            currency = if (multiCurrency) CURRENCIES[i % CURRENCIES.size] else "PLN",
            category = if (longNames) "$LONG_CATEGORY #$i" else CATEGORIES[i % CATEGORIES.size],
            description = if (longNames) "$LONG_MERCHANT №$i" else "Transaction $i",
            createdAt = "2026-%02d-%02dT10:00:00Z".format(month, day),
            merchant = if (longNames) "$LONG_MERCHANT №$i" else "Merchant $i",
            occurredAt = "2026-%02d-%02d".format(month, day),
            source = if (i % 3 == 0) "sms" else "manual",
            type = "EXPENSE",
            status = "",
        )
    }

    /** Same dedup key across all such rows -> flagged DUPLICATE by [FinanceRowClassifier]. */
    private fun duplicateRow(i: Int): Transaction = Transaction(
        amount = "99.99",
        currency = "PLN",
        category = "groceries",
        description = "Duplicate Co repeated charge",
        createdAt = "2026-01-01T10:00:00Z",
        merchant = "Duplicate Co",
        occurredAt = "2026-01-01",
        source = "sms",
        type = "EXPENSE",
        status = "",
    )

    /** Unparseable amount or missing currency -> flagged INVALID (but still rendered). */
    private fun invalidRow(i: Int): Transaction = Transaction(
        amount = if (i % 2 == 0) "N/A" else "12.00",
        currency = if (i % 2 == 0) "USD" else "",
        category = "unknown",
        description = "Corrupt import row $i",
        createdAt = "2026-03-15T10:00:00Z",
        merchant = "Broken Merchant $i",
        occurredAt = "2026-03-15",
        source = "import",
        type = "EXPENSE",
        status = "INVALID",
    )
}
