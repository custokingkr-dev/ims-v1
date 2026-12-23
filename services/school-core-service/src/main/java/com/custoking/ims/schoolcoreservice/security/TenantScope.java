package com.custoking.ims.schoolcoreservice.security;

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
        if (ctx.isPlatformOrderAdmin()) {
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

    /**
     * Read scope for platform-wide readers. Superadmin passes through unbounded (null = all
     * schools). Operations is bounded to its superadmin-assigned operator school set: an
     * explicit request outside that set is rejected; no request (null) is left to RLS
     * (app.operator_schools) to bound at the query layer. Everyone else is locked to their own
     * school via {@link #resolveSchoolId}.
     */
    public static Long resolvePlatformReadScope(Long requested) {
        TenantContext ctx = TenantContext.get();
        if (ctx.isPlatformOrderAdmin()) return requested;
        if (ctx.isOperations()) {
            if (requested != null && !ctx.operatorSchools().contains(requested)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "school not in operator scope");
            }
            return requested;
        }
        return resolveSchoolId(requested);
    }

    /**
     * Read scope for ONE catalogue order. Like {@link #resolvePlatformReadScope} but an operator is also admitted when
     * scoped to this order's catalogue item at the school. It is deliberately not folded into the platform scope, which
     * guards students, fees and the like: an item-specific operator gains nothing outside the catalogue.
     */
    public static void requireCatalogOrderReadScope(Long schoolId, String catalogCategory) {
        TenantContext ctx = TenantContext.get();
        if (ctx.isOperations()) {
            if (!ctx.operatesItem(schoolId, catalogCategory)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "school not in operator scope");
            }
            return;
        }
        resolvePlatformReadScope(schoolId);
    }

    /**
     * Resolve a school for an Operations/Superadmin write. The school is always explicit:
     * Operations is restricted to its assigned set and Superadmin may choose any school.
     */
    public static Long resolveOperationsWriteScope(Long requested) {
        TenantContext ctx = TenantContext.get();
        requireOperationsOrSuperAdmin();
        if (requested == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "schoolId is required");
        }
        if (ctx.isOperations() && !ctx.operatorSchools().contains(requested)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "school not in operator scope");
        }
        return requested;
    }

    public static void requireOperationsOrSuperAdmin() {
        TenantContext ctx = TenantContext.get();
        if (!ctx.isPlatformOrderAdmin() && !ctx.isOperations()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "operations or superadmin role required");
        }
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

    public static void requireOrderAdministrator() {
        if (!TenantContext.get().isPlatformOrderAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "order administrator required");
        }
    }

    public static void requireSchoolAdmin() {
        TenantContext ctx = TenantContext.get();
        if (ctx.isOperatorSuperAdmin()) {
            return;
        }
        String role = ctx.role();
        // Both ADMIN and SCHOOL_ADMIN are school-level administrator roles in this system.
        if (role == null || !(role.equalsIgnoreCase("ADMIN") || role.equalsIgnoreCase("SCHOOL_ADMIN"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "school admin role required");
        }
    }

    public static void requireZoneRead(Long requestedZoneId) {
        TenantContext ctx = TenantContext.get();
        if (ctx.isOperatorSuperAdmin()) return;
        if (!"ZONE_ADMIN".equalsIgnoreCase(ctx.role()) || ctx.zoneId() == null
                || !ctx.zoneId().equals(requestedZoneId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "zone access denied");
        }
        requirePermission("zone:read");
    }

    public static void requirePermission(String code) {
        TenantContext ctx = TenantContext.get();
        if (ctx.isSuperAdmin()) {
            if (!PlatformRolePolicy.permits(code)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "permission outside Superadmin order role: " + code);
            }
        }
        if (!ctx.hasPermission(code)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "permission required: " + code);
        }
    }

    public static void requireAnyPermission(String... codes) {
        TenantContext ctx = TenantContext.get();
        for (String code : codes) {
            if (ctx.hasPermission(code) && (!ctx.isSuperAdmin() || PlatformRolePolicy.permits(code))) return;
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
