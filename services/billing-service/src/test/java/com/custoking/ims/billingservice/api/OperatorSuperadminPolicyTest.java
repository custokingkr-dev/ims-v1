package com.custoking.ims.billingservice.api;

import com.custoking.ims.billingservice.api.compat.BillingPublicCompatibilityController;
import com.custoking.ims.billingservice.application.BillingInvoiceService;
import com.custoking.ims.billingservice.security.TenantContext;
import com.custoking.ims.billingservice.security.TenantContextFilter;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OperatorSuperadminPolicyTest {
    @AfterEach void clear() { TenantContext.clear(); }

    @Test void superadminCannotReadInvoicesThroughEitherRouteFamily() {
        TenantContext.set(new TenantContext(7L, "sa@x", "SUPERADMIN", 12L, null));
        var invoices = mock(BillingInvoiceService.class);
        assertThrows(ResponseStatusException.class, () -> new BillingInvoiceController(invoices, "token").list("token", null, null, 100));
        assertThrows(ResponseStatusException.class, () -> new BillingPublicCompatibilityController(invoices, "token").list("token", null, null, 100));
        verifyNoInteractions(invoices);
    }

    @Test void newRoleRequiresTheInvoiceGrantOnBothRouteFamilies() throws Exception {
        var invoices = mock(BillingInvoiceService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new BillingInvoiceController(invoices, "token"),
                new BillingPublicCompatibilityController(invoices, "token")).addFilters(new TenantContextFilter()).build();
        for (String path : java.util.List.of("/api/v1/billing/sa/invoices", "/api/v1/sa/invoices")) {
            mvc.perform(get(path).header("X-Billing-Service-Token", "token").header("X-Authenticated-Role", "OPERATOR_SUPERADMIN")
                    .header("X-Authenticated-User-Id", "7")).andExpect(status().isForbidden());
            mvc.perform(get(path).header("X-Billing-Service-Token", "token").header("X-Authenticated-Role", "OPERATOR_SUPERADMIN")
                    .header("X-Authenticated-User-Id", "7").header("X-Authenticated-Permissions", "invoice:read"))
                    .andExpect(status().isOk());
        }
    }

    @Test void customerPermissionsCannotBeReplacedByInvoiceGrants() {
        TenantContext.set(new TenantContext(7L, "ops@x", "OPERATOR_SUPERADMIN", null, null,
                java.util.Set.of("invoice:read", "invoice:create")));
        var invoices = mock(BillingInvoiceService.class);
        var controller = new BillingPublicCompatibilityController(invoices, "token");
        var request = new com.custoking.ims.billingservice.api.dto.CreateBillingCustomerRequest(
                null, "A school", null, null, null, null, 12L, "Branch", true);
        assertThrows(ResponseStatusException.class, () -> controller.customers("token"));
        assertThrows(ResponseStatusException.class, () -> controller.createCustomer("token", request));
        verifyNoInteractions(invoices);

        TenantContext.set(new TenantContext(7L, "ops@x", "OPERATOR_SUPERADMIN", null, null,
                java.util.Set.of("customer:read", "customer:create")));
        controller.customers("token");
        controller.createCustomer("token", request);
        verify(invoices).customers();
        verify(invoices).createCustomer(anyMap());
    }
}
