package org.jarvis.lifetracker.dto;

import java.util.List;

/**
 * Result of a finance data-integrity repair run.
 *
 * <p>{@code dryRun=true} (the default) only REPORTS the rows it would fix — nothing is mutated.
 * {@code dryRun=false} applies the same changes and preserves each original value in
 * {@link FinanceRepairChangeDTO} as an audit trail. Rows are never hard-deleted.
 */
public record FinanceRepairReportDTO(
        boolean dryRun,
        int scannedRows,
        int flaggedRows,
        int appliedChanges,
        List<FinanceRepairChangeDTO> changes) {
}
