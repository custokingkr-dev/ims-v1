package com.custoking.ims.schoolcoreservice.security;

import java.util.Set;

/** The bounded Superadmin role's maximum authority, even when an old session carries broader grants. */
public final class PlatformRolePolicy {
    private static final Set<String> ORDER_PERMISSIONS = Set.of("workspace:access", "school:read", "operator:read",
            "order:read", "order:update", "order:approve", "order:reject", "order:fulfill", "catalog:quote",
            "notebook-tracker:read", "notebook-tracker:act");
    private PlatformRolePolicy() { }

    public static boolean permits(String permission) { return ORDER_PERMISSIONS.contains(permission); }

    public static boolean allows(String method, String path) {
        if ("GET".equals(method) && path.matches("/api/v1/(catalog|supply)/orders/[^/]+/export")) return true;
        if (path.matches("/api/v1/(catalog|supply)/orders/[^/]+/quotation(?:/(?:send|reopen|accept|download))?")) {
            boolean base = path.endsWith("/quotation");
            if (base) return "GET".equals(method) || "PUT".equals(method);
            return path.endsWith("/download") ? "GET".equals(method) : "POST".equals(method);
        }
        if ("POST".equals(method) && path.matches("/api/v1/(catalog|supply)/orders/[^/]+/lines/[0-9a-fA-F-]{36}/design")) return true;
        if ("GET".equals(method) && (path.equals("/api/v1/sa/schools")
                || path.equals("/api/v1/catalog/categories") || path.equals("/api/v1/catalog/items")
                || path.equals("/api/v1/supply/catalog-categories")
                || path.matches("/api/v1/supply/product-catalog/(categories|forms/[^/]+)"))) return true;
        if ("GET".equals(method) && path.matches("/api/v1/(catalog|supply)/orders(?:/(?:page|pending-approval|stats|summary|by-number/[^/]+|[^/]+(?:/(?:form|tracker-summary|production-workflow|assets(?:/[^/]+/content)?))?))?")) return true;
        if ("GET".equals(method) && path.matches("/api/v1/sa/orders(?:/[^/]+)?")) return true;
        if ("PATCH".equals(method) && path.matches("/api/v1/(catalog|supply)/orders/[^/]+(?:/status)?")) return true;
        if ("PATCH".equals(method) && path.matches("/api/v1/sa/orders/[^/]+/status")) return true;
        if ("PUT".equals(method) && path.matches("/api/v1/(catalog|supply)/orders/[^/]+/(quote|production-workflow/stages/[^/]+)")) return true;
        if ("POST".equals(method) && path.matches("/api/v1/(catalog|supply)/orders/[^/]+/(place|deliver|design-approved|superadmin-approve|superadmin-reject|vendor-paid|tracker/ensure|workbook-preview|assets|design-revisions|production-workflow/stages/[^/]+/complete)")) return true;
        return "DELETE".equals(method) && path.matches("/api/v1/(catalog|supply)/orders/[^/]+/assets/[^/]+");
    }
}
