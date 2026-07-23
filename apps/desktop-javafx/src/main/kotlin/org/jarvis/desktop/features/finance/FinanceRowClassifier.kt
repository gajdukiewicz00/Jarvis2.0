package org.jarvis.desktop.features.finance

import org.jarvis.desktop.features.finance.FinanceReadModel.Transaction

/** How a transaction row should be presented in the table. */
enum class RowKind { OK, INVALID, DUPLICATE, REVIEW }

/**
 * Pure classification of transaction rows so the (virtualized, headless-invisible)
 * table cell/row factories stay trivial and the interesting decisions are unit-testable.
 *
 *  - INVALID  — the amount cannot be parsed as money, the currency is missing, or the
 *               backend flagged it `INVALID`. Rendered with a warning tone but kept readable.
 *  - DUPLICATE — the backend flagged it `DUPLICATE`, or it shares a dedup key with another
 *               row in the same list. Rendered with a clear marker + a resolution action.
 *  - REVIEW   — the backend flagged it `NEEDS_REVIEW` / `REVIEW` / `DRAFT`.
 *  - OK       — everything else.
 */
object FinanceRowClassifier {

    private val REVIEW_STATUSES = setOf("NEEDS_REVIEW", "REVIEW", "DRAFT", "PENDING")

    /** Stable dedup key: merchant + amount + currency + effective date, all normalized. */
    fun keyOf(tx: Transaction): String {
        val merchant = FinanceFilter.merchantOf(tx).trim().lowercase()
        val amount = MoneyFormatter.parse(tx.amount)?.stripTrailingZeros()?.toPlainString()
            ?: tx.amount.trim().lowercase()
        val currency = tx.currency.trim().lowercase()
        val date = FinanceFilter.dateOf(tx).trim().lowercase()
        return "$merchant|$amount|$currency|$date"
    }

    /** Dedup keys that occur more than once in [list] (i.e. the duplicated rows). */
    fun duplicateKeys(list: List<Transaction>): Set<String> {
        val counts = HashMap<String, Int>(list.size)
        for (tx in list) {
            val key = keyOf(tx)
            counts[key] = (counts[key] ?: 0) + 1
        }
        return counts.asSequence().filter { it.value > 1 }.map { it.key }.toHashSet()
    }

    fun isInvalid(tx: Transaction): Boolean =
        tx.status.equals("INVALID", ignoreCase = true) ||
            tx.currency.isBlank() ||
            !MoneyFormatter.isValid(tx.amount)

    fun classify(tx: Transaction, duplicateKeys: Set<String>): RowKind = when {
        isInvalid(tx) -> RowKind.INVALID
        tx.status.equals("DUPLICATE", ignoreCase = true) || keyOf(tx) in duplicateKeys -> RowKind.DUPLICATE
        tx.status.trim().uppercase() in REVIEW_STATUSES -> RowKind.REVIEW
        else -> RowKind.OK
    }
}
