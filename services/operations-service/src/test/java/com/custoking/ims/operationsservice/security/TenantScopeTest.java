package com.custoking.ims.operationsservice.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class TenantScopeTest {

    @AfterEach
    void cleanup() { TenantContext.clear(); }

    @Test
    void schoolUser_lockedToAuthenticatedSchool_whenNoneRequested() {
        TenantContext.set(new TenantContext(1L, "a@x", "ADMIN", 10L, null));
        assertEquals(10L, TenantScope.resolveSchoolId(null));
    }

    @Test
    void schoolUser_matchingRequestedSchool_allowed() {
        TenantContext.set(new TenantContext(1L, "a@x", "ADMIN", 10L, null));
        assertEquals(10L, TenantScope.resolveSchoolId(10L));
    }

    @Test
    void schoolUser_crossTenantRequest_forbidden() {
        TenantContext.set(new TenantContext(1L, "a@x", "ADMIN", 10L, null));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> TenantScope.resolveSchoolId(99L));
        assertEquals(403, ex.getStatusCode().value());
    }

    @Test
    void nonSuperadmin_withoutSchool_forbidden() {
        TenantContext.set(new TenantContext(2L, "z@x", "ZONE_ADMIN", null, 5L));
        assertThrows(ResponseStatusException.class, () -> TenantScope.resolveSchoolId(10L));
    }

    @Test
    void operatorSuperadmin_widensToRequested_orAll() {
        TenantContext.set(new TenantContext(3L, "s@x", "OPERATOR_SUPERADMIN", null, null));
        assertEquals(77L, TenantScope.resolveSchoolId(77L));
        assertNull(TenantScope.resolveSchoolId(null));
    }

    @Test
    void emptyContext_isNotSuperadmin_andForbidsScopedAccess() {
        assertFalse(TenantContext.get().isSuperAdmin());
        assertThrows(ResponseStatusException.class, () -> TenantScope.resolveSchoolId(1L));
    }

    @Test
    void requirePermission_allowsWhenCodePresent() {
        TenantContext.set(new TenantContext(1L, "a@x", "ADMIN", 10L, null, java.util.Set.of("firefighting:approve")));
        assertDoesNotThrow(() -> TenantScope.requirePermission("firefighting:approve"));
    }

    @Test
    void requirePermission_403WhenPresentSetLacksCode() {
        TenantContext.set(new TenantContext(1L, "a@x", "ADMIN", 10L, null, java.util.Set.of("firefighting:read")));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> TenantScope.requirePermission("firefighting:approve"));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
    }

    @Test
    void requirePermission_deniesSuperadminEvenWithStaleGrant() {
        TenantContext.set(new TenantContext(1L, "s@x", "SUPERADMIN", null, null, java.util.Set.of("firefighting:approve")));
        assertThrows(ResponseStatusException.class, () -> TenantScope.requirePermission("firefighting:approve"));
    }

    @Test
    void requirePermission_403WhenSetEmpty_failClosed() {
        // Fail closed: a non-superadmin with no permissions (empty/absent header) is denied.
        TenantContext.set(new TenantContext(1L, "a@x", "ADMIN", 10L, null, java.util.Set.of()));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> TenantScope.requirePermission("firefighting:approve"));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
    }
    @Test
    void contextlessServiceTokenCannotSkipUserPermission() {
        assertThrows(ResponseStatusException.class, () -> TenantScope.requirePermissionIfAuthenticated("workflow:act"));
        assertThrows(ResponseStatusException.class, () -> TenantScope.requireAnyPermissionIfAuthenticated("a", "b"));
    }
}
