package com.custoking.ims.billingservice.api.compat;

import com.custoking.ims.billingservice.application.BillingInvoiceService;
import com.custoking.ims.billingservice.persistence.BillingInvoiceRepository.CustomerRow;
import com.custoking.ims.billingservice.persistence.BillingInvoiceRepository.PaymentRow;
import com.custoking.ims.billingservice.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BillingPublicCompatibilityControllerTest {

    private final BillingInvoiceService invoices = mock(BillingInvoiceService.class);
    private final BillingPublicCompatibilityController controller =
            new BillingPublicCompatibilityController(invoices, "billing-token");

    @BeforeEach
    void setSuperAdminContext() {
        // All compat endpoints are superadmin-only (SA billing, customers, payments).
        // Pre-existing tests exercise token-check and delegation; they need OPERATOR_SUPERADMIN context.
        TenantContext.set(new TenantContext(1L, "sa@custoking.com", "OPERATOR_SUPERADMIN", null, null, java.util.Set.of("invoice:read", "invoice:create", "payment:read", "payment:create", "customer:read", "customer:create")));
    }

    @AfterEach
    void clearTenantContext() {
        TenantContext.clear();
    }

    @Test
    void customersRejectsInvalidTokenBeforeDelegating() {
        assertThatThrownBy(() -> controller.customers("wrong-token"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(error -> ((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        verify(invoices, never()).customers();
    }

    @Test
    void createCustomerDelegatesPayload() {
        Map<String, Object> request = Map.of("code", "C-1", "name", "Delhi Public School");
        CustomerRow customer = new CustomerRow(1L, "C-1", "Delhi Public School", null, null,
                null, null, 1L, "Main Branch", true);
        when(invoices.createCustomer(request)).thenReturn(customer);

        Object response = controller.createCustomer("billing-token", new com.custoking.ims.billingservice.api.dto.CreateBillingCustomerRequest("C-1","Delhi Public School",null,null,null,null,null,null,null));

        assertThat(response).isSameAs(customer);
        verify(invoices).createCustomer(request);
    }

    @Test
    void schoolInvoicesDelegates() {
        List<Map<String, Object>> rows = List.of(Map.of("invoiceNo", "INV-1"));
        when(invoices.schoolInvoices()).thenReturn(rows);

        assertThat(controller.schoolInvoices("billing-token")).isSameAs(rows);
    }

    @Test
    void createSchoolInvoiceDelegatesPayload() {
        Map<String, Object> request = Map.of("customerId", 1L,"items",List.of(Map.of("description","Item","quantity",1L,"unitPrice",100L)));
        Map<String, Object> invoice = Map.of("id", 10L, "invoiceNo", "INV-10");
        when(invoices.createSchoolInvoice(request)).thenReturn(invoice);

        Object response = controller.createSchoolInvoice("billing-token", new com.custoking.ims.billingservice.api.dto.CreateSchoolInvoiceRequest(1L,null,null,null,null,null,null,List.of(new com.custoking.ims.billingservice.api.dto.CreateSchoolInvoiceRequest.Item("Item",1L,100L,null))));

        assertThat(response).isSameAs(invoice);
        verify(invoices).createSchoolInvoice(request);
    }

    @Test
    void schoolInvoicePdfReturnsPdfBytes() {
        when(invoices.schoolInvoicePdf(10L)).thenReturn(new byte[] {1, 2, 3});

        var response = controller.schoolInvoicePdf("billing-token", 10L);

        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
        assertThat(response.getBody()).containsExactly(1, 2, 3);
    }

    @Test
    void schoolInvoicePdfMapsMissingInvoiceToNotFound() {
        when(invoices.schoolInvoicePdf(10L)).thenThrow(new IllegalArgumentException("Invoice not found"));

        assertThatThrownBy(() -> controller.schoolInvoicePdf("billing-token", 10L))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(error -> ((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void billingPaymentsDelegate() {
        List<PaymentRow> rows = List.of(payment());
        when(invoices.billingPayments()).thenReturn(rows);

        assertThat(controller.billingPayments("billing-token")).isSameAs(rows);
    }

    @Test
    void createBillingPaymentDelegatesPayload() {
        var request = new com.custoking.ims.billingservice.api.dto.CreateBillingPaymentRequest(10L, 500L, null, "UPI", null, null, "payment-key-1");
        PaymentRow payment = payment();
        when(invoices.createBillingPayment(request)).thenReturn(payment);

        Object response = controller.createBillingPayment("billing-token", request);

        assertThat(response).isSameAs(payment);
        verify(invoices).createBillingPayment(request);
    }

    private PaymentRow payment() {
        return new PaymentRow(1L, 10L, "INV-10", 1L, "Main Branch", LocalDate.parse("2026-06-27"),
                500L, "UPI", "REF-1", null, "Admin");
    }
}
