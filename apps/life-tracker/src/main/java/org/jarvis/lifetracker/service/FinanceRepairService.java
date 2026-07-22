package org.jarvis.lifetracker.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jarvis.lifetracker.domain.Expense;
import org.jarvis.lifetracker.dto.FinanceRepairChangeDTO;
import org.jarvis.lifetracker.dto.FinanceRepairReportDTO;
import org.jarvis.lifetracker.repository.ExpenseRepository;
import org.jarvis.lifetracker.util.FinanceValidation;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * Idempotent, dry-run-capable repair for finance data corruption (Gate 7).
 *
 * <p>Targets rows whose {@code currency} is not a valid ISO-4217 code (e.g. {@code "апр"}) or whose
 * {@code category} carries control / replacement (mojibake) characters. Invalid currency is
 * normalized to {@link FinanceValidation#DEFAULT_CURRENCY} (its true value is unknowable, so the
 * original is preserved in the returned audit trail for operator review); corrupt category is
 * rewritten by {@link FinanceValidation#sanitizeCategory}.
 *
 * <p>Rows are never deleted. In {@code dryRun} mode nothing is written — the report lists exactly
 * what would change. Re-running after an apply is a no-op (the fixed values are already valid).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FinanceRepairService {

    private final ExpenseRepository expenseRepository;

    @Transactional
    public FinanceRepairReportDTO repair(boolean dryRun) {
        List<Expense> all = expenseRepository.findAll();
        List<FinanceRepairChangeDTO> changes = new ArrayList<>();
        int flaggedRows = 0;
        int appliedChanges = 0;

        for (Expense expense : all) {
            boolean rowFlagged = false;

            String currency = expense.getCurrency();
            if (currency != null && !FinanceValidation.isValidCurrency(currency)) {
                changes.add(new FinanceRepairChangeDTO(
                        expense.getId(), expense.getUserId(), "currency",
                        currency, FinanceValidation.DEFAULT_CURRENCY));
                rowFlagged = true;
                if (!dryRun) {
                    expense.setCurrency(FinanceValidation.DEFAULT_CURRENCY);
                    appliedChanges++;
                }
            }

            String category = expense.getCategory();
            if (FinanceValidation.hasCorruptCategory(category)) {
                String sanitized = FinanceValidation.sanitizeCategory(category);
                changes.add(new FinanceRepairChangeDTO(
                        expense.getId(), expense.getUserId(), "category",
                        category, sanitized));
                rowFlagged = true;
                if (!dryRun) {
                    expense.setCategory(sanitized);
                    appliedChanges++;
                }
            }

            if (rowFlagged) {
                flaggedRows++;
                if (!dryRun) {
                    expenseRepository.save(expense);
                }
            }
        }

        log.info("finance repair {} scanned={} flaggedRows={} changes={} applied={}",
                dryRun ? "DRY-RUN" : "APPLY", all.size(), flaggedRows, changes.size(), appliedChanges);

        return new FinanceRepairReportDTO(dryRun, all.size(), flaggedRows, appliedChanges, changes);
    }
}
