package com.custoking.ims.schoolcoreservice.api;

import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderQuotationService;
import com.custoking.ims.schoolcoreservice.persistence.QuotationVersionConflictException;
import com.custoking.ims.schoolcoreservice.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CatalogOrderQuotationControllerTest {
    private static final String BASE = "/api/v1/supply/orders/CK-1/quotation";
    private CatalogOrderQuotationService quotations;
    private MockMvc mvc;

    @BeforeEach void setup() {
        quotations = mock(CatalogOrderQuotationService.class);
        when(quotations.view("CK-1")).thenReturn(Map.of("status", "DRAFT"));
        mvc = MockMvcBuilders.standaloneSetup(new CatalogOrderQuotationController(quotations, "test-token"))
                .setControllerAdvice(new CatalogOrderFormExceptionHandler()).build();
    }
    @AfterEach void clear() { TenantContext.clear(); }

    private void as(String... permissions) {
        TenantContext.set(new TenantContext(1L, "u@example.test", "OPERATIONS", 10L, null, Set.of(), Set.of(permissions)));
    }

    @Test void everyRouteRequiresTheServiceToken() throws Exception {
        mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/download")).andExpect(status().isUnauthorized());
        mvc.perform(put(BASE).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/send").contentType(MediaType.APPLICATION_JSON).content("{\"version\":1}")).andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/reopen").contentType(MediaType.APPLICATION_JSON).content("{\"version\":1}")).andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/accept").contentType(MediaType.APPLICATION_JSON).content("{\"version\":1}")).andExpect(status().isUnauthorized());
        verifyNoInteractions(quotations);
    }

    @Test void readNeedsOrderReadAndReturnsTheView() throws Exception {
        as();
        mvc.perform(get(BASE).header("X-Catalog-Service-Token", "test-token")).andExpect(status().isForbidden());
        verifyNoInteractions(quotations);
        as("order:read");
        mvc.perform(get(BASE).header("X-Catalog-Service-Token", "test-token")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test void downloadNeedsOrderReadAndReturnsASanitisedPdfAttachment() throws Exception {
        var file = new CatalogOrderQuotationService.PdfFile("%PDF-1.4 test".getBytes(), "CK/2026-27/0001 \"x\"");
        when(quotations.pdf("CK-1")).thenReturn(file);
        as();
        mvc.perform(get(BASE + "/download").header("X-Catalog-Service-Token", "test-token")).andExpect(status().isForbidden());
        verifyNoInteractions(quotations);
        as("order:read");
        mvc.perform(get(BASE + "/download").header("X-Catalog-Service-Token", "test-token")).andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"Quotation-CK_2026-27_0001__x_.pdf\""))
                .andExpect(content().bytes("%PDF-1.4 test".getBytes()));
        when(quotations.pdf("CK-1")).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "No quotation for this order"));
        mvc.perform(get(BASE + "/download").header("X-Catalog-Service-Token", "test-token")).andExpect(status().isNotFound());
    }

    @Test void saveNeedsQuotePermissionAndSendAndReopenNeedOrderRead() throws Exception {
        as("order:approve");
        mvc.perform(put(BASE).header("X-Catalog-Service-Token", "test-token").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":null}")).andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/send").header("X-Catalog-Service-Token", "test-token").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":1}")).andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/reopen").header("X-Catalog-Service-Token", "test-token").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":1}")).andExpect(status().isForbidden());
        verifyNoInteractions(quotations);
        as("catalog:quote", "order:read");
        mvc.perform(put(BASE).header("X-Catalog-Service-Token", "test-token").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":3,\"gstPaise\":0}")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DRAFT"));
        mvc.perform(post(BASE + "/send").header("X-Catalog-Service-Token", "test-token").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":4}")).andExpect(status().isOk());
        mvc.perform(post(BASE + "/reopen").header("X-Catalog-Service-Token", "test-token").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":5}")).andExpect(status().isOk());
        verify(quotations).save(eq("CK-1"), any());
        verify(quotations).send("CK-1", 4L);
        verify(quotations).reopen("CK-1", 5L);
    }

    @Test void acceptNeedsOrderReadAndDelegatesTheConfirmationNote() throws Exception {
        as("catalog:quote");
        mvc.perform(post(BASE + "/accept").header("X-Catalog-Service-Token", "test-token").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":2,\"note\":\"ok\"}")).andExpect(status().isForbidden());
        verifyNoInteractions(quotations);
        as("order:read");
        mvc.perform(post(BASE + "/accept").header("X-Catalog-Service-Token", "test-token").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":2,\"note\":\"ok\"}")).andExpect(status().isOk());
        verify(quotations).accept("CK-1", 2L, "ok");
    }

    @Test void serviceRefusalsKeepTheirStatusAndInvalidInputIsA400() throws Exception {
        as("catalog:quote", "order:read");
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "stale")).when(quotations).send("CK-1", 1L);
        mvc.perform(post(BASE + "/send").header("X-Catalog-Service-Token", "test-token").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":1}")).andExpect(status().isConflict());
        doThrow(new IllegalArgumentException("bad line")).when(quotations).save(eq("CK-1"), any());
        mvc.perform(put(BASE).header("X-Catalog-Service-Token", "test-token").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":1}")).andExpect(status().isBadRequest());
        mvc.perform(post(BASE + "/send").header("X-Catalog-Service-Token", "test-token").contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andExpect(status().isBadRequest());
        mvc.perform(post(BASE + "/reopen").header("X-Catalog-Service-Token", "test-token").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":\"x\"}")).andExpect(status().isBadRequest());
    }

    @Test void refusalReasonsReachTheScreenAsAMessage() throws Exception {
        as("catalog:quote", "order:read");
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "The quotation cannot change while the order is CANCELLED")).when(quotations).send("CK-1", 1L);
        mvc.perform(post(BASE + "/send").header("X-Catalog-Service-Token", "test-token").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":1}")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("The quotation cannot change while the order is CANCELLED"))
                .andExpect(jsonPath("$.code").doesNotExist());
        when(quotations.pdf("CK-1")).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "No quotation for this order"));
        mvc.perform(get(BASE + "/download").header("X-Catalog-Service-Token", "test-token")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("No quotation for this order"));
        // The controller's own handler still answers invalid input.
        doThrow(new IllegalArgumentException("bad line")).when(quotations).save(eq("CK-1"), any());
        mvc.perform(put(BASE).header("X-Catalog-Service-Token", "test-token").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":1}")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("bad line"));
    }

    @Test void aStaleVersionIsMarkedSoTheScreenCanTellItFromOtherConflicts() throws Exception {
        as("catalog:quote", "order:read");
        doThrow(new QuotationVersionConflictException("This quotation changed; reload and try again")).when(quotations).send("CK-1", 1L);
        mvc.perform(post(BASE + "/send").header("X-Catalog-Service-Token", "test-token").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":1}")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("This quotation changed; reload and try again"))
                .andExpect(jsonPath("$.code").value("QUOTATION_VERSION_CONFLICT"));
    }
}
