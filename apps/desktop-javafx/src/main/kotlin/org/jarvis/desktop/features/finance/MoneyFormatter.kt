package org.jarvis.desktop.features.finance

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Pure, Decimal-safe money helper for the Finance surfaces.
 *
 * Everything here works on [BigDecimal] — amounts are NEVER routed through
 * [Double], so 10,000 rows can be summed without floating-point drift.
 *
 * Parsing is defensive and locale-tolerant because bank notifications arrive
 * in many shapes (`45,00`, `1 234,56`, `1,234.56`, `1.234,56`, `540 RUB`,
 * `-12.30`, `(9.99)`). Formatting is deterministic (US grouping symbols) so
 * snapshots and unit tests are stable regardless of the host locale.
 *
 * Multi-currency rule: totals are grouped PER currency ([sumByCurrency]).
 * Amounts in different currencies are never added into one number.
 */
object MoneyFormatter {

    /** Money is rendered at two fraction digits, half-up (banker-friendly, deterministic). */
    const val SCALE = 2
    private val ROUNDING = RoundingMode.HALF_UP

    /** Deterministic grouping/decimal symbols so output is host-locale independent. */
    private val OUTPUT_SYMBOLS = DecimalFormatSymbols(Locale.US)

    /**
     * Parse a raw amount string into a [BigDecimal], or `null` when it carries no
     * usable number.
     *
     * Separator heuristic (single most-significant separator wins):
     *  - When BOTH `,` and `.` appear, the LAST one is the decimal separator and
     *    the other is grouping: `1,234.56` -> 1234.56, `1.234,56` -> 1234.56.
     *  - With a single separator kind: 1–2 trailing digits mean a decimal
     *    (`45,00` -> 45.00); exactly 3 trailing digits are treated as grouping
     *    (`1,234` / `1.234` -> 1234, the common thousands case); 4+ trailing
     *    digits are treated as a (long) decimal.
     *  - `-x` and `(x)` are negative.
     */
    fun parse(raw: String?): BigDecimal? {
        if (raw == null) return null
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        val parenthesizedNegative = trimmed.startsWith("(") && trimmed.endsWith(")")
        // Keep only the numeric skeleton: digits, both separators, and a leading sign.
        var s = trimmed.filter { it.isDigit() || it == ',' || it == '.' || it == '-' }
        if (s.isEmpty() || s == "-") return null

        val negative = parenthesizedNegative || s.startsWith("-")
        s = s.replace("-", "")
        if (s.isEmpty()) return null

        val lastComma = s.lastIndexOf(',')
        val lastDot = s.lastIndexOf('.')
        val normalized = when {
            lastComma >= 0 && lastDot >= 0 -> {
                val decimalSep = if (lastComma > lastDot) ',' else '.'
                val groupSep = if (decimalSep == ',') '.' else ','
                s.replace(groupSep.toString(), "").replace(decimalSep, '.')
            }
            lastComma >= 0 -> normalizeSingleSeparator(s, ',')
            lastDot >= 0 -> normalizeSingleSeparator(s, '.')
            else -> s
        }

        val value = runCatching { BigDecimal(normalized) }.getOrNull() ?: return null
        return if (negative) value.negate() else value
    }

    private fun normalizeSingleSeparator(s: String, sep: Char): String {
        val count = s.count { it == sep }
        if (count > 1) return s.replace(sep.toString(), "") // multiple -> grouping only
        val after = s.substringAfterLast(sep)
        return when {
            after.isEmpty() -> s.replace(sep.toString(), "") // trailing separator, e.g. "45,"
            after.length == 3 -> s.replace(sep.toString(), "") // single group of three -> thousands
            else -> s.replace(sep, '.') // 1,2,4+ trailing digits -> decimal
        }
    }

    /** True when [raw] parses to a usable [BigDecimal]. */
    fun isValid(raw: String?): Boolean = parse(raw) != null

    /** Grouped, 2-dp amount WITHOUT a currency (for a dedicated currency column). Falls back to raw. */
    fun formatAmount(raw: String?): String {
        val value = parse(raw) ?: return raw?.trim().orEmpty()
        return grouped(value)
    }

    /** Grouped, 2-dp amount with the currency code as a suffix, e.g. `1,234.56 PLN`. */
    fun format(amount: BigDecimal, currency: String): String {
        val body = grouped(amount)
        val code = currency.trim()
        return if (code.isEmpty()) body else "$body $code"
    }

    /** Grouped, 2-dp amount with currency suffix, parsing [raw] first. Falls back to the raw text. */
    fun formatRaw(raw: String?, currency: String): String {
        val value = parse(raw) ?: return raw?.trim().orEmpty()
        return format(value, currency)
    }

    private fun grouped(amount: BigDecimal): String {
        val scaled = amount.setScale(SCALE, ROUNDING)
        // A fresh DecimalFormat per call keeps this object stateless and thread-safe.
        return DecimalFormat("#,##0.00", OUTPUT_SYMBOLS).format(scaled)
    }

    /** Sum a list of raw amount strings as [BigDecimal]; unparseable entries are skipped. */
    fun sum(rawAmounts: List<String?>): BigDecimal =
        rawAmounts.fold(BigDecimal.ZERO) { acc, raw -> parse(raw)?.let { acc + it } ?: acc }
            .setScale(SCALE, ROUNDING)

    /**
     * Group [items] by currency and sum each group's amount as [BigDecimal].
     * Currencies are never mixed. Insertion order of first-seen currency is preserved.
     * Entries with a blank currency or an unparseable amount are skipped.
     */
    fun <T> sumByCurrency(
        items: List<T>,
        currency: (T) -> String,
        amount: (T) -> String?,
    ): Map<String, BigDecimal> {
        val totals = LinkedHashMap<String, BigDecimal>()
        for (item in items) {
            val code = currency(item).trim()
            if (code.isEmpty()) continue
            val value = parse(amount(item)) ?: continue
            totals[code] = (totals[code] ?: BigDecimal.ZERO) + value
        }
        return totals.mapValues { (_, v) -> v.setScale(SCALE, ROUNDING) }
    }

    /** Render a per-currency total map as `1,234.56 PLN · 42.00 EUR` (stable order). */
    fun formatTotals(totals: Map<String, BigDecimal>): String {
        if (totals.isEmpty()) return "—"
        return totals.entries.joinToString(" · ") { (code, value) -> format(value, code) }
    }
}
