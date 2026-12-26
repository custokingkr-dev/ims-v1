package com.custoking.ims.schoolcoreservice.api.internal;

import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderQuotationService;
import com.custoking.ims.schoolcoreservice.security.MachineCallerFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The order workflow engine asks whether an order's quotation is accepted (quotation and billing PR 3). An order with no
 * quotation answers 200 with no status; only an unknown order is a 404. Callers are checked by MachineCallerFilter.
 */
class CatalogQuotationMachineControllerTest {
    CatalogOrderQuotationService quotations;
    MockMvc mvc;

    @BeforeEach void setup() {
        quotations = mock(CatalogOrderQuotationService.class);
        mvc = MockMvcBuilders.standaloneSetup(new CatalogQuotationMachineController(quotations)).build();
    }

    @Test void returnsStatusAndAccepted() throws Exception {
        for (String[] expected : new String[][] {{"CK-A", "ACCEPTED", "true"}, {"CK-I", "INVOICED", "true"}, {"CK-S", "SENT", "false"},
                {"CK-D", "DRAFT", "false"}}) {
            when(quotations.machineStatus(expected[0])).thenReturn(CatalogOrderQuotationService.machineStatusView(expected[0], expected[1]));
            mvc.perform(get("/api/v1/internal/catalog-orders/" + expected[0] + "/quotation-status"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.orderId").value(expected[0]))
                    .andExpect(jsonPath("$.status").value(expected[1]))
                    .andExpect(jsonPath("$.accepted").value(Boolean.parseBoolean(expected[2])));
        }

        when(quotations.machineStatus("CK-NONE")).thenReturn(CatalogOrderQuotationService.machineStatusView("CK-NONE", null));
        mvc.perform(get("/api/v1/internal/catalog-orders/CK-NONE/quotation-status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value("CK-NONE"))
                .andExpect(jsonPath("$.status").doesNotExist())
                .andExpect(jsonPath("$.accepted").value(false));

        when(quotations.machineStatus("CK-UNKNOWN")).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));
        mvc.perform(get("/api/v1/internal/catalog-orders/CK-UNKNOWN/quotation-status")).andExpect(status().isNotFound());
    }

    /** The status keeps the key even when there is no quotation, so the engine reads an explicit null and not a missing field. */
    @Test void noQuotationAnswersAnExplicitNullStatus() {
        var view = CatalogOrderQuotationService.machineStatusView("CK-NONE", null);
        org.assertj.core.api.Assertions.assertThat(view).containsEntry("orderId", "CK-NONE").containsEntry("status", null)
                .containsEntry("accepted", false);
    }

    /** Unsigned and forged callers never reach the quotation read. */
    @Test void callerWithoutASignedAllowListedIdentityIsRefused() throws Exception {
        var env = new MockEnvironment().withProperty("CATALOG_TRACKER_CALLER_SERVICE_ACCOUNTS", "operations@project.iam.gserviceaccount.com");
        var guarded = MockMvcBuilders.standaloneSetup(new CatalogQuotationMachineController(quotations))
                .addFilters(new MachineCallerFilter(env)).build();
        guarded.perform(get("/api/v1/internal/catalog-orders/CK-A/quotation-status")).andExpect(status().isForbidden());
        guarded.perform(get("/api/v1/internal/catalog-orders/CK-A/quotation-status").header("Authorization", "Bearer forged"))
                .andExpect(status().isForbidden());
        guarded.perform(get("/api/v1/internal/catalog-orders/CK-A/quotation-status").header("X-Authenticated-User-Id", "1")
                        .header("X-Authenticated-Role", "SUPERADMIN"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(quotations);
    }
}
