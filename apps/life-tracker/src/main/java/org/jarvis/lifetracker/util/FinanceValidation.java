package org.jarvis.lifetracker.util;

import java.text.Normalizer;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Currency;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Boundary validation and normalization for the finance write paths (Gate 7).
 *
 * <p>Central, dependency-free helpers so every entry point (controllers, tool controller,
 * repair job) enforces the exact same rules — instead of each call site re-implementing
 * (or, historically, skipping) validation and letting corrupt rows such as
 * {@code currency="апр"} / {@code category="ые"} poison the month summary.
 *
 * <ul>
 *   <li>{@link #parseMonth(String)} — strict {@code YYYY-MM}; invalid input throws
 *       {@link IllegalArgumentException} (mapped to HTTP 400 by the global handler) instead of a
 *       raw {@link java.time.format.DateTimeParseException} (which surfaced as HTTP 500).</li>
 *   <li>{@link #normalizeCurrency(String)} — strict ISO-4217 (JDK {@link Currency} table);
 *       rejects non-codes like {@code "апр"}.</li>
 *   <li>{@link #sanitizeCategory(String)} — UTF-8-safe normalization that preserves legitimate
 *       Unicode (Cyrillic, accents) but strips control / replacement (mojibake) characters.</li>
 * </ul>
 */
public final class FinanceValidation {

    /** Applied by callers when currency is absent; also the repair fallback for unknown currency. */
    public static final String DEFAULT_CURRENCY = "EUR";
    public static final String DEFAULT_CATEGORY = "Uncategorized";

    /** Matches the {@code expense.category} column length. */
    private static final int MAX_CATEGORY_LENGTH = 100;

    private static final DateTimeFormatter MONTH_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM");

    /** Strict {@code YYYY-MM}: four-digit year, dash, month 01-12. */
    private static final Pattern MONTH_PATTERN = Pattern.compile("^\\d{4}-(0[1-9]|1[0-2])$");

    /** ISO-4217 alphabetic codes are exactly three ASCII letters. */
    private static final Pattern CURRENCY_CODE = Pattern.compile("[A-Za-z]{3}");

    /** C0 controls, DEL, C1 controls and the Unicode replacement char (the classic mojibake signal). */
    private static final Pattern CONTROL_OR_REPLACEMENT = Pattern.compile("[\\x00-\\x1F\\x7F-\\x9F\\x{FFFD}]");

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private FinanceValidation() {
    }

    /**
     * Parses a {@code YYYY-MM} month string.
     *
     * @throws IllegalArgumentException with a client-friendly message when the value is null or not a
     *         valid {@code YYYY-MM} (surfaced as a structured 400, not a raw 500).
     */
    public static YearMonth parseMonth(String month) {
        if (month == null || !MONTH_PATTERN.matcher(month.trim()).matches()) {
            throw new IllegalArgumentException(
                    "month must be in YYYY-MM format (e.g. 2026-03), got: " + month);
        }
        return YearMonth.parse(month.trim(), MONTH_FORMAT);
    }

    /**
     * Normalizes a user-supplied currency to a canonical uppercase ISO-4217 code.
     *
     * @return the normalized code, or {@code null} when the input is null/blank so the caller can
     *         apply its own default ({@link #DEFAULT_CURRENCY}).
     * @throws IllegalArgumentException when a non-blank value is not a valid ISO-4217 code.
     */
    public static String normalizeCurrency(String currency) {
        if (currency == null || currency.isBlank()) {
            return null;
        }
        String code = currency.trim().toUpperCase(Locale.ROOT);
        if (!isValidCurrency(code)) {
            throw new IllegalArgumentException(
                    "currency must be a valid ISO-4217 code, got: " + currency);
        }
        return code;
    }

    /** Convenience for write paths: normalized code, or {@link #DEFAULT_CURRENCY} when null/blank. */
    public static String normalizeCurrencyOrDefault(String currency) {
        String normalized = normalizeCurrency(currency);
        return normalized != null ? normalized : DEFAULT_CURRENCY;
    }

    /** True when {@code currency} is a valid ISO-4217 alphabetic code (case-insensitive). */
    public static boolean isValidCurrency(String currency) {
        if (currency == null) {
            return false;
        }
        String code = currency.trim();
        if (!CURRENCY_CODE.matcher(code).matches()) {
            return false;
        }
        try {
            Currency.getInstance(code.toUpperCase(Locale.ROOT));
            return true;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    /**
     * Non-throwing category normalizer. Applies Unicode NFC, replaces control / replacement
     * characters with spaces, collapses whitespace, trims, truncates to the column length, and
     * coerces blank to {@link #DEFAULT_CATEGORY}. Legitimate Unicode (Cyrillic, accented Latin,
     * emoji) is preserved so international categories round-trip unchanged.
     */
    public static String sanitizeCategory(String category) {
        if (category == null) {
            return DEFAULT_CATEGORY;
        }
        String normalized = Normalizer.normalize(category, Normalizer.Form.NFC);
        String withoutControl = CONTROL_OR_REPLACEMENT.matcher(normalized).replaceAll(" ");
        String collapsed = WHITESPACE.matcher(withoutControl).replaceAll(" ").trim();
        if (collapsed.isEmpty()) {
            return DEFAULT_CATEGORY;
        }
        if (collapsed.length() > MAX_CATEGORY_LENGTH) {
            collapsed = collapsed.substring(0, MAX_CATEGORY_LENGTH).trim();
        }
        return collapsed;
    }

    /**
     * True when {@code category} carries control / replacement characters (or stray whitespace)
     * that {@link #sanitizeCategory} would rewrite. A null category is treated as "handled by
     * default", not corrupt. Note: valid-but-odd Cyrillic fragments (e.g. {@code "ые"}) are NOT
     * flagged here — those rows are caught instead via their invalid currency.
     */
    public static boolean hasCorruptCategory(String category) {
        if (category == null) {
            return false;
        }
        return !category.equals(sanitizeCategory(category));
    }
}
