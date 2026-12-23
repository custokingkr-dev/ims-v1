package com.custoking.ims.billingservice.api;

import com.custoking.ims.billingservice.api.dto.CreateInvoiceRequest;
import com.custoking.ims.billingservice.api.dto.UpdateInvoiceRequest;
import com.custoking.ims.billingservice.application.BillingInvoiceService;
import com.custoking.ims.billingservice.security.TenantScope;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/billing/sa/invoices")
public class BillingInvoiceController {

    private final BillingInvoiceService invoices;
    private final String serviceToken;

    public BillingInvoiceController(
            BillingInvoiceService invoices,
            @Value("${billing.service-token:}") String serviceToken) {
        this.invoices = invoices;
        this.serviceToken = serviceToken == null ? "" : serviceToken.trim();
    }

    @GetMapping
    public Object list(
            @RequestHeader(value = "X-Billing-Service-Token", required = false) String token,
            @RequestParam(required = false) Long schoolId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "100") int limit) {
        requireToken(token, "billing:read");
        TenantScope.requireOperatorSuperAdmin("invoice:read");
        return invoices.list(schoolId, status, limit);
    }

    @GetMapping("/stats")
    public Object stats(
            @RequestHeader(value = "X-Billing-Service-Token", required = false) String token) {
        requireToken(token, "billing:read");
        TenantScope.requireOperatorSuperAdmin("invoice:read");
        return invoices.stats();
    }

    @GetMapping("/{id}")
    public Object byId(
            @RequestHeader(value = "X-Billing-Service-Token", required = false) String token,
            @PathVariable String id) {
        requireToken(token, "billing:read");
        TenantScope.requireOperatorSuperAdmin("invoice:read");
        var invoice = invoices.byId(id);
        if (invoice == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "invoice not found");
        }
        return invoice;
    }

    @GetMapping("/by-order/{orderRef}")
    public Object byOrder(
            @RequestHeader(value = "X-Billing-Service-Token", required = false) String token,
            @PathVariable String orderRef) {
        requireToken(token, "billing:read");
        TenantScope.requireOperatorSuperAdmin("invoice:read");
        var invoice = invoices.byOrderRef(orderRef);
        if (invoice == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "invoice not found");
        }
        return invoice;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Object create(
            @RequestHeader(value = "X-Billing-Service-Token", required = false) String token,
            @Valid @RequestBody CreateInvoiceRequest dto) {
        requireToken(token, "billing:write");
        TenantScope.requireOperatorSuperAdmin("invoice:create");
        Map<String, Object> body = new HashMap<>();
        body.put("school", dto.school());
        if (dto.orderRef() != null) body.put("orderRef", dto.orderRef());
        if (dto.schoolId() != null) body.put("schoolId", dto.schoolId());
        if (dto.description() != null) body.put("description", dto.description());
        if (dto.qty() != null) body.put("qty", dto.qty());
        if (dto.rate() != null) body.put("rate", dto.rate());
        if (dto.amount() != null) body.put("amount", dto.amount());
        if (dto.notes() != null) body.put("notes", dto.notes());
        return invoices.create(body);
    }

    @PatchMapping("/{id}")
    public Object update(
            @RequestHeader(value = "X-Billing-Service-Token", required = false) String token,
            @PathVariable String id,
            @Valid @RequestBody UpdateInvoiceRequest dto) {
        requireToken(token, "billing:write");
        TenantScope.requireOperatorSuperAdmin("invoice:create");
        // Null-gate every field: absent field = key not in map = repo keeps existing value.
        // Mirrors the containsKey semantics in BillingInvoiceRepository.update().
        Map<String, Object> body = new HashMap<>();
        if (dto.description() != null) body.put("description", dto.description());
        if (dto.qty() != null)         body.put("qty",         dto.qty());
        if (dto.rate() != null)        body.put("rate",        dto.rate());
        if (dto.school() != null)      body.put("school",      dto.school());
        if (dto.status() != null)      body.put("status",      dto.status());
        if (dto.notes() != null)       body.put("notes",       dto.notes());
        var invoice = invoices.update(id, body);
        if (invoice == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "invoice not found");
        }
        return invoice;
    }

    private void requireToken(String token, String requiredScope) {
        if (!StringUtils.hasText(requiredScope)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "missing internal route scope" );
        }
        if (!StringUtils.hasText(serviceToken) || !serviceToken.equals(token)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "invalid billing service token");
        }
    }
}

