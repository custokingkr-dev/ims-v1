package com.custoking.ims.billingservice.security;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class TenantScope {

    private TenantScope() {}

    /**
     * Resolve the effective school id for the current request.
     * Operator Superadmin may widen (returns {@code requested}, possibly null = all schools).
     * Otherwise the request is locked to the authenticated school; a cross-tenant
     * request (or absence of an authenticated school) is rejected with 403.
     */
    public static Long resolveSchoolId(Long requested) {
        TenantContext ctx = TenantContext.get();
        if (ctx.isOperatorSuperAdmin()) {
            return requested;
        }
        Long authed = ctx.schoolId();
        if (authed == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "no tenant scope for request");
        }
        if (requested != null && !requested.equals(authed)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "cross-tenant access denied");
        }
        return authed;
    }

    public static void requireOperatorSuperAdmin() {
        if (!TenantContext.get().isOperatorSuperAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Operator Superadmin required");
        }
    }

    public static void requireOperatorSuperAdmin(String permission) {
        requireOperatorSuperAdmin();
        if (!TenantContext.get().hasPermission(permission)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "permission required: " + permission);
        }
    }
}
