package com.custoking.ims.schoolcoreservice.api;

import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderInvoiceService;
import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderQuotationService;
import com.custoking.ims.schoolcoreservice.security.TenantScope;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * The tax invoice of an order whose quotation was accepted, the Invoices screen's list and statistics, and Custoking's seller
 * details. This controller checks only the gateway service token and its named scope; that only Operator Superadmin issues,
 * lists, marks paid and keeps the seller details, and who may download an order's invoice, is decided in
 * {@link CatalogOrderInvoiceService}.
 */
@RestController
@RequestMapping("/api/v1/supply")
public class CatalogOrderInvoiceController {
    private final CatalogOrderInvoiceService invoices;
    private final CatalogOrderQuotationService quotations;
    private final String token;

    @Autowired
    public CatalogOrderInvoiceController(CatalogOrderInvoiceService invoices, CatalogOrderQuotationService quotations,
                                         @Value("${catalog.read-token:}") String token) {
        this.invoices = invoices;
        this.quotations = quotations;
        this.token = token == null ? "" : token.trim();
    }

    /** Issues the invoice from the accepted quotation ({@code version} the quotation's) and returns the refreshed quotation view. */
    @PostMapping("/orders/{id}/quotation/invoice")
    public Map<String, Object> issue(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                     @PathVariable String id, @RequestBody Map<String, Object> request) {
        requireToken(token, "order:read");
        invoices.issue(id, version(request));
        return quotations.view(id);
    }

    @PostMapping("/orders/{id}/invoice/send")
    public Map<String, Object> markSent(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                        @PathVariable String id, @RequestBody Map<String, Object> request) {
        requireToken(token, "order:update");
        Object invoiceId = request == null ? null : request.get("invoiceId");
        if (!(invoiceId instanceof String value)) throw new IllegalArgumentException("invoiceId is required");
        invoices.markSent(id, value);
        return quotations.view(id);
    }

    @GetMapping("/orders/{id}/invoice/download")
    public ResponseEntity<byte[]> download(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                           @PathVariable String id) {
        requireToken(token, "order:read");
        CatalogOrderQuotationService.PdfFile file = invoices.pdf(id);
        String name = "Invoice-" + file.name().replaceAll("[^A-Za-z0-9._-]", "_") + ".pdf";
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(file.bytes());
    }

    @GetMapping("/order-invoices")
    public List<Map<String, Object>> list(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                          @RequestParam(defaultValue = "100") int limit) {
        requireToken(token, "invoice:read");
        return invoices.list(limit);
    }

    @GetMapping("/order-invoices/stats")
    public Map<String, Object> stats(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token) {
        requireToken(token, "invoice:read");
        return invoices.stats();
    }

    @PutMapping("/order-invoices/{invoiceId}/payment-status")
    public Map<String, Object> paymentStatus(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                             @PathVariable String invoiceId, @RequestBody Map<String, Object> request) {
        requireToken(token, "invoice:create");
        Object status = request == null ? null : request.get("paymentStatus");
        if (!(status instanceof String text)) throw new IllegalArgumentException("paymentStatus must be AWAITING_PAYMENT or PAID");
        return invoices.setPaymentStatus(invoiceId, text);
    }

    @GetMapping("/invoice-seller-profile")
    public Map<String, Object> sellerProfile(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token) {
        requireToken(token, "invoice:read");
        return invoices.sellerProfile();
    }

    @PutMapping("/invoice-seller-profile")
    public Map<String, Object> updateSellerProfile(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                                   @RequestBody Map<String, Object> request) {
        requireToken(token, "invoice:create");
        return invoices.updateSellerProfile(request);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, Object> invalid(IllegalArgumentException invalid) {
        return Map.of("status", 400, "message", String.valueOf(invalid.getMessage()));
    }

    private static long version(Map<String, Object> request) {
        Object value = request == null ? null : request.get("version");
        if (value instanceof Number number && number.doubleValue() == Math.rint(number.doubleValue())) return number.longValue();
        throw new IllegalArgumentException("version must be a whole number");
    }

    private void requireToken(String supplied, String permission) {
        if (token.isBlank() || !token.equals(supplied)) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "invalid catalog service token");
        TenantScope.requirePermissionIfAuthenticated(permission);
    }
}
