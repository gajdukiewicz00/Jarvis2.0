package org.jarvis.lifetracker.service;

import org.jarvis.lifetracker.domain.Expense;
import org.jarvis.lifetracker.dto.FinanceRepairReportDTO;
import org.jarvis.lifetracker.repository.ExpenseRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the finance corruption repair against a real (H2) database: dry-run reports without
 * mutating, apply normalizes invalid currency + corrupt category while preserving valid data, and
 * re-running is idempotent. Corrupt fixtures are inserted directly (they entered before validation
 * existed), mirroring the audit's poisoned row (currency="апр", category="ые").
 */
@DataJpaTest
@ActiveProfiles("test")
class FinanceRepairServiceTest {

    private static final String CTRL = "\u0001"; // C0 control char (mojibake byte)

    @Autowired
    private TestEntityManager entityManager;

    @Autowired
    private ExpenseRepository expenseRepository;

    private FinanceRepairService repairService;

    private Long badCurrencyId;
    private Long badCategoryId;
    private Long cleanId;

    @BeforeEach
    void setUp() {
        repairService = new FinanceRepairService(expenseRepository);

        // Row mirroring the audit: invalid currency "апр" + valid-but-odd Cyrillic category "ые".
        badCurrencyId = persist("апр", "ые");
        // Row with a control char embedded in the category (true mojibake).
        badCategoryId = persist("EUR", "Food" + CTRL);
        // Clean row that must be left untouched.
        cleanId = persist("USD", "Groceries");
        entityManager.flush();
        entityManager.clear();
    }

    private Long persist(String currency, String category) {
        Expense e = new Expense();
        e.setUserId("user-1");
        e.setAmount(new BigDecimal("54.00"));
        e.setCurrency(currency);
        e.setCategory(category);
        e.setOccurredAt(LocalDateTime.of(2026, 3, 10, 12, 0));
        return entityManager.persist(e).getId();
    }

    @Test
    @DisplayName("dry-run reports the rows it would fix but mutates nothing")
    void dryRunReportsWithoutMutating() {
        FinanceRepairReportDTO report = repairService.repair(true);

        assertThat(report.dryRun()).isTrue();
        assertThat(report.scannedRows()).isEqualTo(3);
        assertThat(report.flaggedRows()).isEqualTo(2);
        assertThat(report.appliedChanges()).isZero();
        assertThat(report.changes()).hasSize(2);

        entityManager.clear();
        assertThat(expenseRepository.findById(badCurrencyId).orElseThrow().getCurrency()).isEqualTo("апр");
        assertThat(expenseRepository.findById(badCategoryId).orElseThrow().getCategory()).isEqualTo("Food" + CTRL);
    }

    @Test
    @DisplayName("apply normalizes invalid currency and corrupt category, preserving valid data")
    void applyNormalizesCorruptRows() {
        FinanceRepairReportDTO report = repairService.repair(false);

        assertThat(report.dryRun()).isFalse();
        assertThat(report.flaggedRows()).isEqualTo(2);
        assertThat(report.appliedChanges()).isEqualTo(2);

        entityManager.flush();
        entityManager.clear();

        Expense fixedCurrency = expenseRepository.findById(badCurrencyId).orElseThrow();
        assertThat(fixedCurrency.getCurrency()).isEqualTo("EUR");
        assertThat(fixedCurrency.getCategory()).isEqualTo("ые"); // valid Cyrillic preserved

        Expense fixedCategory = expenseRepository.findById(badCategoryId).orElseThrow();
        assertThat(fixedCategory.getCategory()).isEqualTo("Food");
        assertThat(fixedCategory.getCurrency()).isEqualTo("EUR");

        Expense clean = expenseRepository.findById(cleanId).orElseThrow();
        assertThat(clean.getCurrency()).isEqualTo("USD");
        assertThat(clean.getCategory()).isEqualTo("Groceries");
    }

    @Test
    @DisplayName("audit trail preserves each original value")
    void auditTrailPreservesOriginalValues() {
        FinanceRepairReportDTO report = repairService.repair(true);

        assertThat(report.changes())
                .anySatisfy(change -> {
                    assertThat(change.field()).isEqualTo("currency");
                    assertThat(change.oldValue()).isEqualTo("апр");
                    assertThat(change.newValue()).isEqualTo("EUR");
                })
                .anySatisfy(change -> {
                    assertThat(change.field()).isEqualTo("category");
                    assertThat(change.oldValue()).isEqualTo("Food" + CTRL);
                    assertThat(change.newValue()).isEqualTo("Food");
                });
    }

    @Test
    @DisplayName("re-running apply after a fix is a no-op (idempotent)")
    void repairIsIdempotent() {
        repairService.repair(false);
        entityManager.flush();
        entityManager.clear();

        FinanceRepairReportDTO second = repairService.repair(false);

        assertThat(second.flaggedRows()).isZero();
        assertThat(second.appliedChanges()).isZero();
        assertThat(second.changes()).isEmpty();
    }
}
