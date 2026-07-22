package org.jarvis.lifetracker.service;

import org.jarvis.lifetracker.domain.EntrySource;
import org.jarvis.lifetracker.domain.Expense;
import org.jarvis.lifetracker.domain.TransactionType;
import org.jarvis.lifetracker.dto.FinanceSummaryDTO;
import org.jarvis.lifetracker.dto.ParsedTransactionDTO;
import org.jarvis.lifetracker.repository.BudgetRepository;
import org.jarvis.lifetracker.repository.ExpenseRepository;
import org.jarvis.lifetracker.repository.FinancialGoalRepository;
import org.jarvis.lifetracker.repository.RecurringTransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.YearMonth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Real-database (H2) tests for the month summary aggregation and finance data integrity:
 * correct aggregation, empty-month is empty (not an error), BigDecimal precision (no float
 * rounding), Unicode/Cyrillic category round-trips through the DB, and duplicate bank-notification
 * imports are caught by the (user_id, dedup_key) constraint.
 */
@DataJpaTest
@ActiveProfiles("test")
class FinanceSummaryDataJpaTest {

    private static final String USER = "user-1";

    @Autowired
    private TestEntityManager entityManager;
    @Autowired
    private ExpenseRepository expenseRepository;
    @Autowired
    private BudgetRepository budgetRepository;
    @Autowired
    private FinancialGoalRepository financialGoalRepository;
    @Autowired
    private RecurringTransactionRepository recurringTransactionRepository;

    private FinanceService financeService;

    @BeforeEach
    void setUp() {
        financeService = new FinanceService(
                expenseRepository, budgetRepository, financialGoalRepository,
                recurringTransactionRepository, new DTOMapper());
    }

    private void persist(BigDecimal amount, TransactionType type, String category, String currency) {
        Expense e = new Expense();
        e.setUserId(USER);
        e.setAmount(amount);
        e.setType(type);
        e.setCategory(category);
        e.setCurrency(currency);
        e.setOccurredAt(LocalDateTime.of(2026, 3, 10, 12, 0));
        entityManager.persist(e);
    }

    @Test
    @DisplayName("valid month returns a correct aggregated summary")
    void validMonthReturnsCorrectSummary() {
        persist(new BigDecimal("1500.00"), TransactionType.INCOME, "Salary", "EUR");
        persist(new BigDecimal("40.00"), TransactionType.EXPENSE, "Groceries", "EUR");
        persist(new BigDecimal("15.00"), TransactionType.EXPENSE, "Transport", "EUR");
        entityManager.flush();
        entityManager.clear();

        FinanceSummaryDTO summary = financeService.summarizeMonth(USER, YearMonth.of(2026, 3));

        assertThat(summary.getMonth()).isEqualTo("2026-03");
        assertThat(summary.getTotalIncome()).isEqualByComparingTo("1500.00");
        assertThat(summary.getTotalExpense()).isEqualByComparingTo("55.00");
        assertThat(summary.getCurrency()).isEqualTo("EUR");
        assertThat(summary.getByCategory()).containsEntry("Groceries", new BigDecimal("40.00"));
        assertThat(summary.getByCategory()).containsEntry("Transport", new BigDecimal("15.00"));
    }

    @Test
    @DisplayName("empty month returns an empty summary, never an error")
    void emptyMonthReturnsEmptySummary() {
        FinanceSummaryDTO summary = financeService.summarizeMonth(USER, YearMonth.of(2026, 7));

        assertThat(summary.getTotalIncome()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(summary.getTotalExpense()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(summary.getCurrency()).isEqualTo("EUR");
        assertThat(summary.getByCategory()).isEmpty();
    }

    @Test
    @DisplayName("Unicode/Cyrillic category round-trips through the database (UTF-8)")
    void cyrillicCategoryRoundTrips() {
        persist(new BigDecimal("54.00"), TransactionType.EXPENSE, "Продукты", "EUR");
        entityManager.flush();
        entityManager.clear();

        FinanceSummaryDTO summary = financeService.summarizeMonth(USER, YearMonth.of(2026, 3));

        assertThat(summary.getByCategory()).containsKey("Продукты");
        assertThat(summary.getByCategory()).containsEntry("Продукты", new BigDecimal("54.00"));
    }

    @Test
    @DisplayName("summary sums use BigDecimal precision, not float rounding")
    void summaryUsesBigDecimalPrecision() {
        // 0.10 + 0.20 == 0.30 exactly with BigDecimal; double arithmetic would yield 0.30000000000000004.
        persist(new BigDecimal("0.10"), TransactionType.EXPENSE, "Groceries", "EUR");
        persist(new BigDecimal("0.20"), TransactionType.EXPENSE, "Groceries", "EUR");
        entityManager.flush();
        entityManager.clear();

        FinanceSummaryDTO summary = financeService.summarizeMonth(USER, YearMonth.of(2026, 3));

        assertThat(summary.getTotalExpense()).isEqualByComparingTo("0.30");
        assertThat(summary.getByCategory().get("Groceries")).isEqualByComparingTo(new BigDecimal("0.30"));
        assertThat(summary.getTotalExpense().subtract(new BigDecimal("0.30")).signum()).isZero();
    }

    @Test
    @DisplayName("duplicate bank-notification import is rejected by the dedup constraint")
    void duplicateBankNotificationRejected() {
        BankNotificationParser parser = new BankNotificationParser();
        String raw = "Platnosc 45.99 PLN Lidl karta *1234";

        ParsedTransactionDTO first = parser.parse(raw);
        ParsedTransactionDTO second = parser.parse(raw);
        // Deterministic: identical raw text yields an identical dedup key.
        assertThat(second.dedupKey()).isEqualTo(first.dedupKey());

        expenseRepository.saveAndFlush(bankExpense(first));

        assertThatThrownBy(() -> expenseRepository.saveAndFlush(bankExpense(second)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private Expense bankExpense(ParsedTransactionDTO parsed) {
        Expense e = new Expense();
        e.setUserId(USER);
        e.setAmount(parsed.amount());
        e.setCurrency(parsed.currency());
        e.setCategory(parsed.category());
        e.setType(parsed.type());
        e.setOccurredAt(parsed.occurredAt());
        e.setSource(EntrySource.AI);
        e.setDedupKey(parsed.dedupKey());
        return e;
    }
}
