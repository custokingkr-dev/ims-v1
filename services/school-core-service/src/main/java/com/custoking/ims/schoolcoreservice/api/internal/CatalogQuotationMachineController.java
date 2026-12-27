package com.custoking.ims.schoolcoreservice.api.internal;

import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderQuotationService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * The order workflow engine's read of an order's quotation (quotation and billing PR 3): the Quotation &amp; Billing stage
 * holds production until the school has accepted. Cloud Run IAM and the exact signed MachineCallerFilter authorize the
 * caller (only operations-service's service account is on CATALOG_TRACKER_CALLER_SERVICE_ACCOUNTS); no shared token or
 * user context.
 */
@RestController
@RequestMapping("/api/v1/internal/catalog-orders")
public class CatalogQuotationMachineController {
    private final CatalogOrderQuotationService quotations;

    public CatalogQuotationMachineController(CatalogOrderQuotationService quotations) {
        this.quotations = quotations;
    }

    /**
     * {@code {orderId, status, accepted}}: status is DRAFT, SENT, ACCEPTED or INVOICED, or null when the order has no
     * quotation yet; accepted is true for ACCEPTED and INVOICED. An unknown order is a 404.
     */
    public record Enrollment(long expectedVersion, long actorId) { }

    @PutMapping("/{orderId}/quotation-status")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void enrollBilling(@PathVariable String orderId,
                              @org.springframework.web.bind.annotation.RequestBody Enrollment enrollment) {
        quotations.enrollBilling(orderId, enrollment.expectedVersion(), enrollment.actorId());
    }

    @GetMapping("/{orderId}/quotation-status")
    public Map<String, Object> quotationStatus(@PathVariable String orderId) {
        return quotations.machineStatus(orderId);
    }
}
