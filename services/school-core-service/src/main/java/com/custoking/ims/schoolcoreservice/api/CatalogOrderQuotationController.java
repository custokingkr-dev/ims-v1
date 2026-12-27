package com.custoking.ims.schoolcoreservice.api;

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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * The quotation of an order. This controller checks only the gateway service token and its named scope; who may do what
 * (platform order admin with {@code catalog:quote}, the school's own admin with {@code order:approve}) is decided in the service.
 */
@RestController
@RequestMapping("/api/v1/supply/orders")
public class CatalogOrderQuotationController {
    private final CatalogOrderQuotationService quotations;
    private final String token;

    @Autowired
    public CatalogOrderQuotationController(CatalogOrderQuotationService quotations,
                                           @Value("${catalog.read-token:}") String token) {
        this.quotations = quotations;
        this.token = token == null ? "" : token.trim();
    }

    @GetMapping("/{id}/quotation")
    public Map<String, Object> read(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                    @PathVariable String id) {
        requireToken(token, "order:read");
        return quotations.view(id);
    }

    @GetMapping("/{id}/quotation/download")
    public ResponseEntity<byte[]> download(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                           @PathVariable String id) {
        requireToken(token, "order:read");
        CatalogOrderQuotationService.PdfFile file = quotations.pdf(id);
        String name = "Quotation-" + file.name().replaceAll("[^A-Za-z0-9._-]", "_") + ".pdf";
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(file.bytes());
    }

    @PutMapping("/{id}/quotation")
    public Map<String, Object> save(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                    @PathVariable String id, @RequestBody Map<String, Object> request) {
        requireToken(token, "catalog:quote");
        quotations.save(id, request);
        return quotations.view(id);
    }

    @org.springframework.web.bind.annotation.PatchMapping("/{id}/order-details")
    public Map<String, Object> editOrderDetails(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                                  @PathVariable String id, @RequestBody Map<String, Object> request) {
        requireToken(token, "order:update");
        quotations.editOrderDetails(id, request);
        return quotations.view(id);
    }

    @PostMapping("/{id}/quotation/send")
    public Map<String, Object> send(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                    @PathVariable String id, @RequestBody Map<String, Object> request) {
        requireToken(token, "order:read");
        quotations.send(id, version(request));
        return quotations.view(id);
    }

    @PostMapping("/{id}/quotation/reopen")
    public Map<String, Object> reopen(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                      @PathVariable String id, @RequestBody Map<String, Object> request) {
        requireToken(token, "order:read");
        quotations.reopen(id, version(request));
        return quotations.view(id);
    }

    @PostMapping("/{id}/quotation/accept")
    public Map<String, Object> accept(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                      @PathVariable String id, @RequestBody Map<String, Object> request) {
        requireToken(token, "order:read");
        Object note = request.get("note");
        quotations.accept(id, version(request), note == null ? null : String.valueOf(note));
        return quotations.view(id);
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
