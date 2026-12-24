package com.custoking.ims.platformservice.api.compat;

import com.custoking.ims.platformservice.persistence.AuditEventRepository;
import com.custoking.ims.platformservice.security.TenantContext;
import com.custoking.ims.platformservice.security.TenantContextFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuditPublicCompatibilityControllerTest {

    private final AuditEventRepository repository = mock(AuditEventRepository.class);
    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new AuditPublicCompatibilityController(repository, "tok"))
            .addFilters(new TenantContextFilter())
            .build();

    @AfterEach
    void cleanup() { TenantContext.clear(); }

    @Test
    void auditLogs_crossTenantSchoolId_isForbidden() throws Exception {
        mvc.perform(get("/api/v1/audit-logs")
                        .header("X-Audit-Service-Token", "tok")
                        .header("X-Authenticated-Role", "ADMIN")
                        .header("X-Authenticated-School-Id", "10")
                        .param("schoolId", "99"))
                .andExpect(status().isForbidden());
        verify(repository, never()).findAll(any(Specification.class), any(Pageable.class));
    }

    @Test
    void auditLogs_ownSchool_scopesToAuthenticatedSchool() throws Exception {
        when(repository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        mvc.perform(get("/api/v1/audit-logs")
                        .header("X-Audit-Service-Token", "tok")
                        .header("X-Authenticated-Role", "ADMIN")
                        .header("X-Authenticated-School-Id", "10")
                        .header("X-Authenticated-Permissions", "audit:read"))
                .andExpect(status().isOk());
        verify(repository).findAll(any(Specification.class), any(Pageable.class));
    }

    @Test
    void auditLogs_schoolUserWithoutAuditRead_isForbidden() throws Exception {
        mvc.perform(get("/api/v1/audit-logs")
                        .header("X-Audit-Service-Token", "tok")
                        .header("X-Authenticated-Role", "ADMIN")
                        .header("X-Authenticated-School-Id", "10")
                        .header("X-Authenticated-Permissions", "student:read,fee:read"))
                .andExpect(status().isForbidden());
        verify(repository, never()).findAll(any(Specification.class), any(Pageable.class));
    }

    @Test
    void auditLogs_operatorSuperadmin_fullExport_allowed() throws Exception {
        when(repository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        mvc.perform(get("/api/v1/audit-logs")
                        .header("X-Audit-Service-Token", "tok")
                        .header("X-Authenticated-Role", "OPERATOR_SUPERADMIN")
                        .header("X-Authenticated-Permissions", "audit:read,report:read,workflow:act,notification:read,notification:send"))
                .andExpect(status().isOk());
        verify(repository).findAll(any(Specification.class), any(Pageable.class));
    }

    @Test
    void auditLogs_operatorSuperadmin_filteredBySchool_allowed() throws Exception {
        when(repository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        mvc.perform(get("/api/v1/audit-logs")
                        .header("X-Audit-Service-Token", "tok")
                        .header("X-Authenticated-Role", "OPERATOR_SUPERADMIN")
                        .header("X-Authenticated-Permissions", "audit:read,report:read,workflow:act,notification:read,notification:send")
                        .param("schoolId", "42"))
                .andExpect(status().isOk());
        verify(repository).findAll(any(Specification.class), any(Pageable.class));
    }

    @Test
    void auditLogs_invalidToken_isUnauthorized() throws Exception {
        mvc.perform(get("/api/v1/audit-logs")
                        .header("X-Audit-Service-Token", "bad")
                        .header("X-Authenticated-Role", "OPERATOR_SUPERADMIN")
                        .header("X-Authenticated-Permissions", "audit:read,report:read,workflow:act,notification:read,notification:send"))
                .andExpect(status().isUnauthorized());
        verify(repository, never()).findAll(any(Specification.class), any(Pageable.class));
    }

    @Test
    void auditLogs_configuredTokenIsTrimmedBeforeComparison() throws Exception {
        AuditEventRepository localRepository = mock(AuditEventRepository.class);
        MockMvc localMvc = MockMvcBuilders
                .standaloneSetup(new AuditPublicCompatibilityController(localRepository, "tok\n"))
                .addFilters(new TenantContextFilter())
                .build();
        when(localRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        localMvc.perform(get("/api/v1/audit-logs")
                        .header("X-Audit-Service-Token", "tok")
                        .header("X-Authenticated-Role", "OPERATOR_SUPERADMIN")
                        .header("X-Authenticated-Permissions", "audit:read,report:read,workflow:act,notification:read,notification:send"))
                .andExpect(status().isOk());

        verify(localRepository).findAll(any(Specification.class), any(Pageable.class));
    }
}
