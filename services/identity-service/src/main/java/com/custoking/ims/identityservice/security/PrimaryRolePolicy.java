package com.custoking.ims.identityservice.security;

import java.util.Set;

/** A primary platform role cannot regain retired capabilities through another assignment. */
public final class PrimaryRolePolicy {
    public static final Set<String> SUPERADMIN_PERMISSIONS = Set.of(
            "workspace:access", "school:read", "operator:read", "order:read", "order:update",
            "order:approve", "order:fulfill", "order:reject", "catalog:quote",
            "notebook-tracker:read", "notebook-tracker:act", "operator-superadmin:create", "vendor-category:manage");

    private PrimaryRolePolicy() { }

    public static boolean isPlatformRole(String role) {
        return "SUPERADMIN".equalsIgnoreCase(role) || "OPERATOR_SUPERADMIN".equalsIgnoreCase(role);
    }

    public static boolean allows(String role, String permission) {
        if (permission.startsWith("telegram:")) return
                "OPERATOR_SUPERADMIN".equalsIgnoreCase(role) && Set.of("telegram:read","telegram:send","telegram:manage").contains(permission)
                || "OPERATIONS".equalsIgnoreCase(role) && Set.of("telegram:read","telegram:send").contains(permission);
        if ("vendor-category:manage".equals(permission)) return isPlatformRole(role);
        if ("SUPERADMIN".equalsIgnoreCase(role)) return SUPERADMIN_PERMISSIONS.contains(permission);
        if ("operator-superadmin:create".equals(permission)) return false;
        if ("OPERATIONS".equalsIgnoreCase(role)) {
            return !Set.of("student:photo-import", "student:export", "workflow:setup").contains(permission);
        }
        return true;
    }
}
