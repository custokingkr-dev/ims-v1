package com.custoking.ims.schoolcoreservice.api;

import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderInvoiceService;
import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderQuotationService;
import com.custoking.ims.schoolcoreservice.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CatalogOrderInvoiceControllerTest {
    private static final String TOKEN = "test-token";
    private static final String ISSUE = "/api/v1/supply/orders/CK-1/quotation/invoice";
    private static final String DOWNLOAD = "/api/v1/supply/orders/CK-1/invoice/download";
    private static final String LIST = "/api/v1/supply/order-invoices";
    private static final String STATS = "/api/v1/supply/order-invoices/stats";
    private static final String INVOICE_ID = "11111111-1111-4111-8111-111111111111";
    private static final String PAYMENT = "/api/v1/supply/order-invoices/" + INVOICE_ID + "/payment-status";
    private static final String SELLER = "/api/v1/supply/invoice-seller-profile";

    private CatalogOrderInvoiceService invoices;
    private CatalogOrderQuotationService quotations;
    private MockMvc mvc;

    @BeforeEach void setup() {
        invoices = mock(CatalogOrderInvoiceService.class);
        quotations = mock(CatalogOrderQuotationService.class);
        when(quotations.view("CK-1")).thenReturn(Map.of("orderId", "CK-1", "invoice", Map.of("invoiceNumber", "CK/2026-27/0001")));
        mvc = MockMvcBuilders.standaloneSetup(new CatalogOrderInvoiceController(invoices, quotations, TOKEN))
                .setControllerAdvice(new CatalogOrderFormExceptionHandler()).build();
    }
    @AfterEach void clear() { TenantContext.clear(); }

    private void as(String... permissions) {
        TenantContext.set(new TenantContext(55L, "operator@custoking.test", "OPERATOR_SUPERADMIN", null, null, Set.of(), Set.of(permissions)));
    }

    @Test void everyRouteRequiresTheServiceToken() throws Exception {
        as("invoice:create", "invoice:read", "order:read");
        mvc.perform(post(ISSUE).contentType(MediaType.APPLICATION_JSON).content("{\"version\":2}")).andExpect(status().isUnauthorized());
        mvc.perform(get(DOWNLOAD)).andExpect(status().isUnauthorized());
        mvc.perform(get(LIST).header("X-Catalog-Service-Token", "wrong")).andExpect(status().isUnauthorized());
        mvc.perform(get(STATS)).andExpect(status().isUnauthorized());
        mvc.perform(put(PAYMENT).contentType(MediaType.APPLICATION_JSON).content("{\"paymentStatus\":\"PAID\"}")).andExpect(status().isUnauthorized());
        mvc.perform(get(SELLER)).andExpect(status().isUnauthorized());
        mvc.perform(put(SELLER).contentType(MediaType.APPLICATION_JSON).content("{\"version\":1}")).andExpect(status().isUnauthorized());
        verifyNoInteractions(invoices, quotations);
    }

    @Test void issueNeedsInvoiceCreateAndReturnsTheRefreshedQuotation() throws Exception {
        as("invoice:read", "order:read");
        mvc.perform(post(ISSUE).header("X-Catalog-Service-Token", TOKEN).contentType(MediaType.APPLICATION_JSON).content("{\"version\":2}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(invoices, quotations);
        as("invoice:create", "order:read");
        mvc.perform(post(ISSUE).header("X-Catalog-Service-Token", TOKEN).contentType(MediaType.APPLICATION_JSON).content("{\"version\":2}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.invoice.invoiceNumber").value("CK/2026-27/0001"));
        verify(invoices).issue("CK-1", 2L);
        mvc.perform(post(ISSUE).header("X-Catalog-Service-Token", TOKEN).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("version must be a whole number"));
        mvc.perform(post(ISSUE).header("X-Catalog-Service-Token", TOKEN).contentType(MediaType.APPLICATION_JSON).content("{\"version\":\"2\"}"))
                .andExpect(status().isBadRequest());
        verifyNoMoreInteractions(invoices);
    }

    @Test void downloadNeedsOrderReadAndReturnsANoStoreSanitisedPdf() throws Exception {
        when(invoices.pdf("CK-1")).thenReturn(new CatalogOrderQuotationService.PdfFile("%PDF-1.4 invoice".getBytes(), "CK/2026-27/0001 \"x\""));
        as("invoice:create", "invoice:read");
        mvc.perform(get(DOWNLOAD).header("X-Catalog-Service-Token", TOKEN)).andExpect(status().isForbidden());
        verifyNoInteractions(invoices);
        as("order:read");
        mvc.perform(get(DOWNLOAD).header("X-Catalog-Service-Token", TOKEN)).andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"Invoice-CK_2026-27_0001__x_.pdf\""))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().bytes("%PDF-1.4 invoice".getBytes()));
    }

    @Test void listAndStatsNeedInvoiceRead() throws Exception {
        when(invoices.list(anyInt())).thenReturn(List.of(Map.of("invoiceNumber", "CK/2026-27/0001")));
        when(invoices.stats()).thenReturn(Map.of("count", 1, "issuedThisMonth", 1));
        as("invoice:create", "order:read");
        mvc.perform(get(LIST).header("X-Catalog-Service-Token", TOKEN)).andExpect(status().isForbidden());
        mvc.perform(get(STATS).header("X-Catalog-Service-Token", TOKEN)).andExpect(status().isForbidden());
        verifyNoInteractions(invoices);
        as("invoice:read");
        mvc.perform(get(LIST).header("X-Catalog-Service-Token", TOKEN)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].invoiceNumber").value("CK/2026-27/0001"));
        verify(invoices).list(100);
        mvc.perform(get(LIST).param("limit", "25").header("X-Catalog-Service-Token", TOKEN)).andExpect(status().isOk());
        verify(invoices).list(25);
        mvc.perform(get(STATS).header("X-Catalog-Service-Token", TOKEN)).andExpect(status().isOk())
                .andExpect(jsonPath("$.issuedThisMonth").value(1));
    }

    @Test void paymentStatusNeedsInvoiceCreateAndPassesTheStatus() throws Exception {
        when(invoices.setPaymentStatus(INVOICE_ID, "PAID")).thenReturn(Map.of("id", INVOICE_ID, "paymentStatus", "PAID"));
        as("invoice:read");
        mvc.perform(put(PAYMENT).header("X-Catalog-Service-Token", TOKEN).contentType(MediaType.APPLICATION_JSON)
                .content("{\"paymentStatus\":\"PAID\"}")).andExpect(status().isForbidden());
        verifyNoInteractions(invoices);
        as("invoice:create");
        mvc.perform(put(PAYMENT).header("X-Catalog-Service-Token", TOKEN).contentType(MediaType.APPLICATION_JSON)
                .content("{\"paymentStatus\":\"PAID\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.paymentStatus").value("PAID"));
        mvc.perform(put(PAYMENT).header("X-Catalog-Service-Token", TOKEN).contentType(MediaType.APPLICATION_JSON)
                .content("{\"paymentStatus\":7}")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("paymentStatus must be AWAITING_PAYMENT or PAID"));
        verify(invoices).setPaymentStatus(INVOICE_ID, "PAID");
        verifyNoMoreInteractions(invoices);
    }

    @Test void sellerProfileReadNeedsInvoiceReadAndUpdateNeedsInvoiceCreate() throws Exception {
        when(invoices.sellerProfile()).thenReturn(Map.of("name", "Custoking", "version", 1));
        when(invoices.updateSellerProfile(any())).thenReturn(Map.of("name", "Custoking Prints", "version", 2));
        as("invoice:create");
        mvc.perform(get(SELLER).header("X-Catalog-Service-Token", TOKEN)).andExpect(status().isForbidden());
        as("invoice:read");
        mvc.perform(put(SELLER).header("X-Catalog-Service-Token", TOKEN).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":1,\"name\":\"Custoking Prints\"}")).andExpect(status().isForbidden());
        verifyNoInteractions(invoices);
        mvc.perform(get(SELLER).header("X-Catalog-Service-Token", TOKEN)).andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Custoking"));
        as("invoice:create");
        mvc.perform(put(SELLER).header("X-Catalog-Service-Token", TOKEN).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":1,\"name\":\"Custoking Prints\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        verify(invoices).updateSellerProfile(Map.of("version", 1, "name", "Custoking Prints"));
    }

    @Test void refusalReasonsReachTheScreenAsAMessage() throws Exception {
        as("invoice:create", "order:read");
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "This order already has an invoice")).when(invoices).issue("CK-1", 3L);
        mvc.perform(post(ISSUE).header("X-Catalog-Service-Token", TOKEN).contentType(MediaType.APPLICATION_JSON).content("{\"version\":3}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("This order already has an invoice"));
        doThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "The invoice cannot print a character in the notes. Reopen and edit the quotation, then accept and issue again."))
                .when(invoices).issue("CK-1", 4L);
        mvc.perform(post(ISSUE).header("X-Catalog-Service-Token", TOKEN).contentType(MediaType.APPLICATION_JSON).content("{\"version\":4}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message")
                        .value("The invoice cannot print a character in the notes. Reopen and edit the quotation, then accept and issue again."));
        when(invoices.pdf("CK-1")).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "No invoice for this order"));
        mvc.perform(get(DOWNLOAD).header("X-Catalog-Service-Token", TOKEN)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("No invoice for this order"));
        when(invoices.setPaymentStatus(INVOICE_ID, "PAID")).thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Only Operator Superadmin with invoice:create can do this"));
        mvc.perform(put(PAYMENT).header("X-Catalog-Service-Token", TOKEN).contentType(MediaType.APPLICATION_JSON)
                .content("{\"paymentStatus\":\"PAID\"}")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Only Operator Superadmin with invoice:create can do this"));
        verify(quotations, never()).view(any());
    }
}
