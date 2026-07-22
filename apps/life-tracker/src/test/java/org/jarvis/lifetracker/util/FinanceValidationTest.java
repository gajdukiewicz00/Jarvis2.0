package org.jarvis.lifetracker.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.YearMonth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FinanceValidationTest {

    // Unicode replacement char U+FFFD (the classic mojibake signal) and sample C0 control chars
    // (0x01, 0x07) — the kinds of bytes that must be scrubbed from a category before storage.
    private static final String REPLACEMENT = "�";
    private static final String CONTROL = "";

    @Nested
    class ParseMonth {
        @Test
        @DisplayName("parses a valid YYYY-MM value")
        void parsesValidMonth() {
            assertThat(FinanceValidation.parseMonth("2026-03")).isEqualTo(YearMonth.of(2026, 3));
            assertThat(FinanceValidation.parseMonth(" 2026-12 ")).isEqualTo(YearMonth.of(2026, 12));
        }

        @Test
        @DisplayName("rejects malformed / out-of-range / null month")
        void rejectsInvalidMonth() {
            for (String bad : new String[] {"not-a-month", "2026-13", "2026-00", "2026/03", "2026-3", "202603", null}) {
                assertThatThrownBy(() -> FinanceValidation.parseMonth(bad))
                        .isInstanceOf(IllegalArgumentException.class)
                        .hasMessageContaining("YYYY-MM");
            }
        }
    }

    @Nested
    class Currency {
        @Test
        @DisplayName("normalizes valid ISO-4217 codes and uppercases/trims")
        void normalizesValidCurrency() {
            assertThat(FinanceValidation.normalizeCurrency("EUR")).isEqualTo("EUR");
            assertThat(FinanceValidation.normalizeCurrency(" usd ")).isEqualTo("USD");
            assertThat(FinanceValidation.normalizeCurrency("pln")).isEqualTo("PLN");
        }

        @Test
        @DisplayName("returns null for null/blank so caller applies its default")
        void nullForBlank() {
            assertThat(FinanceValidation.normalizeCurrency(null)).isNull();
            assertThat(FinanceValidation.normalizeCurrency("   ")).isNull();
            assertThat(FinanceValidation.normalizeCurrencyOrDefault(null)).isEqualTo("EUR");
        }

        @Test
        @DisplayName("rejects invalid currency including the Cyrillic mojibake 'апр'")
        void rejectsInvalidCurrency() {
            for (String bad : new String[] {"апр", "ZZZ", "EU", "EURO", "12", "$$$"}) {
                assertThatThrownBy(() -> FinanceValidation.normalizeCurrency(bad))
                        .isInstanceOf(IllegalArgumentException.class)
                        .hasMessageContaining("ISO-4217");
            }
        }

        @Test
        @DisplayName("isValidCurrency is case-insensitive and rejects non-codes")
        void isValidCurrency() {
            assertThat(FinanceValidation.isValidCurrency("EUR")).isTrue();
            assertThat(FinanceValidation.isValidCurrency("usd")).isTrue();
            assertThat(FinanceValidation.isValidCurrency("апр")).isFalse();
            assertThat(FinanceValidation.isValidCurrency("EU")).isFalse();
            assertThat(FinanceValidation.isValidCurrency(null)).isFalse();
        }
    }

    @Nested
    class SanitizeCategory {
        @Test
        @DisplayName("preserves legitimate Unicode (Cyrillic) categories unchanged")
        void preservesCyrillic() {
            // "Продукты" (groceries); "ые" is the audit's poisoned-but-valid Cyrillic fragment.
            assertThat(FinanceValidation.sanitizeCategory("Продукты")).isEqualTo("Продукты");
            assertThat(FinanceValidation.sanitizeCategory("Café")).isEqualTo("Café");
            assertThat(FinanceValidation.sanitizeCategory("ые")).isEqualTo("ые");
        }

        @Test
        @DisplayName("coerces null/blank to the default category")
        void defaultsBlank() {
            assertThat(FinanceValidation.sanitizeCategory(null)).isEqualTo("Uncategorized");
            assertThat(FinanceValidation.sanitizeCategory("   ")).isEqualTo("Uncategorized");
        }

        @Test
        @DisplayName("strips control and replacement (mojibake) characters")
        void stripsControlAndReplacement() {
            assertThat(FinanceValidation.sanitizeCategory("Food" + CONTROL)).isEqualTo("Food");
            String cleaned = FinanceValidation.sanitizeCategory("bad" + REPLACEMENT + "value");
            assertThat(cleaned).doesNotContain(REPLACEMENT);
            assertThat(cleaned.chars().anyMatch(c -> c < 0x20 || (c >= 0x7F && c <= 0x9F))).isFalse();
        }

        @Test
        @DisplayName("truncates to the 100-char column length")
        void truncatesToColumnLength() {
            String longCategory = "x".repeat(250);
            assertThat(FinanceValidation.sanitizeCategory(longCategory)).hasSize(100);
        }

        @Test
        @DisplayName("hasCorruptCategory flags control/replacement chars but not valid Cyrillic")
        void hasCorruptCategory() {
            assertThat(FinanceValidation.hasCorruptCategory("Groceries")).isFalse();
            assertThat(FinanceValidation.hasCorruptCategory("Продукты")).isFalse();
            assertThat(FinanceValidation.hasCorruptCategory("ые")).isFalse();
            assertThat(FinanceValidation.hasCorruptCategory(null)).isFalse();
            assertThat(FinanceValidation.hasCorruptCategory("Food" + CONTROL)).isTrue();
            assertThat(FinanceValidation.hasCorruptCategory("bad" + REPLACEMENT)).isTrue();
        }
    }
}
