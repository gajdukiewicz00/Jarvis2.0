package org.jarvis.lifetracker.controller;

import org.jarvis.lifetracker.dto.FinanceRepairReportDTO;
import org.jarvis.lifetracker.service.FinanceRepairService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AdminFinanceController.class)
@AutoConfigureMockMvc(addFilters = false)
class AdminFinanceControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private FinanceRepairService financeRepairService;

    @Test
    void repairWithoutAdminRoleReturnsForbidden() throws Exception {
        mockMvc.perform(post("/api/v1/life/finance/admin/repair-corruption")
                        .header("X-User-Id", "user-1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("admin_required"));

        verify(financeRepairService, never()).repair(anyBoolean());
    }

    @Test
    void repairWithAdminRoleDefaultsToDryRun() throws Exception {
        when(financeRepairService.repair(true))
                .thenReturn(new FinanceRepairReportDTO(true, 3, 1, 0, List.of()));

        mockMvc.perform(post("/api/v1/life/finance/admin/repair-corruption")
                        .header("X-User-Id", "admin-1")
                        .header("X-User-Role", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.flaggedRows").value(1));

        verify(financeRepairService).repair(true);
    }

    @Test
    void repairWithDryRunFalseApplies() throws Exception {
        when(financeRepairService.repair(false))
                .thenReturn(new FinanceRepairReportDTO(false, 3, 1, 1, List.of()));

        mockMvc.perform(post("/api/v1/life/finance/admin/repair-corruption")
                        .param("dryRun", "false")
                        .header("X-User-Id", "admin-1")
                        .header("X-User-Role", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(false))
                .andExpect(jsonPath("$.appliedChanges").value(1));

        verify(financeRepairService).repair(false);
    }
}
