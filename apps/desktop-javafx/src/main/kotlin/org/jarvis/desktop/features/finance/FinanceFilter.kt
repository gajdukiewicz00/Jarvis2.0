package org.jarvis.desktop.features.finance

import org.jarvis.desktop.features.finance.FinanceReadModel.Transaction

/**
 * Immutable filter query for the transactions table. A `null`/blank field means
 * "no constraint on that dimension".
 */
data class FinanceQuery(
    val month: String? = null, // "YYYY-MM"
    val category: String? = null,
    val currency: String? = null,
    val search: String? = null,
) {
    val isEmpty: Boolean
        get() = month.isNullOrBlank() &&
            category.isNullOrBlank() &&
            currency.isNullOrBlank() &&
            search.isNullOrBlank()
}

/**
 * Pure, allocation-light filtering + option extraction over a transaction list.
 *
 * Kept entirely free of JavaFX so it can be unit-tested directly and run on a
 * worker thread over 10,000 rows without touching the scene graph.
 */
object FinanceFilter {

    /** The effective date of a transaction: prefer the bank-reported occurred date, else createdAt. */
    fun dateOf(tx: Transaction): String =
        tx.occurredAt.ifBlank { tx.createdAt }

    /** The effective display label for the merchant/description column. */
    fun merchantOf(tx: Transaction): String =
        tx.merchant.ifBlank { tx.description }

    fun apply(list: List<Transaction>, query: FinanceQuery): List<Transaction> {
        if (query.isEmpty) return list
        return list.filter { matches(it, query) }
    }

    fun matches(tx: Transaction, query: FinanceQuery): Boolean {
        query.month?.takeIf { it.isNotBlank() }?.let { month ->
            if (!dateOf(tx).startsWith(month)) return false
        }
        query.category?.takeIf { it.isNotBlank() }?.let { category ->
            if (!tx.category.equals(category, ignoreCase = true)) return false
        }
        query.currency?.takeIf { it.isNotBlank() }?.let { currency ->
            if (!tx.currency.equals(currency, ignoreCase = true)) return false
        }
        query.search?.trim()?.takeIf { it.isNotEmpty() }?.let { needle ->
            if (!containsSearch(tx, needle)) return false
        }
        return true
    }

    private fun containsSearch(tx: Transaction, needle: String): Boolean {
        val haystacks = sequenceOf(
            tx.merchant, tx.description, tx.category, tx.currency,
            tx.amount, dateOf(tx), tx.source, tx.type, tx.status,
        )
        return haystacks.any { it.contains(needle, ignoreCase = true) }
    }

    /** Distinct months present, newest first, as `YYYY-MM`. */
    fun months(list: List<Transaction>): List<String> =
        list.asSequence()
            .map { dateOf(it) }
            .filter { it.length >= 7 }
            .map { it.substring(0, 7) }
            .distinct()
            .sortedDescending()
            .toList()

    /** Distinct non-blank categories, alphabetically. */
    fun categories(list: List<Transaction>): List<String> =
        list.asSequence()
            .map { it.category.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedBy { it.lowercase() }
            .toList()

    /** Distinct non-blank currencies, alphabetically. */
    fun currencies(list: List<Transaction>): List<String> =
        list.asSequence()
            .map { it.currency.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedBy { it.lowercase() }
            .toList()
}
