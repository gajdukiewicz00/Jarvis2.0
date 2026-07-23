package org.jarvis.desktop.features.finance

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.service.LifeExpenseRequestFactory
import java.math.BigDecimal

/**
 * Read model for the Finance panel.
 *
 * Wires the life-tracker finance surface:
 *  - parse a bank notification -> POST /api/v1/life/finance/parse-notification
 *  - list recent transactions  -> GET  /api/v1/life/finance/expenses
 *  - add a manual expense       -> POST /api/v1/life/finance/expenses
 *  - monthly summary            -> GET  /api/v1/life/finance/summary/month?month=YYYY-MM
 *
 * The expenses endpoint returns richer fields than the legacy [org.jarvis.desktop.model.ExpenseDTO]
 * exposes (merchant, occurredAt, source, type, status); those were previously dropped by
 * `ignoreUnknownKeys`. Here we parse the raw JSON defensively with Jackson so the table can
 * surface them, while keeping the amount on the wire as a String (formatting is Decimal-safe
 * via [MoneyFormatter], never Double).
 *
 * Open so tests can inject a fixture-backed fake without a live server.
 */
open class FinanceReadModel(
    private val apiClient: ApiClient
) {
    private val objectMapper = jacksonObjectMapper()
    private val expenseFactory = LifeExpenseRequestFactory()

    data class Transaction(
        val amount: String,
        val currency: String,
        val category: String,
        val description: String,
        val createdAt: String,
        val merchant: String = "",
        val occurredAt: String = "",
        val source: String = "",
        val type: String = "",
        val status: String = "",
    )

    data class ParsedNotification(
        val amount: String,
        val currency: String,
        val category: String,
        val merchant: String,
        val raw: String
    )

    /** Monthly rollup from the life-tracker `FinanceSummaryDTO`; amounts are Decimal-safe. */
    data class FinanceSummary(
        val month: String,
        val totalIncome: BigDecimal,
        val totalExpense: BigDecimal,
        val currency: String,
        val byCategory: Map<String, BigDecimal>,
    ) {
        val net: BigDecimal get() = totalIncome.subtract(totalExpense)
    }

    open fun listTransactions(): List<Transaction> {
        val response = apiClient.get("/life/finance/expenses")
        val root = runCatching { objectMapper.readTree(response) }.getOrNull() ?: return emptyList()
        if (!root.isArray) return emptyList()
        return root.map(::parseTransaction).reversed().take(RECENT_LIMIT)
    }

    open fun parseNotification(text: String): ParsedNotification {
        val payload = objectMapper.createObjectNode().apply {
            put("text", text.trim())
            put("notification", text.trim())
        }
        val response = apiClient.post("/life/finance/parse-notification", objectMapper.writeValueAsString(payload))
        val root = objectMapper.readTree(response)
        return ParsedNotification(
            amount = firstNonBlank(root.path("amount").textOrNull(), root.at("/expense/amount").textOrNull()) ?: "?",
            currency = firstNonBlank(root.path("currency").textOrNull(), root.at("/expense/currency").textOrNull()) ?: "",
            category = firstNonBlank(root.path("category").textOrNull(), root.at("/expense/category").textOrNull()) ?: "uncategorized",
            merchant = firstNonBlank(
                root.path("merchant").textOrNull(),
                root.path("description").textOrNull(),
                root.at("/expense/description").textOrNull()
            ) ?: "",
            raw = response
        )
    }

    open fun addExpense(amount: BigDecimal, currency: String, category: String, description: String?): Transaction {
        val body = expenseFactory.create(
            amount = amount,
            currency = currency,
            category = category,
            description = description,
            userId = null
        )
        apiClient.post("/life/finance/expenses", body)
        return Transaction(
            amount = amount.toPlainString(),
            currency = currency,
            category = category,
            description = description ?: "",
            createdAt = "",
            merchant = description ?: "",
        )
    }

    /**
     * Monthly summary for [month] (`YYYY-MM`, or the current month when null). Throws when the
     * endpoint is unavailable so the caller can degrade honestly (show "Unavailable" + retry)
     * rather than fabricate totals.
     */
    open fun summarizeMonth(month: String? = null): FinanceSummary {
        val query = month?.trim()?.takeIf { it.isNotEmpty() }?.let { "?month=$it" }.orEmpty()
        val root = objectMapper.readTree(apiClient.get("/life/finance/summary/month$query"))
        val byCategory = LinkedHashMap<String, BigDecimal>()
        root.path("byCategory").fields().forEach { (name, value) ->
            value.textOrNull()?.let { raw -> MoneyFormatter.parse(raw)?.let { byCategory[name] = it } }
        }
        return FinanceSummary(
            month = root.path("month").textOrNull() ?: month.orEmpty(),
            totalIncome = decimalOrZero(root.path("totalIncome")),
            totalExpense = decimalOrZero(root.path("totalExpense")),
            currency = root.path("currency").textOrNull() ?: "",
            byCategory = byCategory,
        )
    }

    private fun parseTransaction(node: JsonNode): Transaction = Transaction(
        amount = node.path("amount").textOrNull() ?: "",
        currency = node.path("currency").textOrNull() ?: "",
        category = node.path("category").textOrNull() ?: "uncategorized",
        description = node.path("description").textOrNull() ?: "",
        createdAt = node.path("createdAt").textOrNull() ?: "",
        merchant = node.path("merchant").textOrNull() ?: "",
        occurredAt = firstNonBlank(node.path("occurredAt").textOrNull(), node.path("occurredOn").textOrNull()) ?: "",
        source = node.path("source").textOrNull() ?: "",
        type = node.path("type").textOrNull() ?: "",
        status = node.path("status").textOrNull() ?: "",
    )

    private fun decimalOrZero(node: JsonNode): BigDecimal =
        node.textOrNull()?.let { MoneyFormatter.parse(it) } ?: BigDecimal.ZERO

    private fun firstNonBlank(vararg values: String?): String? =
        values.firstOrNull { !it.isNullOrBlank() }

    private fun JsonNode.textOrNull(): String? =
        if (isMissingNode || isNull) null else asText(null)?.takeIf { it.isNotBlank() }

    companion object {
        /** The expenses endpoint is unpaged; cap the recent list client-side. */
        const val RECENT_LIMIT = 20
    }
}
