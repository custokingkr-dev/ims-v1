package com.custoking.ims.billingservice.security;

public final class TenantContext {

    private static final ThreadLocal<TenantContext> HOLDER = new ThreadLocal<>();

    private final Long userId;
    private final String email;
    private final String role;
    private final Long schoolId;
    private final Long zoneId;
    private final java.util.Set<String> permissions;

    public TenantContext(Long userId, String email, String role, Long schoolId, Long zoneId) {
        this(userId, email, role, schoolId, zoneId, java.util.Set.of());
    }

    public TenantContext(Long userId, String email, String role, Long schoolId, Long zoneId, java.util.Set<String> permissions) {
        this.userId = userId;
        this.email = email;
        this.role = role;
        this.schoolId = schoolId;
        this.zoneId = zoneId;
        this.permissions = permissions == null ? java.util.Set.of() : java.util.Set.copyOf(permissions);
    }

    public static void set(TenantContext ctx) { HOLDER.set(ctx); }

    public static TenantContext get() {
        TenantContext ctx = HOLDER.get();
        return ctx != null ? ctx : new TenantContext(null, null, null, null, null);
    }

    public static void clear() { HOLDER.remove(); }

    public Long userId() { return userId; }
    public String email() { return email; }
    public String role() { return role; }
    public Long schoolId() { return schoolId; }
    public Long zoneId() { return zoneId; }
    public boolean hasPermission(String permission) { return permissions.contains(permission); }

    public boolean isSuperAdmin() { return role != null && role.equalsIgnoreCase("SUPERADMIN"); }

    public boolean isOperatorSuperAdmin() { return role != null && role.equalsIgnoreCase("OPERATOR_SUPERADMIN"); }

    public boolean isAuthenticated() { return userId != null || (role != null && !role.isBlank()); }
}
