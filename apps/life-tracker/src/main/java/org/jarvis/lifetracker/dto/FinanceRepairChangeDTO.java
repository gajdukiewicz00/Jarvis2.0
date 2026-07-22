package org.jarvis.lifetracker.dto;

/**
 * One field-level change proposed (dry-run) or applied by the finance data repair.
 * Forms the audit trail: the original value is always preserved in {@code oldValue}.
 */
public record FinanceRepairChangeDTO(
        Long expenseId,
        String userId,
        String field,        // "currency" | "category"
        String oldValue,
        String newValue) {
}
