package com.custoking.ims.identityservice.security;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class TenantScope {

    private TenantScope() {}

    /**
     * Resolve the effective school id for the current request.
     * Superadmin may widen (returns {@code requested}, possibly null = all schools).
     * Otherwise the request is locked to the authenticated school; a cross-tenant
     * request (or absence of an authenticated school) is rejected with 403.
     */
    public static Long resolveSchoolId(Long requested) {
        TenantContext ctx = TenantContext.get();
        if (ctx.isSuperAdmin() || ctx.isOperatorSuperAdmin()) {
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

    public static void requireSuperAdmin() {
        if (!TenantContext.get().isSuperAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "superadmin required");
        }
    }

    public static void requireOperatorSuperAdmin() {
        if (!TenantContext.get().isOperatorSuperAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "operator superadmin required");
        }
    }

    public static void requireOperationalAccountTarget(String targetRole) {
        if (TenantContext.get().isOperatorSuperAdmin() && "SUPERADMIN".equalsIgnoreCase(targetRole)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Operator Superadmin cannot modify a Superadmin account");
        }
    }

    public static void requireOperationalRoleTarget(String role) {
        if (TenantContext.get().isOperatorSuperAdmin() && PrimaryRolePolicy.isPlatformRole(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "platform roles cannot be changed through operational role administration");
        }
    }

    public static void requirePermission(String code) {
        TenantContext ctx = TenantContext.get();
        if (!ctx.hasPermission(code)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "permission required: " + code);
        }
    }

    public static void requireAnyPermission(String... codes) {
        TenantContext ctx = TenantContext.get();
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
        requirePermission(code);
    }

    public static void requireAnyPermissionIfAuthenticated(String... codes) {
        TenantContext ctx = TenantContext.get();
        if (!ctx.isAuthenticated()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "authenticated user required");
        }
        requireAnyPermission(codes);
    }
}
