package com.custoking.ims.platformservice.api;

import com.custoking.ims.platformservice.api.compat.ReportingPublicCompatibilityController;
import com.custoking.ims.platformservice.persistence.ReportingCommandRepository;
import com.custoking.ims.platformservice.persistence.ReportingReadRepository;
import com.custoking.ims.platformservice.security.TenantContext;
import com.custoking.ims.platformservice.security.TenantContextFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The fee defaulters list carries student names, parents' phone numbers and amounts due. Every
 * school role holds report:read (it loads the workspace), so report:read alone let Teachers and
 * Operators read it; it now also needs fee:read, on both the canonical and the legacy route.
 */
class FeeDefaultersPermissionTest {
    private final ReportingReadRepository repo = mock(ReportingReadRepository.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
                    new ReportingReadController(repo, mock(ReportingCommandRepository.class), "tok"),
                    new ReportingPublicCompatibilityController(repo, mock(ReportingCommandRepository.class), "tok"))
            .addFilters(new TenantContextFilter()).build();

    @AfterEach void cleanup() { TenantContext.clear(); }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/reporting/fee-defaulters", "/api/v1/dashboard/finance/fee-defaulters"})
    void teachersAndOperatorsWithoutFeeReadAreRefused(String path) throws Exception {
        for (String role : new String[] {"TEACHER", "OPERATIONS"}) {
            mvc.perform(get(path).header("X-Reporting-Service-Token", "tok")
                            .header("X-Authenticated-Role", role).header("X-Authenticated-School-Id", "10")
                            .header("X-Authenticated-Permissions", "report:read,attendance:read,student:read"))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(repo);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/reporting/fee-defaulters", "/api/v1/dashboard/finance/fee-defaulters"})
    void feeReadersStillGetTheirOwnSchoolsList(String path) throws Exception {
        for (String role : new String[] {"ADMIN", "ACCOUNTANT", "VIEWER"}) {
            reset(repo);
            when(repo.feeDefaulters(eq(10L), any(), any(), any(), any(), anyInt(), anyInt())).thenReturn(Map.of("items", java.util.List.of()));
            mvc.perform(get(path).header("X-Reporting-Service-Token", "tok")
                            .header("X-Authenticated-Role", role).header("X-Authenticated-School-Id", "10")
                            .header("X-Authenticated-Permissions", "report:read,fee:read"))
                    .andExpect(status().isOk());
            verify(repo).feeDefaulters(eq(10L), any(), any(), any(), any(), anyInt(), anyInt());
        }
    }
}
