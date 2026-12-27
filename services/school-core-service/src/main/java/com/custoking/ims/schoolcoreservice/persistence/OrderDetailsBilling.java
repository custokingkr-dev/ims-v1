package com.custoking.ims.schoolcoreservice.persistence;

import com.custoking.ims.schoolcoreservice.security.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Set;

/** Catalogue rules for the commercial work done during Order Details. */
final class OrderDetailsBilling {
    private static final Set<String> AWARDS = Set.of("MEDALS", "TROPHIES", "TIES");

    private OrderDetailsBilling() { }

    static boolean supports(String category) {
        return category != null && (CatalogOrderQuotationService.eligible(category) || AWARDS.contains(category));
    }

    static boolean required(Map<String, Object> order) {
        return Boolean.TRUE.equals(order.get("order_details_billing"));
    }

    static boolean isOpen(Map<String, Object> order) {
        return required(order) && "ORDER_DETAILS".equals(order.get("status"));
    }

    static boolean canCoordinate() {
        var caller = TenantContext.get();
        return (caller.isOperations() || caller.isOperatorSuperAdmin())
                && caller.hasPermission("order:read") && caller.hasPermission("order:update");
    }

    static void requireCoordinator() {
        if (!canCoordinate()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only Operations can record school communication for this order");
        }
    }
}
