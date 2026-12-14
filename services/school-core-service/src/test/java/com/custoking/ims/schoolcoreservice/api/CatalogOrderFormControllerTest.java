package com.custoking.ims.schoolcoreservice.api;

import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderFormService;
import com.custoking.ims.schoolcoreservice.persistence.CatalogReadRepository;
import com.custoking.ims.schoolcoreservice.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Set;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CatalogOrderFormControllerTest {
    @Test void dedicatedRevisionRoutePassesIdentityTargetAndWorkflowRevision()throws Exception {
        TenantContext.set(new TenantContext(1L,"ops@example.test","OPERATIONS",10L,null,Set.of(),Set.of("order:update")));
        var request=java.util.UUID.randomUUID();var revision=java.util.UUID.randomUUID();var line=java.util.UUID.randomUUID();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/v1/catalog/orders/CK-1/design-revisions")
            .file(new org.springframework.mock.web.MockMultipartFile("file","draft.png","image/png",new byte[]{1,2}))
            .param("requestId",request.toString()).param("expectedVersion","7").param("replacesAssetId","12").param("lineKey",line.toString())
            .param("assetKind","DESIGN_DRAFT").param("reason","Spelling correction").param("workflowRevision",revision.toString())
            .header("X-Catalog-Service-Token","test-token")).andExpect(status().isOk());
        org.mockito.Mockito.verify(forms).reviseDesign(org.mockito.ArgumentMatchers.eq("CK-1"),org.mockito.ArgumentMatchers.eq(request),org.mockito.ArgumentMatchers.eq(7L),
            org.mockito.ArgumentMatchers.eq(12L),org.mockito.ArgumentMatchers.eq(line),org.mockito.ArgumentMatchers.eq("DESIGN_DRAFT"),org.mockito.ArgumentMatchers.eq("Spelling correction"),
            org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq("draft.png"),org.mockito.ArgumentMatchers.eq(revision));
    }
    @Test void orderDetailsExportRequiresTheServiceToken() throws Exception {
        mvc.perform(get("/api/v1/supply/orders/CK-1/export").param("format","pdf")).andExpect(status().isUnauthorized());
        verifyNoInteractions(forms, orders);
    }
    @Test void exportAndLineUploadRequireTheirExistingPermissions() throws Exception {
        TenantContext.set(new TenantContext(1L,"ops@example.test","OPERATIONS",10L,null,Set.of(),Set.of()));
        mvc.perform(get("/api/v1/supply/orders/CK-1/export").param("format","pdf").header("X-Catalog-Service-Token","test-token")).andExpect(status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/v1/supply/orders/CK-1/lines/11111111-1111-4111-8111-111111111111/design")
                .file(new org.springframework.mock.web.MockMultipartFile("file","test.png","image/png",new byte[]{1})).header("X-Catalog-Service-Token","test-token")).andExpect(status().isForbidden());
        verifyNoInteractions(forms,orders);
    }
    @Test void exportStreamsAnAttachmentAndRejectsUnknownFormats() throws Exception {
        TenantContext.set(new TenantContext(1L,"ops@example.test","OPERATIONS",10L,null,Set.of(),Set.of("order:read")));
        when(forms.exportDetails("CK-1","pdf","https://portal.example.test")).thenReturn(new com.custoking.ims.schoolcoreservice.catalog.domain.OrderDetailsExport.File(new byte[]{1,2},"Order_Details_CK-1.pdf","application/pdf"));
        mvc.perform(get("/api/v1/supply/orders/CK-1/export").param("format","pdf").param("portalOrigin","https://portal.example.test").header("X-Catalog-Service-Token","test-token"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","private, no-store")).andExpect(header().string("Content-Type","application/pdf"))
                .andExpect(header().string("Content-Disposition",org.hamcrest.Matchers.containsString("attachment")));
        mvc.perform(get("/api/v1/supply/orders/CK-1/export").param("format","html").header("X-Catalog-Service-Token","test-token")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/supply/orders/CK-1/export").param("format","xlsx").header("X-Catalog-Service-Token","test-token")).andExpect(status().isBadRequest());
    }
    @Test void managedAssetWritesForwardTheRevisionConfirmation()throws Exception{
        TenantContext.set(new TenantContext(1L,"operator@example.invalid","OPERATIONS",10L,null,Set.of(),Set.of("order:update")));
        var revision=java.util.UUID.randomUUID();var file=new org.springframework.mock.web.MockMultipartFile("file","test.png","image/png",new byte[]{1,2});
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/v1/supply/orders/CK-1/assets").file(file).param("assetKind","DESIGN_DRAFT").header("X-Catalog-Service-Token","test-token").header("X-Workflow-Revision",revision.toString())).andExpect(status().isOk());
        org.mockito.Mockito.verify(forms).upload(org.mockito.ArgumentMatchers.eq("CK-1"),org.mockito.ArgumentMatchers.eq("DESIGN_DRAFT"),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq("test.png"),org.mockito.ArgumentMatchers.eq(revision));
    }
    CatalogOrderFormService forms;
    CatalogReadRepository orders;
    MockMvc mvc;

    @BeforeEach void setup() {
        forms = mock(CatalogOrderFormService.class);
        orders = mock(CatalogReadRepository.class);
        mvc = MockMvcBuilders.standaloneSetup(new CatalogOrderFormController(forms, orders, "test-token")).build();
    }
    @AfterEach void clear() { TenantContext.clear(); }

    @Test void rejectsMissingServiceTokenBeforeReadingAssets() throws Exception {
        mvc.perform(get("/api/v1/supply/orders/CK-1/assets/1/content")).andExpect(status().isUnauthorized());
        verifyNoInteractions(forms, orders);
    }

    @Test void quoteRequiresSuperadminEvenWithQuotePermission() throws Exception {
        TenantContext.set(new TenantContext(1L, "a@school", "ADMIN", 10L, null, Set.of(), Set.of("catalog:quote")));
        mvc.perform(put("/api/v1/supply/orders/CK-1/quote").header("X-Catalog-Service-Token", "test-token")
                .contentType("application/json").content("{\"version\":1,\"lines\":[],\"gstPaise\":0}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(forms, orders);
    }

    @Test void draftUpdatesRequireUpdatePermission() throws Exception {
        TenantContext.set(new TenantContext(1L, "a@school", "ADMIN", 10L, null, Set.of(), Set.of("order:create")));
        mvc.perform(patch("/api/v1/supply/orders/CK-1").header("X-Catalog-Service-Token", "test-token")
                .contentType("application/json").content("{\"version\":0,\"orderData\":{}}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(forms, orders);
    }

    /** The order screen (ProductOrderDetail, the tracker's entry) reads order.trackerManaged from the form payload. */
    @Test void theFormPayloadSaysWhetherTheTrackerManagesTheOrder() throws Exception {
        TenantContext.set(new TenantContext(1L, "sa@x", "SUPERADMIN", null, null, java.util.Set.of(), com.custoking.ims.schoolcoreservice.security.SuperadminOrderTestPermissions.ALL));
        when(forms.detail("CK-1")).thenReturn(new java.util.LinkedHashMap<>(java.util.Map.of("formVersion", 2)));
        when(orders.order("CK-1")).thenReturn(java.util.Optional.of(new CatalogReadRepository.CatalogOrderRow("CK-1", "NOTEBOOKS", "{}",
                0L, 0L, 0L, "ORDER_DETAILS", null, null, null, null, null, null, null, null, "NOT_REQUIRED", "NOT_SUBMITTED",
                null, null, 7L, null, null, null, 1L, 1L, null, null, null, null, null, "School A", 2, "NOT_APPLICABLE", true)));
        mvc.perform(get("/api/v1/supply/orders/CK-1/form").header("X-Catalog-Service-Token", "test-token"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.order.trackerManaged").value(true))
                .andExpect(jsonPath("$.order.productionWorkflowAvailable").doesNotExist());
    }

    /** The order screen headlines the order number and shows the workflow step (design D5, D14); the retired flag is gone. */
    @Test void theFormPayloadCarriesTheOrderNumberAndTheWorkflowStep() throws Exception {
        TenantContext.set(new TenantContext(1L, "sa@x", "SUPERADMIN", null, null, java.util.Set.of(), com.custoking.ims.schoolcoreservice.security.SuperadminOrderTestPermissions.ALL));
        var row = new CatalogReadRepository.CatalogOrderRow("CK-2", "FLEX", "{}",
                0L, 0L, 0L, "CDR_CONVERSION", null, null, null, null, null, null, null, null, "NOT_REQUIRED", "NOT_SUBMITTED",
                null, null, 7L, null, null, null, 4L, 1L, null, null, null, null, null, "School A", 2, "PENDING_PRICING", true,
                "FX-SA_IN-26-11-13-0001", "FX", "{\"order\":3,\"title\":\"CDR Conversion\",\"total\":9,\"completed\":2}");
        when(forms.detail("CK-2")).thenReturn(new java.util.LinkedHashMap<>(java.util.Map.of("formVersion", 2)));
        when(orders.order("CK-2")).thenReturn(java.util.Optional.of(row));
        mvc.perform(get("/api/v1/supply/orders/CK-2/form").header("X-Catalog-Service-Token", "test-token"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.order.productionWorkflowAvailable").doesNotExist())
                .andExpect(jsonPath("$.order.id").value("CK-2")).andExpect(jsonPath("$.order.schoolId").value(4))
                .andExpect(jsonPath("$.order.orderNumber").value("FX-SA_IN-2611130001"))
                .andExpect(jsonPath("$.order.itemCode").value("FX"))
                .andExpect(jsonPath("$.order.workflowStep.order").value(3))
                .andExpect(jsonPath("$.order.workflowStep.title").value("CDR Conversion"))
                .andExpect(jsonPath("$.order.workflowStep.total").value(9))
                .andExpect(jsonPath("$.order.workflowStep.completed").value(2))
                .andExpect(jsonPath("$.order.category").value("FLEX")).andExpect(jsonPath("$.order.order").doesNotExist());
    }

    @Test void anOrderNumberResolvesToItsId() throws Exception {
        TenantContext.set(new TenantContext(1L, "sa@x", "SUPERADMIN", null, null, java.util.Set.of(), com.custoking.ims.schoolcoreservice.security.SuperadminOrderTestPermissions.ALL));
        when(forms.orderByNumber("nb-sa_in-26-11-13-0042")).thenReturn(java.util.Map.of("id", "CK-9", "orderNumber", "NB-SA_IN-2611130042"));
        mvc.perform(get("/api/v1/catalog/orders/by-number/nb-sa_in-26-11-13-0042").header("X-Catalog-Service-Token", "test-token"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value("CK-9"))
                .andExpect(jsonPath("$.orderNumber").value("NB-SA_IN-2611130042"));
        mvc.perform(get("/api/v1/catalog/orders/by-number/NB-1")).andExpect(status().isUnauthorized());
    }

    @Test void streamedFilesArePrivateAndCannotExecuteInline() throws Exception {
        TenantContext.set(new TenantContext(1L, "a@school", "ADMIN", 10L, null, Set.of(), Set.of("order:read")));
        when(forms.content("CK-1", 1L)).thenReturn(new CatalogOrderFormService.AssetContent(new byte[]{1, 2, 3}, "image/png", "design.png"));
        mvc.perform(get("/api/v1/supply/orders/CK-1/assets/1/content").header("X-Catalog-Service-Token", "test-token"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Security-Policy", "sandbox"));
    }
}
