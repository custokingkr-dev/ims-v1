package com.custoking.ims.platformservice.api.compat;

import com.custoking.ims.platformservice.persistence.ReportingApprovalRepository;
import com.custoking.ims.platformservice.security.TenantContext;
import com.custoking.ims.platformservice.security.TenantContextFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportingApprovalsCompatibilityControllerTest {

    private final ReportingApprovalRepository approvals = mock(ReportingApprovalRepository.class);
    private final ReportingApprovalsCompatibilityController controller =
            new ReportingApprovalsCompatibilityController(approvals, "reporting-token");

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    void approvalsRejectsInvalidTokenBeforeDelegating() {
        TenantContext.set(new TenantContext(1L, "super@custoking.com", "SUPERADMIN", null, null, java.util.Set.of("order:read", "order:approve", "order:reject")));

        assertThatThrownBy(() -> controller.approvals("wrong-token", 100))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(error -> ((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        verify(approvals, never()).approvals(100);
    }

    @Test
    void approvalsRejectsNonSuperAdminCallerWithForbidden() {
        TenantContext.set(new TenantContext(1L, "admin@custoking.com", "ADMIN", 10L, null));

        assertThatThrownBy(() -> controller.approvals("reporting-token", 100))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(error -> ((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        verify(approvals, never()).approvals(100);
    }

    @Test
    void approvalsDelegatesLimit() {
        TenantContext.set(new TenantContext(1L, "super@custoking.com", "SUPERADMIN", null, null, java.util.Set.of("order:read", "order:approve", "order:reject")));
        List<Map<String, Object>> rows = List.of(Map.of("id", "catalog:CK-1"));
        when(approvals.catalogOnlyApprovals(25)).thenReturn(rows);

        assertThat(controller.approvals("reporting-token", 25)).isSameAs(rows);
        verify(approvals).catalogOnlyApprovals(25);
    }

    @Test
    void decideRejectsNonSuperAdminCallerWithForbidden() {
        TenantContext.set(new TenantContext(1L, "admin@custoking.com", "ADMIN", 10L, null));

        assertThatThrownBy(() -> controller.decide("reporting-token", "catalog:CK-1", "approve", Map.of()))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(error -> ((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        verify(approvals, never()).decide("catalog:CK-1", "approve", Map.of());
    }

    @Test
    void decideDelegatesTypedApprovalIdAndAction() {
        TenantContext.set(new TenantContext(1L, "super@custoking.com", "SUPERADMIN", null, null, java.util.Set.of("order:read", "order:approve", "order:reject")));
        Map<String, Object> request = Map.of("decisionNote", "Reviewed");
        Map<String, Object> result = Map.of("command", "CATALOG_APPROVE");
        when(approvals.decide("catalog:CK-1", "approve", request)).thenReturn(result);

        assertThat(controller.decide("reporting-token", "catalog:CK-1", "approve", request)).isSameAs(result);
        verify(approvals).decide("catalog:CK-1", "approve", request);
    }

    @Test
    void onlyTheGatewayDispatchProtocolReceivesAPendingOwnerCommand() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(controller).addFilters(new TenantContextFilter()).build();
        String path = "/api/v1/approvals/catalog:CK-1/approve";
        when(approvals.decide("catalog:CK-1", "approve", Map.of())).thenReturn(Map.of("command", "CATALOG_APPROVE"));

        mvc.perform(post(path).header("X-Authenticated-Role", "SUPERADMIN").header("X-Authenticated-Permissions", "order:read,order:approve,order:reject")
                        .header("X-Reporting-Service-Token", "reporting-token"))
                .andExpect(status().is4xxClientError());
        verify(approvals, never()).decide("catalog:CK-1", "approve", Map.of());
        mvc.perform(post(path).header("X-Authenticated-Role", "SUPERADMIN").header("X-Authenticated-Permissions", "order:read,order:approve,order:reject")
                        .header("X-Authenticated-Approval-Dispatch", "v1")
                        .header("X-Reporting-Service-Token", "reporting-token"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.command").value("CATALOG_APPROVE"))
                .andExpect(jsonPath("$.status").doesNotExist());
    }

    @Test
    void bothResolverPathsRequireAReviewedProcurementStage() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(controller).addFilters(new TenantContextFilter()).build();
        when(approvals.decide("firefighting:FF-1", "approve", Map.of()))
                .thenThrow(new ResponseStatusException(HttpStatus.PRECONDITION_REQUIRED));
        var reviewed = Map.<String, Object>of("expectedStatus", "AWAITING_BURSAR");
        when(approvals.decide("firefighting:FF-1", "approve", reviewed))
                .thenReturn(Map.of("command", "BURSAR_APPROVE", "note", ""));
        for (String suffix : List.of("", "/resolve-stage")) {
            String path = "/api/v1/approvals/firefighting:FF-1/approve" + suffix;
            mvc.perform(post(path).header("X-Authenticated-Role", "OPERATOR_SUPERADMIN"
                            ).header("X-Authenticated-Permissions", "workflow:act")
                            .header("X-Authenticated-Approval-Dispatch", "v1").header("X-Reporting-Service-Token", "reporting-token"))
                    .andExpect(status().is(428));
            mvc.perform(post(path).header("X-Authenticated-Role", "OPERATOR_SUPERADMIN"
                            ).header("X-Authenticated-Permissions", "workflow:act")
                            .header("X-Authenticated-Approval-Dispatch", "v1").header("X-Reporting-Service-Token", "reporting-token")
                            .contentType("application/json").content("{\"expectedStatus\":\"AWAITING_BURSAR\"}"))
                    .andExpect(status().isAccepted()).andExpect(jsonPath("$.command").value("BURSAR_APPROVE"));
        }
    }

    @Test
    void decideMapsMissingApprovalToNotFound() {
        TenantContext.set(new TenantContext(1L, "super@custoking.com", "SUPERADMIN", null, null, java.util.Set.of("order:read", "order:approve", "order:reject")));
        when(approvals.decide("catalog:missing", "approve", Map.of()))
                .thenThrow(new IllegalArgumentException("Approval not found"));

        assertThatThrownBy(() -> controller.decide("reporting-token", "catalog:missing", "approve", Map.of()))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> {
                    ResponseStatusException response = (ResponseStatusException) error;
                    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(response.getReason()).isEqualTo("Approval not found");
                });
    }
}
