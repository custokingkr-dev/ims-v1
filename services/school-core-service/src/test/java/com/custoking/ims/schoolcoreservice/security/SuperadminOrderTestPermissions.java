package com.custoking.ims.schoolcoreservice.security;

/** Current bounded grants for positive existing-order fixtures; restricted principals declare their own grants. */
public final class SuperadminOrderTestPermissions {
    private SuperadminOrderTestPermissions() { }
    public static final String CSV = "workspace:access,school:read,operator:read,order:read,order:update,order:approve,order:fulfill,order:reject,catalog:quote,notebook-tracker:read,notebook-tracker:act";
    public static final java.util.Set<String> ALL = java.util.Set.of(CSV.split(","));
}
