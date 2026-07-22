package org.jarvis.lifetracker.controller;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jarvis.lifetracker.dto.FinanceRepairReportDTO;
import org.jarvis.lifetracker.service.FinanceRepairService;
import org.jarvis.lifetracker.util.UserContext;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Admin-only maintenance endpoint for the finance data-integrity repair (Gate 7).
 *
 * <p>Guarded by the {@code X-User-Role: ADMIN} header (set by the gateway JWT filter). The repair
 * defaults to {@code dryRun=true} so an accidental call only REPORTS the rows it would fix; an
 * operator must explicitly pass {@code dryRun=false} to apply. Rows are normalized, never deleted,
 * and every change is returned as an audit trail.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/life/finance/admin")
@RequiredArgsConstructor
public class AdminFinanceController {

    private final FinanceRepairService financeRepairService;

    @PostMapping("/repair-corruption")
    public FinanceRepairReportDTO repairCorruption(
            @RequestParam(name = "dryRun", defaultValue = "true") boolean dryRun,
            HttpServletRequest httpRequest) {
        if (!UserContext.isAdmin(httpRequest)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "admin_required");
        }
        log.warn("finance repair-corruption invoked by user={} dryRun={}",
                UserContext.getUserId(httpRequest), dryRun);
        return financeRepairService.repair(dryRun);
    }
}
