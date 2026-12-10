package com.custoking.ims.operationsservice.security;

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
        if (ctx.isSuperAdmin()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This feature is not available to Superadmin");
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

    public static void requirePermission(String code) {
        TenantContext ctx = TenantContext.get();
        if (ctx.isSuperAdmin()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This feature is not available to Superadmin");
        // Platform scope never substitutes for an explicit capability grant.
        if (!ctx.hasPermission(code)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "permission required: " + code);
        }
    }

    public static void requireAnyPermission(String... codes) {
        TenantContext ctx = TenantContext.get();
        if (ctx.isSuperAdmin()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This feature is not available to Superadmin");
        for (String code : codes) {
            if (ctx.hasPermission(code)) return;
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "required permission missing");
    }

    public static void requirePermissionIfAuthenticated(String code) {
        TenantContext ctx = TenantContext.get();
        if (!ctx.isAuthenticated()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "authenticated user required");
        }
        if (ctx.isSuperAdmin()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This feature is not available to Superadmin");
        requirePermission(code);
    }

    public static void requireAnyPermissionIfAuthenticated(String... codes) {
        TenantContext ctx = TenantContext.get();
        if (!ctx.isAuthenticated()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "authenticated user required");
        }
        if (ctx.isSuperAdmin()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This feature is not available to Superadmin");
        requireAnyPermission(codes);
    }
}
