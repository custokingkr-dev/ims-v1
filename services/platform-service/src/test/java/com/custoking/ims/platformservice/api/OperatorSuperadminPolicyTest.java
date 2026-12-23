package com.custoking.ims.platformservice.api;

import com.custoking.ims.platformservice.api.compat.ReportingApprovalsCompatibilityController;
import com.custoking.ims.platformservice.api.compat.ReportingPublicCompatibilityController;
import com.custoking.ims.platformservice.persistence.*;
import com.custoking.ims.platformservice.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OperatorSuperadminPolicyTest {
    @AfterEach void clear() { TenantContext.clear(); }

    @Test void staleSuperadminCannotReadGenericReportsOrProcurementApprovals() {
        TenantContext.set(new TenantContext(7L, "sa@x", "SUPERADMIN", 12L, null,
                Set.of("report:read", "workflow:act", "firefighting:approve")));
        var reporting = mock(ReportingReadRepository.class);
        var commands = mock(ReportingCommandRepository.class);
        var approvals = mock(ReportingApprovalRepository.class);
        assertThrows(ResponseStatusException.class, () -> new ReportingReadController(reporting, commands, "token").summary("token", 12L));
        assertThrows(ResponseStatusException.class, () -> new ReportingPublicCompatibilityController(reporting, commands, "token").dashboard("token", 12L));
        assertThrows(ResponseStatusException.class, () -> new ReportingApprovalsCompatibilityController(approvals, "token")
                .decide("token", "firefighting:FF-1", "approve", Map.of("expectedStatus", "APPROVED")));
        verifyNoInteractions(reporting, commands, approvals);
    }

    @Test void platformOperatorReadsAcrossSchoolsWithExplicitPermission() {
        TenantContext.set(new TenantContext(7L, "ops@x", "OPERATOR_SUPERADMIN", null, null, Set.of("report:read")));
        var reporting = mock(ReportingReadRepository.class);
        var commands = mock(ReportingCommandRepository.class);
        new ReportingReadController(reporting, commands, "token").summary("token", null);
        verify(reporting).summary(null);
    }

    @Test void superadminApprovalQueueUsesOnlyTheCatalogReader() {
        TenantContext.set(new TenantContext(7L, "sa@x", "SUPERADMIN", null, null, Set.of("order:read", "workflow:act", "firefighting:approve")));
        var approvals = mock(ReportingApprovalRepository.class);
        new ReportingApprovalsCompatibilityController(approvals, "token").approvals("token", 25);
        verify(approvals).catalogOnlyApprovals(25);
        verify(approvals, never()).approvals(anyInt());
    }

    @Test void operationalRoleNeedsTheNotificationReadGrant() {
        TenantContext.set(new TenantContext(7L, "ops@x", "OPERATOR_SUPERADMIN", null, null));
        var inbox = mock(NotificationInboxRepository.class);
        var attempts = mock(NotificationDeliveryAttemptRepository.class);
        var controller = new NotificationStatusController(inbox, attempts, "token");
        var failure = assertThrows(ResponseStatusException.class, () -> controller.getStatus("event-1", "token"));
        assertEquals(403, failure.getStatusCode().value());
        verifyNoInteractions(inbox, attempts);
    }

    @Test void readOnlyPlatformRolesCannotDispatchApprovalsAndRevokedReadCannotList() {
        var approvals = mock(ReportingApprovalRepository.class);
        var controller = new ReportingApprovalsCompatibilityController(approvals, "token");
        for (String role : java.util.List.of("SUPERADMIN", "OPERATOR_SUPERADMIN")) {
            TenantContext.set(new TenantContext(7L, "staff@x", role, null, null,
                    role.equals("SUPERADMIN") ? Set.of("order:read") : Set.of("workflow:read")));
            assertDoesNotThrow(() -> controller.approvals("token", 10), role);
            assertThrows(ResponseStatusException.class, () -> controller.decide("token", "catalog:CK-1", "approve", Map.of()), role);
            assertThrows(ResponseStatusException.class, () -> controller.decide("token", "catalog:CK-1", "reject", Map.of()), role);
            TenantContext.set(new TenantContext(7L, "staff@x", role, null, null,
                    role.equals("SUPERADMIN") ? Set.of("order:approve", "order:reject") : Set.of("workflow:act")));
            assertThrows(ResponseStatusException.class, () -> controller.approvals("token", 10), role);
        }
        verify(approvals, never()).decide(anyString(), anyString(), anyMap());
    }

    @Test void operationalAdministratorCannotWidenAuditReadsWithoutTheCurrentAuditGrant() throws Exception {
        var repo = mock(AuditEventRepository.class);
        when(repo.findAll(any(org.springframework.data.jpa.domain.Specification.class), any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(java.util.List.of()));
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
                new AuditIngestController(repo, "token", mock(AuditIngestQuota.class)),
                new com.custoking.ims.platformservice.api.compat.AuditPublicCompatibilityController(repo, "token"))
                .addFilters(new com.custoking.ims.platformservice.security.TenantContextFilter()).build();
        for (String path : java.util.List.of("/api/v1/audit/events", "/api/v1/audit-logs")) {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                            .header("X-Audit-Service-Token", "token").header("X-Authenticated-Role", "OPERATOR_SUPERADMIN")
                            .header("X-Authenticated-User-Id", "7").header("X-Authenticated-Permissions", "report:read"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        }
        verifyNoInteractions(repo);
    }
}
