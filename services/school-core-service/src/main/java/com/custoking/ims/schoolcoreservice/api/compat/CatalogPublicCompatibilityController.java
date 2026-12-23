package com.custoking.ims.schoolcoreservice.api.compat;

import com.custoking.ims.schoolcoreservice.persistence.CatalogReadRepository;
import com.custoking.ims.schoolcoreservice.persistence.AnnualPlanConfirmationRepository;
import com.custoking.ims.schoolcoreservice.security.ModuleEntitlementGuard;
import com.custoking.ims.schoolcoreservice.security.TenantContext;
import com.custoking.ims.schoolcoreservice.security.TenantScope;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.Map;

@RestController
public class CatalogPublicCompatibilityController {

    private final CatalogReadRepository catalog;
    private final AnnualPlanConfirmationRepository annualPlans;
    private final String readToken;
    private final ModuleEntitlementGuard moduleGuard;

    @Autowired
    public CatalogPublicCompatibilityController(
            CatalogReadRepository catalog,
            AnnualPlanConfirmationRepository annualPlans,
            ModuleEntitlementGuard moduleGuard,
            @Value("${catalog.read-token:}") String readToken) {
        this.catalog = catalog;
        this.annualPlans = annualPlans;
        this.moduleGuard = moduleGuard;
        this.readToken = readToken == null ? "" : readToken.trim();
    }

    public CatalogPublicCompatibilityController(CatalogReadRepository catalog, ModuleEntitlementGuard moduleGuard, String readToken) {
        this(catalog, null, moduleGuard, readToken);
    }

    public CatalogPublicCompatibilityController(
            CatalogReadRepository catalog,
            @Value("${catalog.read-token:}") String readToken) {
        this(catalog, null, readToken);
    }

    @GetMapping("/api/v1/supply/catalog-categories")
    public Object categories(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token) {
        requireToken(token, "catalog:read");
        requireOrderRead(TenantContext.get().schoolId());
        return catalog.categories();
    }

    @GetMapping({"/api/v1/supply/orders", "/api/v1/sa/orders"})
    public Object orders(
            @RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
            @RequestParam(required = false) Long schoolId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        requireToken(token, "catalog:read");
        Long scope = TenantScope.resolvePlatformReadScope(schoolId);
        requireOrderRead(scope != null ? scope : TenantContext.get().schoolId());
        return catalog.ordersPage(scope, status, page, size);
    }

    @GetMapping({"/api/v1/supply/orders/stats", "/api/v1/sa/orders/stats"})
    public Object orderStats(
            @RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
            @RequestParam(required = false) Long schoolId) {
        requireToken(token, "catalog:read");
        Long scope = TenantScope.resolvePlatformReadScope(schoolId);
        requireOrderRead(scope != null ? scope : TenantContext.get().schoolId());
        return catalog.orderStats(scope);
    }

    @GetMapping("/api/v1/supply/orders/pending-approval")
    public Object pendingApprovalOrders(
            @RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
            @RequestParam(defaultValue = "100") int limit) {
        requireToken(token, "catalog:read");
        TenantScope.requirePermissionIfAuthenticated("order:read");
        TenantScope.requireOrderAdministrator();
        return catalog.pendingApprovalOrders(limit);
    }

    @GetMapping("/api/v1/supply/orders/{id}")
    public Object order(
            @RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
            @PathVariable String id) {
        requireToken(token, "catalog:read");
        requireOrderRead(TenantContext.get().schoolId());
        return catalog.order(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "catalog order not found"));
    }

    @PostMapping({"/api/v1/supply/orders", "/api/v1/sa/orders"})
    public Object createOrder(
            @RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
            @RequestBody Map<String, Object> request) {
        requireToken(token, "catalog:read");
        TenantScope.requirePermissionIfAuthenticated("order:create");
        applyResolvedSchool(request);
        requireOrderModule(longValue(request.get("schoolId")));
        // Every order starts as a draft; placement, approval and delivery are separate guarded steps.
        request.put("status", "DRAFT");
        return command(() -> catalog.createOrder(request));
    }

    @PostMapping(value = "/api/v1/supply/orders/{id}/place", consumes = MediaType.ALL_VALUE)
    public Object placeOrder(
            @RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
            @PathVariable String id) {
        requireToken(token, "catalog:read");
        TenantScope.requirePermissionIfAuthenticated("order:create");
        requireOrderModule(TenantContext.get().schoolId());
        Object placed = command(() -> catalog.placeOrder(id, TenantContext.get().userId()));
        // Committed, and its connection is back in the pool: only now is the tracker's peer called (spec §3.3).
        if (placed instanceof CatalogReadRepository.CatalogOrderRow row) catalog.attemptTrackerAfterPlacement(row);
        return placed;
    }

    @PatchMapping({"/api/v1/supply/orders/{id}/status", "/api/v1/sa/orders/{id}/status"})
    public Object updateOrderStatus(
            @RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
            @PathVariable String id,
            @RequestBody Map<String, Object> request) {
        requireToken(token, "catalog:read");
        // Direct status writes bypass the legacy order's approval steps, so only superadmin may make them;
        // schools move orders through /place, and structured orders through their own guarded transitions.
        TenantScope.requireOrderAdministrator();
        TenantScope.requirePermissionIfAuthenticated("order:update");
        requireOrderModule(TenantContext.get().schoolId());
        return command(() -> catalog.updateOrderStatus(id, String.valueOf(request.getOrDefault("status", ""))));
    }

    @PostMapping("/api/v1/supply/orders/{id}/design-approved")
    public Object markDesignApproved(
            @RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
            @PathVariable String id) {
        requireToken(token, "catalog:read");
        TenantScope.requirePermissionIfAuthenticated("order:update");
        requireOrderModule(TenantContext.get().schoolId());
        return command(() -> catalog.markDesignApproved(id));
    }

    @PostMapping("/api/v1/supply/orders/{id}/superadmin-approve")
    public Object superadminApprove(
            @RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
            @PathVariable String id) {
        requireToken(token, "catalog:read");
        TenantScope.requirePermissionIfAuthenticated("order:approve");
        TenantScope.requireOrderAdministrator();
        return command(() -> catalog.approveBySuperadmin(id));
    }

    @PostMapping("/api/v1/supply/orders/{id}/superadmin-reject")
    public Object superadminReject(
            @RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
            @PathVariable String id,
            @RequestBody(required = false) Map<String, Object> request) {
        requireToken(token, "catalog:read");
        TenantScope.requireAnyPermissionIfAuthenticated("order:reject", "order:approve");
        TenantScope.requireOrderAdministrator();
        String reason = request == null ? null : String.valueOf(request.getOrDefault("reason", ""));
        return command(() -> catalog.returnBySuperadmin(id, reason));
    }

    @PostMapping("/api/v1/supply/orders/{id}/deliver")
    public Object markDelivered(
            @RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
            @PathVariable String id) {
        requireToken(token, "catalog:read");
        TenantScope.requireAnyPermissionIfAuthenticated("order:fulfill", "order:update");
        TenantContext ctx = TenantContext.get();
        requireOrderModule(ctx.schoolId());
        if (!(ctx.isPlatformOrderAdmin() || ctx.isOperations())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only superadmin or operations can mark orders delivered");
        }
        if (ctx.isOperations()) {
            // Belt-and-suspenders with the RLS WITH CHECK on the update itself: give an explicit
            // 403 for an out-of-scope order rather than relying solely on the DB-level guard.
            Long orderSchoolId = catalog.orderSchoolId(id)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "catalog order not found"));
            if (!ctx.operatorSchools().contains(orderSchoolId)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "school not in operator scope");
            }
        }
        return command(() -> catalog.markDelivered(id, ctx.userId()));
    }

    @GetMapping("/api/v1/supply/annual-plan")
    public Object annualPlan(
            @RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
            @RequestParam Long schoolId) {
        requireToken(token, "catalog:read");
        TenantScope.requireAnyPermissionIfAuthenticated("plan:read", "order:read");
        Long scope = TenantScope.resolveSchoolId(schoolId);
        requireOrderModule(scope);
        return catalog.annualPlan(scope);
    }

    @PostMapping("/api/v1/supply/annual-plan/items")
    public Object saveAnnualPlanItem(
            @RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
            @RequestBody Map<String, Object> request) {
        requireToken(token, "catalog:read");
        TenantScope.requirePermissionIfAuthenticated("plan:manage");
        applyResolvedSchool(request);
        Long schoolId = longValue(request.get("schoolId"));
        if (schoolId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "schoolId is required");
        }
        requireOrderModule(schoolId);
        return command(() -> catalog.saveAnnualPlanItem(schoolId, request));
    }

    @PostMapping("/api/v1/supply/annual-plan/confirm")
    public Map<String, Object> confirmAnnualPlan(
            @RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
            @RequestParam(required = false) Long schoolId,
            @RequestBody(required = false) Map<String, Object> request) {
        requireToken(token, "catalog:write");
        TenantScope.requirePermissionIfAuthenticated("plan:manage");
        Long scope = TenantScope.resolveSchoolId(schoolId);
        requireOrderModule(scope);
        if (annualPlans == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Annual plan confirmation is unavailable");
        String fingerprint = request == null || request.get("fingerprint") == null ? null : String.valueOf(request.get("fingerprint"));
        return annualPlans.confirm(scope, TenantContext.get().userId(), fingerprint);
    }

    @PostMapping("/api/v1/dashboard/vendor-dues/catalog-orders/{id}/mark-paid")
    public Map<String, Object> markCatalogVendorPaid(
            @RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
            @PathVariable String id,
            @RequestBody(required = false) Map<String, Object> request) {
        requireToken(token, "catalog:read");
        TenantScope.requirePermissionIfAuthenticated("order:update");
        Map<String, Object> body = request == null ? new HashMap<>() : request;
        applyResolvedSchool(body);
        Long schoolId = longValue(body.get("schoolId"));
        requireOrderModule(schoolId);
        Long actorId = TenantContext.get().userId();
        String notes = body.get("notes") == null ? null : String.valueOf(body.get("notes"));
        var row = catalog.markVendorPaid(id, schoolId, actorId, notes);
        return Map.of("order", row);
    }

    private void requireOrderRead(Long schoolId) {
        TenantScope.requireAnyPermissionIfAuthenticated("order:read", "plan:read");
        requireOrderModule(schoolId);
    }

    private void requireOrderModule(Long schoolId) {
        if (moduleGuard != null) {
            moduleGuard.requireModuleEnabled(schoolId, "ORDERS");
        }
    }

    private void applyResolvedSchool(Map<String, Object> request) {
        Long requested;
        if (request.get("schoolId") == null) {
            requested = null;
        } else {
            try {
                requested = Long.valueOf(String.valueOf(request.get("schoolId")));
            } catch (NumberFormatException ex) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid schoolId");
            }
        }
        request.put("schoolId", TenantContext.get().isOperations()
                ? TenantScope.resolveOperationsWriteScope(requested) : TenantScope.resolveSchoolId(requested));
        request.put("actorId", TenantContext.get().userId());
    }

    private void requireToken(String token, String requiredScope) {
        if (!StringUtils.hasText(requiredScope) || !StringUtils.hasText(readToken) || !readToken.equals(token)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "invalid catalog service token");
        }
    }

    private Object command(Command command) {
        try {
            return command.run();
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    private Long longValue(Object value) {
        if (value == null || String.valueOf(value).isBlank()) return null;
        if (value instanceof Number number) return number.longValue();
        return Long.parseLong(String.valueOf(value));
    }

    private interface Command {
        Object run();
    }
}
