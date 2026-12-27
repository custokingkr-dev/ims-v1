package com.custoking.ims.schoolcoreservice.persistence;

import com.custoking.ims.schoolcoreservice.catalog.domain.ProductFormRuleEngine;
import com.custoking.ims.schoolcoreservice.catalog.domain.ProductFormValidationException;
import com.custoking.ims.schoolcoreservice.infrastructure.CatalogOrderAssetStorage;
import com.custoking.ims.schoolcoreservice.outbox.OutboxWriter;
import com.custoking.ims.schoolcoreservice.security.TenantContext;
import com.custoking.ims.schoolcoreservice.security.TenantAwareDataSource;
import com.custoking.ims.schoolcoreservice.security.ModuleEntitlementGuard;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CatalogOrderFormIntegrationTest {
    static PostgreSQLContainer<?> pg;
    static JdbcClient jdbc;
    static TransactionTemplate transaction;
    static CatalogReadRepository orders;
    static CatalogOrderFormService forms;
    static CatalogOrderQuotationService quotations;
    static ProductCatalogRepository products;
    @TempDir static Path assets;

    @BeforeAll
    static void setup() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker required");
        pg = new PostgreSQLContainer<>("postgres:16").withUsername("owner").withPassword("owner");
        pg.start();
        for (String schema : List.of("tenant_school", "catalog")) {
            Flyway.configure().dataSource(pg.getJdbcUrl(), "owner", "owner").schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration/" + schema).load().migrate();
        }
        var dataSource = new DriverManagerDataSource(pg.getJdbcUrl(), "owner", "owner");
        jdbc = JdbcClient.create(dataSource);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        var outbox = new OutboxWriter(jdbc, new ObjectMapper(), "tenant_school");
        products = new ProductCatalogRepository(jdbc, new ObjectMapper(), outbox, true);
        forms = new CatalogOrderFormService(jdbc, products, new ProductFormRuleEngine(),
                new CatalogOrderAssetStorage("", "local", assets.toString()), outbox, null);
        orders = new CatalogReadRepository(jdbc, outbox);
        orders.configureProductForms(forms, products);
        quotations = new CatalogOrderQuotationService(jdbc, forms, new CatalogOrderQuotationRepository(jdbc), new CatalogOrderInvoiceRepository(jdbc), outbox);
        jdbc.sql("INSERT INTO tenant_school.schools(id, name, short_code, active, created_at) VALUES (1,'School A','SCA',true,now()),(2,'School B','SCB',true,now()),(3,'Disabled School','SCD',true,now())").update();
        jdbc.sql("INSERT INTO tenant_school.school_module_entitlements(school_id,module_code,enabled) VALUES (1,'ORDERS',true),(2,'ORDERS',true),(3,'ORDERS',false)").update();
        jdbc.sql("CREATE ROLE app_rt LOGIN PASSWORD 'app_rt' NOINHERIT NOCREATEROLE NOCREATEDB NOBYPASSRLS").update();
        jdbc.sql("GRANT USAGE ON SCHEMA catalog, tenant_school TO app_rt").update();
        jdbc.sql("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA catalog, tenant_school TO app_rt").update();
        jdbc.sql("GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA catalog, tenant_school TO app_rt").update();
    }

    @BeforeEach
    void clear() {
        tx(() -> {
            jdbc.sql("DELETE FROM catalog.catalog_orders").update();
            jdbc.sql("DELETE FROM tenant_school.outbox_events").update();
            jdbc.sql("UPDATE catalog.product_form_rules SET params = jsonb_set(params, '{value}', '1000') WHERE rule_type = 'FLOOR_VALUE'").update();
            return null;
        });
        school(1);
    }

    @AfterEach void clearContext() { TenantContext.clear(); }
    @AfterAll static void stop() { if (pg != null) pg.stop(); }

    @Test void oldStructuredWorkflowWriterIsRefusedAndAwarePlacementUsesDatabaseTime(){
        var created=create(false,400,600);
        assertThatThrownBy(()->tx(()->jdbc.sql("UPDATE catalog.catalog_orders SET placed_at=now(),status='ORDER_DETAILS' WHERE id=:id").param("id",created.id()).update()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class).hasMessageContaining("placement protocol");
        tx(()->orders.placeOrder(created.id(),7L));
        assertThat(jdbc.sql("SELECT placed_at IS NOT NULL FROM catalog.catalog_orders WHERE id=:id").param("id",created.id()).query(Boolean.class).single()).isTrue();
    }
    @Test void placementWaitsForPublicationAndSamplesTimeAfterTheLock()throws Exception{
        var pool=java.util.concurrent.Executors.newSingleThreadExecutor();var started=new java.util.concurrent.CountDownLatch(1);
        var future=new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<java.time.OffsetDateTime>>();
        try{
            var barrier=tx(()->{
                jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended('workflow-configuration|NOTEBOOK_ORDER_TRACKER|NOTEBOOKS|NON_CUSTOMISED',0))").query((r,n)->0).single();
                future.set(pool.submit(()->tx(()->{started.countDown();return new CatalogWorkflowPlacementProtocol(jdbc).placementTime("NOTEBOOK_ORDER_TRACKER","NOTEBOOKS",false);})));
                try{assertThat(started.await(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.TimeoutException.class,()->future.get().get(150,java.util.concurrent.TimeUnit.MILLISECONDS));}catch(InterruptedException e){throw new IllegalStateException(e);}
                return jdbc.sql("SELECT clock_timestamp()").query(java.time.OffsetDateTime.class).single();
            });
            assertThat(future.get().get(5,java.util.concurrent.TimeUnit.SECONDS)).isAfterOrEqualTo(barrier);
        }finally{pool.shutdownNow();}
    }
    @Test void catalogueCapabilityReportsItsDatabaseAndConditionalAssignmentRejectsAStaleReader(){
        var protocol=new CatalogWorkflowPlacementProtocol(jdbc);var cap=tx(()->protocol.capability("NOTEBOOKS"));
        assertThat(cap.protocolVersion()).isEqualTo(1);assertThat(cap.databaseIdentity()).hasSize(64);assertThat(cap.workflowDefinition()).isEqualTo("NOTEBOOK_ORDER_TRACKER");
        assertThatThrownBy(()->tx(()->products.assignWorkflow("NOTEBOOKS",null,null,"NOTEBOOK_ORDER_TRACKER","NB","notebook")))
                .isInstanceOf(ResponseStatusException.class).extracting(e->((ResponseStatusException)e).getStatusCode().value()).isEqualTo(409);
    }
    @Test void knownSpecialisedCategoryCannotChangeFamilyThroughEitherAdministrationPath(){
        assertThatThrownBy(()->tx(()->products.update("categories","NOTEBOOKS",Map.of("workflowDefinition","GENERAL_ITEM_ORDER_WORKFLOW"))))
                .isInstanceOf(ProductFormValidationException.class).hasMessageContaining("domain workflow");
        var existing=tx(()->ProductFormRuleEngine.map(products.form("FLIERS",true).get("category")));
        assertThatThrownBy(()->tx(()->products.assignWorkflow("FLIERS",(String)existing.get("workflowDefinition"),(String)existing.get("orderCode"),"GENERAL_ITEM_ORDER_WORKFLOW","FE","flier")))
                .isInstanceOf(ProductFormValidationException.class).hasMessageContaining("domain workflow");
    }
    @Test void conditionalAssignmentEnablesOnlyTheCategoryTheCallerReviewed(){
        tx(()->products.create("categories",Map.of("code","CONFIG_TEST","label","Configuration fixture","active",false,"formEnabled",false)));
        var assigned=tx(()->products.assignWorkflow("CONFIG_TEST",null,null,"GENERAL_ITEM_ORDER_WORKFLOW","QZZZ","fixture"));
        assertThat(assigned.get("workflowDefinition")).isEqualTo("GENERAL_ITEM_ORDER_WORKFLOW");assertThat(assigned.get("orderCode")).isEqualTo("QZZZ");
        assertThatThrownBy(()->tx(()->products.assignWorkflow("CONFIG_TEST",null,null,"GENERAL_ITEM_ORDER_WORKFLOW","QZZZ","fixture")))
                .isInstanceOf(ResponseStatusException.class).extracting(e->((ResponseStatusException)e).getStatusCode().value()).isEqualTo(409);
    }
    @Test void capabilityDoesNotClaimTheProtocolWhenItsDatabaseGuardIsDisabled(){
        tx(()->{jdbc.sql("ALTER TABLE catalog.catalog_orders DISABLE TRIGGER require_workflow_placement_protocol").update();
            try{assertThat(new CatalogWorkflowPlacementProtocol(jdbc).capability("NOTEBOOKS").protocolVersion()).isZero();}
            finally{jdbc.sql("ALTER TABLE catalog.catalog_orders ENABLE TRIGGER require_workflow_placement_protocol").update();}return null;});
    }

    @Test
    void trophyCatalogueCarriesTheRefreshedPricesWithoutChangingItsVariants() {
        String spec = "SELECT o.spec_text FROM catalog.product_options o JOIN catalog.product_option_groups g ON g.id = o.group_id "
                + "WHERE g.category_code = 'TROPHIES' AND g.code = 'VARIANT' AND o.code = :code";
        assertThat(jdbc.sql(spec).param("code", "T_WM001_B").query(String.class).single()).isEqualTo("Trophy; catalogue Rs. 3081");
        assertThat(jdbc.sql(spec).param("code", "T_A_3_A").query(String.class).single()).isEqualTo("Economic Trophy; catalogue Rs. 51");
        assertThat(jdbc.sql(spec).param("code", "T_9800_A").query(String.class).single()).isEqualTo("Trophy; catalogue price on request");
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.product_options o JOIN catalog.product_option_groups g ON g.id = o.group_id "
                + "WHERE g.category_code = 'TROPHIES' AND g.code = 'VARIANT'").query(Long.class).single()).isEqualTo(2420L);
    }

    @Test
    void trophyOrderKeepsItsCategoryAndModelSizeThroughQuoteAndDelivery() {
        var data = Map.of("orderSelections", Map.of(), "lines", List.of(
                Map.of("selections", Map.of("VARIANT", "T_WM001_B", "AWARD_TEXT", "Award winner", "STICKER_ONLY", "NO"), "bookCount", 3, "pageCount", 99)));
        var created = tx(() -> orders.createOrder(Map.of("category", "TROPHIES", "orderData", data,
                "notes", "Annual sports awards")));
        jdbc.sql("UPDATE catalog.catalog_orders SET form_snapshot=jsonb_set(form_snapshot #- '{category,productionProfile}','{category,workflowDefinition}','null'::jsonb) WHERE id=:id").param("id",created.id()).update();
        assertThat(created.category()).isEqualTo("TROPHIES");
        assertThat(created.formVersion()).isEqualTo(2);
        assertThat(created.totalAmount()).isZero();
        assertThat(created.orderData()).contains("WM001 / Size B").doesNotContain("printed pages");
        var detail = tx(() -> forms.detail(created.id()));
        assertThat(detailLines(detail).getFirst().get("pageCount")).isEqualTo(1);
        assertThat(tx(() -> orders.placeOrder(created.id(), 7L)).status()).isEqualTo("PROCESSING");
        assertThatThrownBy(() -> tx(() -> { forms.quote(created.id(), quote(created.id(), 280100, 0)); return null; }))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("403");
        superadmin();
        tx(() -> { forms.quote(created.id(), quote(created.id(), 280100, 0)); return null; });
        assertThat(tx(() -> orders.order(created.id()).orElseThrow()).totalAmount()).isEqualTo(840300);
        tx(() -> orders.approveBySuperadmin(created.id()));
        assertThat(tx(() -> orders.markDelivered(created.id(), 99L)).status()).isEqualTo("DELIVERED");
    }

    @Test
    void trophiesRejectInventedVariantsAndClientPricesAndDoNotFallBackWhenDisabled() {
        var invalid = Map.of("orderSelections", Map.of(), "lines", List.of(
                Map.of("selections", Map.of("VARIANT", "T_WM001_Z", "AWARD_TEXT", "Award winner", "STICKER_ONLY", "NO"), "bookCount", 1, "pageCount", 1)));
        assertThatThrownBy(() -> tx(() -> orders.createOrder(Map.of("category", "TROPHIES", "orderData", invalid))))
                .isInstanceOf(ProductFormValidationException.class);
        var valid = Map.of("orderSelections", Map.of(), "lines", List.of(
                Map.of("selections", Map.of("VARIANT", "T_WM001_A", "AWARD_TEXT", "Award winner", "STICKER_ONLY", "NO"), "bookCount", 1, "pageCount", 1)));
        assertThatThrownBy(() -> tx(() -> orders.createOrder(Map.of("category", "TROPHIES", "orderData", valid, "totalAmount", 1))))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("server-owned");
        jdbc.sql("UPDATE catalog.product_categories SET form_enabled = false WHERE code = 'TROPHIES'").update();
        try {
            assertThatThrownBy(() -> tx(() -> orders.createOrder(Map.of("category", "TROPHIES", "orderData", valid))))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("503");
            assertThat(jdbc.sql("SELECT count(*) FROM catalog.catalog_orders").query(Long.class).single()).isZero();
        } finally {
            jdbc.sql("UPDATE catalog.product_categories SET form_enabled = true WHERE code = 'TROPHIES'").update();
        }
    }

    @Test
    void savesRequestedAndNormalizedCountsWithSnapshotAndCompatibilityItems() {
        var created = create(true, 400, 600);
        assertThat(created.formVersion()).isEqualTo(2);
        assertThat(created.pricingStatus()).as("notebook orders are not quoted").isEqualTo("NOT_APPLICABLE");
        assertThat(created.totalAmount()).isZero();
        assertThat(created.orderData()).contains("items", "Long", "Jumbo Long", "196 printed pages");
        var detail = tx(() -> forms.detail(created.id()));
        var line = detailLines(detail).getFirst();
        assertThat(line.get("requestedPageCount")).isEqualTo(198);
        assertThat(line.get("pageCount")).isEqualTo(196);
        assertThat(line.get("unitPricePaise")).isNull();
        // Each customised ruling line is raised to the floor of 1000 instead of the order needing an
        // exact combined total, and the count the school asked for is preserved beside it.
        assertThat(line.get("requestedBookCount")).isEqualTo(400);
        assertThat(line.get("bookCount")).isEqualTo(1000);
        assertThat(String.valueOf(line.get("appliedRules"))).contains("FLOOR_VALUE");
        assertThat(detailLines(detail).get(1).get("bookCount")).isEqualTo(1000);
        upload(created.id(), "DESIGN", 1);
        assertThat(tx(() -> orders.placeOrder(created.id(), 7L)).status()).isEqualTo("ORDER_DETAILS");
    }

    @Test
    void aggregateDraftCanBeReopenedEditedAndPlacedWithSameId() {
        var created = create(true, 399, 600);
        tx(() -> { forms.updateDraft(created.id(), Map.of("version", 0, "orderData", data(true, 400, 600))); return null; });
        // Artwork is optional since 2026-09-25, so it is attached here to prove an upload survives
        // the edit rather than to unblock the placement.
        upload(created.id(), "DESIGN", 1);
        assertThat(tx(() -> orders.placeOrder(created.id(), 7L)).id()).isEqualTo(created.id());
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.catalog_orders").query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void trackerManagedOrderRefusesOldActions() {
        var created = create(false, 25, 30);
        var placed = tx(() -> orders.placeOrder(created.id(), 7L));
        assertThat(placed.status()).isEqualTo("ORDER_DETAILS");
        assertThat(placed.designStatus()).isEqualTo("NOT_REQUIRED");
        assertThat(placed.pricingStatus()).isEqualTo("NOT_APPLICABLE");
        assertThat(managed(created.id())).isTrue();
        assertThat(placed.trackerManaged()).as("the order payload the order screen reads").isTrue();
        superadmin();
        // Notebooks are priced through their quotation (CatalogOrderQuotationService), never by the old per-line quote.
        assertThatThrownBy(() -> tx(() -> { forms.quote(created.id(), quote(created.id(), 125, 90)); return null; }))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getReason()).isEqualTo("This order is priced through its quotation");
                });
        for (Supplier<?> oldAction : List.<Supplier<?>>of(
                () -> orders.approveBySuperadmin(created.id()),
                () -> orders.markDelivered(created.id(), 99L),
                () -> orders.markDesignApproved(created.id()),
                () -> orders.updateOrderStatus(created.id(), "APPROVED"),
                () -> orders.updateOrderStatus(created.id(), "DELIVERED"),
                () -> { forms.returnOrder(created.id(), "again"); return null; })) {
            assertThatThrownBy(() -> tx(oldAction)).isInstanceOfSatisfying(ResponseStatusException.class,
                    ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
        assertThat(tx(() -> orders.order(created.id()).orElseThrow()).status()).isEqualTo("ORDER_DETAILS");

        // Even in a state the approval queue lists, a tracker-managed order stays out of Order Approvals.
        jdbc.sql("UPDATE catalog.catalog_orders SET status = 'PROCESSING', superadmin_approval_status = 'PENDING' WHERE id = :id")
                .param("id", created.id()).update();
        assertThat(tx(() -> orders.pendingApprovalOrders(100))).extracting(CatalogReadRepository.PendingCatalogOrderRow::id)
                .doesNotContain(created.id());
    }

    @Test
    void legacyNotebookOrderKeepsOldFlow() {
        // Customised: design approval, the approval queue, the price (now its quotation), final approval and delivery, as before the tracker.
        var custom = create(true, 400, 600);
        upload(custom.id(), "DESIGN", 1);
        placeBeforeTheTracker(custom.id(), true);
        superadmin();
        assertThat(tx(() -> orders.markDesignApproved(custom.id())).status()).isEqualTo("DESIGN_APPROVED_PROCESSING");
        assertThat(tx(() -> orders.pendingApprovalOrders(100))).extracting(CatalogReadRepository.PendingCatalogOrderRow::id).contains(custom.id());
        priceThroughQuotation(custom.id());
        assertThat(tx(() -> orders.order(custom.id()).orElseThrow()).pricingStatus()).isEqualTo("QUOTED");
        assertThat(tx(() -> orders.approveBySuperadmin(custom.id())).status()).isEqualTo("APPROVED");
        upload(custom.id(), "PRE_DELIVERY_PHOTO", 3);
        assertThat(tx(() -> orders.markDelivered(custom.id(), 99L)).status()).isEqualTo("DELIVERED");
        assertThat(managed(custom.id())).isFalse();
        assertThat(tx(() -> orders.order(custom.id()).orElseThrow()).trackerManaged()).isFalse();

        // Not customised: straight into the approval queue, and the superadmin status aliases still work.
        school(1);
        var plain = create(false, 25, 30);
        placeBeforeTheTracker(plain.id(), false);
        superadmin();
        assertThat(tx(() -> orders.pendingApprovalOrders(100))).extracting(CatalogReadRepository.PendingCatalogOrderRow::id).contains(plain.id());
        priceThroughQuotation(plain.id());
        assertThat(tx(() -> orders.updateOrderStatus(plain.id(), "APPROVED")).status()).isEqualTo("APPROVED");
        assertThat(tx(() -> orders.updateOrderStatus(plain.id(), "DELIVERED")).status()).isEqualTo("DELIVERED");
        assertThat(managed(plain.id())).isFalse();
    }

    /**
     * Spec v4: the school is no longer asked for a pre-delivery photo, so V29 retires the notebook rule (deactivated, not
     * deleted). An order drafted before then carries the rule in its own form snapshot, and delivering it still needs the
     * photo (D1): the delivery check reads the snapshot, not the live rule.
     */
    @Test
    void theNotebookDeliveryPhotoRuleIsRetiredButAnOrderPlacedBeforeTheTrackerStillNeedsThePhoto() {
        java.util.function.Predicate<Map<String, Object>> deliveryPhoto = rule -> "REQUIRE_ASSET".equals(rule.get("ruleType"))
                && "PRE_DELIVERY_PHOTO".equals(asMap(rule.get("params")).get("assetKind"))
                && "BEFORE_DELIVERY".equals(asMap(rule.get("params")).get("stage"));
        assertThat(rulesOf(tx(() -> products.form("NOTEBOOKS", false)))).as("the NOTEBOOKS form definition").noneMatch(deliveryPhoto);
        var retired = rulesOf(tx(() -> products.form("NOTEBOOKS", true))).stream().filter(deliveryPhoto).toList();
        assertThat(retired).as("kept, inactive").singleElement().satisfies(rule -> assertThat(rule.get("active")).isEqualTo(false));
        var drafted = create(true, 400, 600);
        assertThat(rulesOf(tx(() -> forms.detail(drafted.id())).get("formDefinition"))).as("a new draft's snapshot").noneMatch(deliveryPhoto);

        // An order drafted before V29: its snapshot holds the rule as it was then, active.
        var legacy = create(true, 400, 600);
        Map<String, Object> asItWas = new LinkedHashMap<>(retired.getFirst());
        asItWas.put("active", true);
        jdbc.sql("UPDATE catalog.catalog_orders SET form_snapshot = jsonb_set(form_snapshot, '{rules}', (form_snapshot -> 'rules') || jsonb_build_array(CAST(:rule AS jsonb))) WHERE id = :id")
                .param("id", legacy.id()).param("rule", Json.write(asItWas)).update();
        upload(legacy.id(), "DESIGN", 1);
        placeBeforeTheTracker(legacy.id(), true);
        superadmin();
        tx(() -> orders.markDesignApproved(legacy.id()));
        priceThroughQuotation(legacy.id());
        assertThat(tx(() -> orders.approveBySuperadmin(legacy.id())).status()).isEqualTo("APPROVED");
        assertThatThrownBy(() -> tx(() -> orders.markDelivered(legacy.id(), 99L))).isInstanceOf(ProductFormValidationException.class)
                .hasMessage("Upload a pre-delivery photo before marking this order delivered");
        upload(legacy.id(), "PRE_DELIVERY_PHOTO", 3);
        assertThat(tx(() -> orders.markDelivered(legacy.id(), 99L)).status()).isEqualTo("DELIVERED");
    }

    /**
     * Every notebook draft goes onto the tracker when it is placed, and the tracker records delivery itself, so a draft takes
     * no pre-delivery photo either. An order placed before the tracker, and every other category, take it as before.
     */
    @Test
    void preDeliveryPhotoRefusedOnNotebookDrafts() {
        for (boolean custom : new boolean[]{true, false}) {
            var draft = create(custom, 400, 600);
            assertThatThrownBy(() -> upload(draft.id(), "PRE_DELIVERY_PHOTO", 1), "customised " + custom)
                    .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(refused.getReason()).isEqualTo("Orders on an order workflow record delivery in the workflow");
                    });
            assertThat(jdbc.sql("SELECT count(*) FROM catalog.catalog_order_assets WHERE order_id = :id").param("id", draft.id())
                    .query(Long.class).single()).isZero();
        }
        var legacy = create(true, 400, 600);
        placeBeforeTheTracker(legacy.id(), true);
        assertThat(upload(legacy.id(), "PRE_DELIVERY_PHOTO", 2)).containsEntry("assetKind", "PRE_DELIVERY_PHOTO");

        var trophyData = Map.of("orderSelections", Map.of(), "lines", List.of(
                Map.of("selections", Map.of("VARIANT", "T_WM001_B", "AWARD_TEXT", "Award winner", "STICKER_ONLY", "NO"), "bookCount", 3, "pageCount", 99)));
        var trophyDraft = tx(() -> orders.createOrder(Map.of("category", "TROPHIES", "orderData", trophyData)));
        assertThat(upload(trophyDraft.id(), "PRE_DELIVERY_PHOTO", 3)).containsEntry("assetKind", "PRE_DELIVERY_PHOTO");
    }

    /** A damaged file is refused with one plain message before anything is written: no attachment row and no stored object. */
    @Test
    void aDamagedFileIsRefusedAndNothingIsStored() throws Exception {
        var created = create(true, 400, 600);
        long filesBefore = storedFiles();
        var pageless = """
                %PDF-1.4
                1 0 obj << /Type /Catalog >> endobj
                trailer << /Root 1 0 R >>
                %%EOF
                """.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        var png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB), "png", png);
        var truncated = java.util.Arrays.copyOf(png.toByteArray(), png.size() / 2);
        var picture = com.custoking.ims.schoolcoreservice.infrastructure.TestImages.picture(128);
        var baseline = com.custoking.ims.schoolcoreservice.infrastructure.TestImages.jpeg(picture, false);
        var progressive = com.custoking.ims.schoolcoreservice.infrastructure.TestImages.jpeg(picture, true);
        for (var file : Map.of("design.pdf", pageless, "design.png", truncated,
                "baseline.jpg", java.util.Arrays.copyOf(baseline, baseline.length / 2),
                "progressive.jpg", java.util.Arrays.copyOf(progressive, progressive.length / 2)).entrySet()) {
            assertThatThrownBy(() -> tx(() -> forms.upload(created.id(), "DESIGN", file.getValue(), file.getKey())), file.getKey())
                    .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(refused.getReason()).isEqualTo("This file is damaged or is not a valid PDF or image.");
                    });
        }
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.catalog_order_assets WHERE order_id = :id").param("id", created.id())
                .query(Long.class).single()).isZero();
        assertThat(storedFiles()).isEqualTo(filesBefore);
    }

    private static long storedFiles() throws java.io.IOException {
        if (!java.nio.file.Files.exists(assets)) return 0;
        try (var files = java.nio.file.Files.walk(assets)) { return files.filter(java.nio.file.Files::isRegularFile).count(); }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rulesOf(Object definition) {
        return (List<Map<String, Object>>) asMap(definition).get("rules");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> ? (Map<String, Object>) value : Json.readMap(String.valueOf(value));
    }

    @Test
    void aDraftSavedBeforeTheTrackerIsPlacedOntoTheTracker() {
        var created = create(true, 400, 600);
        // What draft creation stored before the tracker: a quote pending and a design to approve.
        jdbc.sql("UPDATE catalog.catalog_orders SET pricing_status = 'PENDING_PRICING', design_status = 'PENDING' WHERE id = :id")
                .param("id", created.id()).update();
        var placed = tx(() -> orders.placeOrder(created.id(), 7L));
        assertThat(placed.status()).isEqualTo("ORDER_DETAILS");
        assertThat(placed.pricingStatus()).isEqualTo("NOT_APPLICABLE");
        assertThat(placed.designStatus()).isEqualTo("NOT_REQUIRED");
        assertThat(managed(created.id())).isTrue();
    }

    @Test
    void replacingTheSampleDesignAfterPlacementNeverMovesANotebookOrderBackIntoApproval() {
        var created = create(true, 400, 600);
        var design = upload(created.id(), "DESIGN", 1);
        assertThat(upload(created.id(), "DESIGN", 1).get("id")).as("the same file is not stored twice").isEqualTo(design.get("id"));
        tx(() -> orders.placeOrder(created.id(), 7L));
        // Intake edits now reserve workflow authority without holding a SQL transaction.
        TenantContext.set(new TenantContext(8L,"operator@example.test","OPERATIONS",null,null,Set.of(1L),Set.of("order:update","order:read")));
        var editor=new CatalogOrderFormService(jdbc,products,new ProductFormRuleEngine(),new CatalogOrderAssetStorage("","local",assets.toString()),new OutboxWriter(jdbc,new ObjectMapper(),"tenant_school"),null);
        editor.configureTransactions(transaction.getTransactionManager());
        editor.configureTracker(new com.custoking.ims.schoolcoreservice.infrastructure.TrackerGateway() {
            public void create(NewTracker ignored){}
            public ImageAccess imageAccess(String order,long user,String role){throw new AssertionError("A permission read cannot authorize the commit");}
            public ImageAccess reserveDesignWrite(String order,java.util.UUID request,long user,String role,java.util.UUID revision){return new ImageAccess(true,null);}
            public void finishDesignWrite(String order,java.util.UUID request,String state,long generation){}
        },null);
        byte[] replacementBytes;
        try{var picture=new BufferedImage(2,2,BufferedImage.TYPE_INT_RGB);picture.setRGB(0,0,2);var output=new ByteArrayOutputStream();ImageIO.write(picture,"png",output);replacementBytes=output.toByteArray();}
        catch(java.io.IOException failure){throw new AssertionError(failure);}
        var replacement = editor.upload(created.id(),"DESIGN",replacementBytes,"design.png");
        assertThat(replacement.get("id")).isNotEqualTo(design.get("id"));
        assertThat(tx(() -> forms.assetHistory(created.id()))).hasSize(2);
        assertThat(tx(() -> forms.content(created.id(), ((Number) design.get("id")).longValue())).bytes()).isNotEmpty();
        assertThat(tx(() -> orders.order(created.id()).orElseThrow()).status()).isEqualTo("ORDER_DETAILS");
        assertThat(tx(() -> forms.detail(created.id())).get("approvedDesignAssetId")).isNull();
        assertThat(tx(() -> orders.order(created.id()).orElseThrow()).designStatus()).isEqualTo("NOT_REQUIRED");
    }

    @Test
    void rejectsBypassPayloadsAndStatusAliases() {
        Map<String, Object> request = new LinkedHashMap<>(Map.of("category", "NOTEBOOKS", "schoolId", 1, "orderData", data(true, 400, 600)));
        request.put("status", "APPROVED");
        assertThatThrownBy(() -> tx(() -> orders.createOrder(request))).isInstanceOf(ResponseStatusException.class);
        request.put("category", "  nOtEbOoKs  ");
        assertThatThrownBy(() -> tx(() -> orders.createOrder(request))).isInstanceOf(ResponseStatusException.class);
        request.put("category", "NOTEBOOKS");
        request.put("status", "DRAFT");
        request.put("totalAmount", 0);
        assertThatThrownBy(() -> tx(() -> orders.createOrder(request))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> tx(() -> orders.createOrder(Map.of("category", "NOTEBOOKS", "schoolId", 1, "orderData", Map.of("notebookRows", List.of())))))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Refresh");
        var created = create(true, 400, 600);
        assertThatThrownBy(() -> tx(() -> orders.updateOrderStatus(created.id(), "PROCESSING"))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> tx(() -> orders.updateOrderStatus(created.id(), "APPROVED"))).isInstanceOf(ResponseStatusException.class);
        // A notebook order is placed with the place action only; the old DESIGN_APPROVAL alias no longer places it.
        assertThatThrownBy(() -> tx(() -> orders.updateOrderStatus(created.id(), "DESIGN_APPROVAL")))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("place action");
        assertThat(tx(() -> orders.order(created.id()).orElseThrow()).status()).isEqualTo("DRAFT");
        assertThatThrownBy(() -> tx(() -> orders.updateOrderStatus(created.id(), "FULFILLED"))).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void quoteCoverageAndVersionConflictsRollBackPricesAndTotals() {
        // Notebooks are no longer quoted, so the quote rules are exercised on a category that still is.
        var data = Map.of("orderSelections", Map.of(), "lines", List.of(
                Map.of("selections", Map.of("VARIANT", "T_WM001_B", "AWARD_TEXT", "Award winner", "STICKER_ONLY", "NO"), "bookCount", 1, "pageCount", 1)));
        var created = tx(() -> orders.createOrder(Map.of("category", "TROPHIES", "orderData", data)));
        tx(() -> orders.placeOrder(created.id(), 7L));
        superadmin();
        Map<String, Object> old = quote(created.id(), 100, 0);
        tx(() -> { forms.quote(created.id(), old); return null; });
        assertThatThrownBy(() -> tx(() -> { forms.quote(created.id(), old); return null; }))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
        var invalid = new LinkedHashMap<>(quote(created.id(), 200, 0));
        invalid.put("lines", List.of());
        assertThatThrownBy(() -> tx(() -> { forms.quote(created.id(), invalid); return null; })).isInstanceOf(ResponseStatusException.class);
        assertThat(tx(() -> orders.order(created.id()).orElseThrow()).totalAmount()).isEqualTo(100);
        assertThatThrownBy(() -> tx(() -> { forms.updateDraft(created.id(), Map.of("version", 0, "orderData", data)); return null; }))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void checksTenantForDetailsAssetsAndOperatorCreates() {
        var created = create(true, 400, 600);
        var asset = upload(created.id(), "DESIGN", 1);
        school(2);
        assertThatThrownBy(() -> tx(() -> forms.detail(created.id()))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> tx(() -> forms.content(created.id(), ((Number) asset.get("id")).longValue()))).isInstanceOf(ResponseStatusException.class);
        TenantContext.set(new TenantContext(8L, "operator@example.test", "OPERATIONS", null, null, Set.of(1L), Set.of("order:create", "order:read", "order:update")));
        assertThat(tx(() -> forms.detail(created.id()))).containsEntry("formVersion", 2);
        assertThat(create(false, 5, 5).schoolId()).isEqualTo(1);
        assertThatThrownBy(() -> tx(() -> orders.createOrder(Map.of("schoolId", 2, "category", "NOTEBOOKS", "orderData", data(false, 1, 1)))))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("403");
    }

    @Test
    void rollbackFlagKeepsVersionTwoWorkflowAndLegacyCreation() {
        var created = create(false, 2, 3);
        var outbox = new OutboxWriter(jdbc, new ObjectMapper(), "tenant_school");
        var disabledProducts = new ProductCatalogRepository(jdbc, new ObjectMapper(), outbox, false);
        var disabledForms = new CatalogOrderFormService(jdbc, disabledProducts, new ProductFormRuleEngine(),
                new CatalogOrderAssetStorage("", "local", assets.toString()), outbox, null);
        var rollbackOrders = new CatalogReadRepository(jdbc, outbox);
        rollbackOrders.configureProductForms(disabledForms, disabledProducts);
        assertThat(tx(() -> rollbackOrders.placeOrder(created.id(), 7L)).designStatus()).isEqualTo("NOT_REQUIRED");
        var legacy = tx(() -> rollbackOrders.createOrder(Map.of("schoolId", 1, "category", "NOTEBOOKS", "totalAmount", 900)));
        assertThat(legacy.formVersion()).isEqualTo(1);
        assertThat(tx(() -> rollbackOrders.placeOrder(legacy.id(), 7L)).status()).isEqualTo("DESIGN_APPROVAL");
    }

    @Test
    void acceptsJsonStringTransportButRequiresUpdateForDraftAndAssetChanges() {
        var created = tx(() -> orders.createOrder(Map.of("schoolId", 1, "category", " nOtEbOoKs ",
                "orderData", Json.write(data(true, 400, 600)))));
        assertThat(created.formVersion()).isEqualTo(2);
        assertThat(created.category()).isEqualTo("NOTEBOOKS");
        TenantContext.set(new TenantContext(7L, "school@example.test", "ADMIN", 1L, null, Set.of(), Set.of("order:create", "order:read")));
        assertThatThrownBy(() -> tx(() -> { forms.updateDraft(created.id(), Map.of("version", 0, "orderData", data(true, 400, 600))); return null; }))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("403");
        assertThatThrownBy(() -> upload(created.id(), "DESIGN", 1)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("403");
    }

    @Test
    void runtimeOperatorCanOrderForEnabledAssignedSchoolWithoutReferenceWriteAccess() throws Exception {
        var runtimeDataSource = new TenantAwareDataSource(new DriverManagerDataSource(pg.getJdbcUrl(), "app_rt", "app_rt"));
        var runtimeJdbc = JdbcClient.create(runtimeDataSource);
        var manager = new DataSourceTransactionManager(runtimeDataSource);
        var runtimeOutbox = new OutboxWriter(runtimeJdbc, new ObjectMapper(), "tenant_school");
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(TransactionalTestConfiguration.class);
            context.registerBean("transactionManager", org.springframework.transaction.PlatformTransactionManager.class, () -> manager);
            context.registerBean(ModuleEntitlementReadRepository.class, () -> new ModuleEntitlementReadRepository(runtimeJdbc));
            context.registerBean(ModuleEntitlementGuard.class, () -> new ModuleEntitlementGuard(context.getBean(ModuleEntitlementReadRepository.class)));
            context.registerBean(ProductCatalogRepository.class, () -> new ProductCatalogRepository(runtimeJdbc, new ObjectMapper(), runtimeOutbox, true));
            context.registerBean(CatalogOrderFormService.class, () -> new CatalogOrderFormService(runtimeJdbc,
                    context.getBean(ProductCatalogRepository.class), new ProductFormRuleEngine(),
                    new CatalogOrderAssetStorage("", "local", assets.toString()), runtimeOutbox, context.getBean(ModuleEntitlementGuard.class)));
            context.registerBean(CatalogReadRepository.class, () -> new CatalogReadRepository(runtimeJdbc, runtimeOutbox));
            context.refresh();
            var actualGuard = context.getBean(ModuleEntitlementGuard.class);
            var actualOrders = context.getBean(CatalogReadRepository.class);
            var actualForms = context.getBean(CatalogOrderFormService.class);
            TenantContext.set(new TenantContext(8L, "operator@example.test", "OPERATIONS", null, null,
                    Set.of(1L, 3L), Set.of("order:create", "order:read", "order:update", "order:fulfill")));

            // This is the controller's pre-transaction module check against the real runtime role.
            actualGuard.requireModuleEnabled(1L, "ORDERS");
            assertThatThrownBy(() -> actualGuard.requireModuleEnabled(2L, "ORDERS")).isInstanceOf(ResponseStatusException.class);
            assertThatThrownBy(() -> actualGuard.requireModuleEnabled(3L, "ORDERS")).isInstanceOf(ResponseStatusException.class);
            var created = actualOrders.createOrder(Map.of("schoolId", 1, "category", "NOTEBOOKS", "orderData", data(true, 400, 600)));
            assertThat(created.schoolName()).isEqualTo("School A");
            assertThat(actualForms.detail(created.id())).containsEntry("formVersion", 2);
            var output = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", output);
            var asset = actualForms.upload(created.id(), "DESIGN", output.toByteArray(), "design.png");
            assertThat(actualForms.content(created.id(), ((Number) asset.get("id")).longValue()).bytes()).isEqualTo(output.toByteArray());
            assertThat(actualOrders.placeOrder(created.id(), 8L).status()).isEqualTo("ORDER_DETAILS");
            var trophyData = Map.of("orderSelections", Map.of(), "lines", List.of(
                    Map.of("selections", Map.of("VARIANT", "T_A_3_B", "AWARD_TEXT", "Award winner", "STICKER_ONLY", "NO"), "bookCount", 10, "pageCount", 1)));
            var trophyOrder = actualOrders.createOrder(Map.of("schoolId", 1, "category", "TROPHIES", "orderData", trophyData));
            assertThat(trophyOrder.category()).isEqualTo("TROPHIES");
            assertThat(actualForms.detail(trophyOrder.id())).containsEntry("formVersion", 2);
            assertThatThrownBy(() -> actualOrders.createOrder(Map.of("schoolId", 2, "category", "NOTEBOOKS", "orderData", data(false, 1, 1))))
                    .isInstanceOf(ResponseStatusException.class);
            assertThatThrownBy(() -> actualOrders.createOrder(Map.of("schoolId", 3, "category", "NOTEBOOKS", "orderData", data(false, 1, 1))))
                    .isInstanceOf(ResponseStatusException.class);
            new TransactionTemplate(manager).execute(status -> {
                runtimeJdbc.sql("SELECT set_config('app.operator_schools', '1', true)").query(String.class).single();
                assertThat(runtimeJdbc.sql("UPDATE tenant_school.schools SET name = name WHERE id = 1").update()).isZero();
                assertThat(runtimeJdbc.sql("UPDATE tenant_school.school_module_entitlements SET enabled = false WHERE school_id = 1").update()).isZero();
                return null;
            });
            assertThat(runtimeJdbc.sql("SELECT current_setting('app.operator_schools',true)").query(String.class).single()).isEmpty();
            school(2);
            assertThatThrownBy(() -> actualForms.detail(trophyOrder.id())).isInstanceOf(ResponseStatusException.class);
            school(1);
            assertThat(actualForms.detail(trophyOrder.id())).containsEntry("formVersion", 2);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement(proxyTargetClass = true)
    static class TransactionalTestConfiguration {}

    private CatalogReadRepository.CatalogOrderRow create(boolean custom, int first, int second) {
        return tx(() -> orders.createOrder(Map.of("schoolId", 1, "category", "NOTEBOOKS", "orderData", data(custom, first, second))));
    }

    private static Map<String, Object> data(boolean custom, int first, int second) {
        return Map.of("orderSelections", Map.of("CUSTOMIZATION", custom ? "CUSTOMIZED" : "NON_CUSTOMIZED"),
                "lines", List.of(Map.of("selections", Map.of("SIZE", "LONG", "RULING", "SINGLE_RULE"), "bookCount", first, "pageCount", 198),
                        Map.of("selections", Map.of("SIZE", "JUMBO_LONG", "RULING", "FOUR_RULE"), "bookCount", second, "pageCount", 100)));
    }

    /** A notebook order is priced through its quotation: staff save one and accept it on the school's behalf. */
    private static void priceThroughQuotation(String id) {
        TenantContext previous = TenantContext.get();
        TenantContext.set(new TenantContext(98L, "operator-admin@example.test", "OPERATOR_SUPERADMIN", null, null,
                Set.of(), com.custoking.ims.schoolcoreservice.security.OperatorAdminTestPermissions.ALL));
        try {
            tx(() -> { quotations.save(id, Map.of("buyerName", "School A", "gstMode", "NONE", "gstRate", 0,
                    "lines", List.of(Map.of("description", "Notebooks", "quantity", 1, "ratePaise", 12_000)))); return null; });
        } finally {
            TenantContext.set(previous);
        }
        tx(() -> { quotations.accept(id, 1L, null); return null; });
    }

    private Map<String, Object> quote(String id, int unit, int gst) {
        var detail = tx(() -> forms.detail(id));
        return Map.of("version", detail.get("version"), "gstPaise", gst,
                "lines", detailLines(detail).stream().map(line -> Map.of("id", line.get("id"), "unitPricePaise", unit)).toList());
    }

    @Test
    void flexLinesHaveStableArtworkIdentitiesAcrossDraftSaves() {
        var firstKey = java.util.UUID.randomUUID().toString();
        var secondKey = java.util.UUID.randomUUID().toString();
        var input = Map.of("orderSelections", Map.of(), "lines", List.of(
                Map.of("lineKey", firstKey, "selections", Map.of("FLEX_TYPE", "STAR", "LENGTH_FT", "32", "BREADTH_FT", "22"), "bookCount", 321, "pageCount", 1),
                Map.of("lineKey", secondKey, "selections", Map.of("FLEX_TYPE", "STAR", "LENGTH_FT", "3", "BREADTH_FT", "2"), "bookCount", 11, "pageCount", 1)));
        String id = tx(() -> forms.create(Map.of("category", "FLEX", "orderData", input)));
        var detail = tx(() -> forms.detail(id));
        assertThat(detailLines(detail)).extracting(line -> line.get("lineKey")).containsExactly(firstKey, secondKey);
        tx(() -> { forms.updateDraft(id, Map.of("version", detail.get("version"), "orderData", input)); return null; });
        assertThat(detailLines(tx(() -> forms.detail(id)))).extracting(line -> line.get("lineKey")).containsExactly(firstKey, secondKey);
    }

    @Test void flexLineArtworkDeduplicatesAndReplacesOnlyItsOwnLine() {
        String id=flexDraft();var lines=detailLines(tx(()->forms.detail(id)));
        String first=String.valueOf(lines.get(0).get("lineKey")),second=String.valueOf(lines.get(1).get("lineKey"));
        var a=uploadLine(id,first,1);var b=uploadLine(id,second,1);
        assertThat(a.get("id")).isNotEqualTo(b.get("id")); // Even identical bytes may belong to different lines.
        assertThat(uploadLine(id,first,1).get("id")).isEqualTo(a.get("id"));
        var replacement=uploadLine(id,first,2);
        assertThat(tx(()->forms.assets(id))).extracting(asset->asset.get("id")).containsExactly(b.get("id"),replacement.get("id"));
        upload(id,"DESIGN",3); // Shared artwork cannot replace either line.
        assertThat(tx(()->forms.assets(id))).hasSize(3);
        assertThatThrownBy(()->uploadLine(id,java.util.UUID.randomUUID().toString(),4)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("existing Sub Item");
        school(2);
        assertThatThrownBy(()->uploadLine(id,first,5)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void removingOneDraftLineRetiresOnlyItsDesignAndRenumbersTheSurvivor() {
        String id=flexDraft();var lines=detailLines(tx(()->forms.detail(id)));
        String first=String.valueOf(lines.get(0).get("lineKey")),second=String.valueOf(lines.get(1).get("lineKey"));
        uploadLine(id,first,1);var retained=uploadLine(id,second,2);var detail=tx(()->forms.detail(id));
        tx(()->{forms.updateDraft(id,Map.of("version",detail.get("version"),"orderData",Map.of("orderSelections",Map.of(),"lines",List.of(
                Map.of("lineKey",second,"selections",Map.of("FLEX_TYPE","STAR","LENGTH_FT","3","BREADTH_FT","2"),"bookCount",11,"pageCount",1)))));return null;});
        var current=tx(()->forms.assets(id));assertThat(current).hasSize(1);assertThat(current.getFirst()).containsEntry("id",retained.get("id")).containsEntry("lineNo",1).containsEntry("lineKey",second);
    }

    @Test void oldDraftClientsAndOldDatabaseWritersCannotDestroyLineArtwork() {
        String id=flexDraft();var lines=detailLines(tx(()->forms.detail(id)));
        uploadLine(id,String.valueOf(lines.getFirst().get("lineKey")),1);var detail=tx(()->forms.detail(id));
        assertThatThrownBy(()->tx(()->{forms.updateDraft(id,Map.of("version",detail.get("version"),"orderData",Map.of("orderSelections",Map.of(),"lines",List.of(
                Map.of("selections",Map.of("FLEX_TYPE","STAR","LENGTH_FT","3","BREADTH_FT","2"),"bookCount",11,"pageCount",1)))));return null;}))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
        assertThatThrownBy(()->tx(()->jdbc.sql("UPDATE catalog.catalog_order_assets SET superseded_at=now() WHERE order_id=:id").param("id",id).update()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class).hasMessageContaining("revision protocol");
        assertThatThrownBy(()->tx(()->jdbc.sql("DELETE FROM catalog.catalog_order_lines WHERE order_id=:id").param("id",id).update()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class).hasMessageContaining("line artwork protocol");
        assertThat(tx(()->forms.assets(id))).hasSize(1);
    }
    @Test void initialLineArtworkCannotChangeAfterIntake() {
        String id=flexDraft();String key=String.valueOf(detailLines(tx(()->forms.detail(id))).getFirst().get("lineKey"));
        var existing=uploadLine(id,key,1);
        tx(()->jdbc.sql("UPDATE catalog.catalog_orders SET status='PRODUCTION' WHERE id=:id").param("id",id).update());
        assertThatThrownBy(()->uploadLine(id,key,1)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
        assertThatThrownBy(()->forms.removeAsset(id,((Number)existing.get("id")).longValue())).isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
        assertThat(tx(()->forms.assets(id))).hasSize(1);
    }

    private String flexDraft() {
        return tx(()->forms.create(Map.of("category","FLEX","orderData",Map.of("orderSelections",Map.of(),"lines",List.of(
                Map.of("selections",Map.of("FLEX_TYPE","STAR","LENGTH_FT","32","BREADTH_FT","22"),"bookCount",321,"pageCount",1),
                Map.of("selections",Map.of("FLEX_TYPE","STAR","LENGTH_FT","3","BREADTH_FT","2"),"bookCount",11,"pageCount",1))))));
    }
    @Test void exportsUseTheSameOrderScopeAndIncludeActualSavedDimensions() throws Exception {
        String id=flexDraft();
        var persisted=detailLines(tx(()->forms.detail(id)));
        uploadLine(id,String.valueOf(persisted.get(0).get("lineKey")),1);
        uploadLine(id,String.valueOf(persisted.get(1).get("lineKey")),2);
        tx(()->jdbc.sql("UPDATE catalog.catalog_orders SET attributes='{\"trackerManaged\":true}'::jsonb,status='ORDER_DETAILS' WHERE id=:id").param("id",id).update());
        var reads=new java.util.concurrent.atomic.AtomicInteger();
        var checkedStorage=new CatalogOrderAssetStorage("","local",assets.toString()) {
            @Override public byte[] read(String key) {
                assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                reads.incrementAndGet();return super.read(key);
            }
        };
        var exporter=new CatalogOrderFormService(jdbc,products,new ProductFormRuleEngine(),checkedStorage,
            new OutboxWriter(jdbc,new ObjectMapper(),"tenant_school"),null);
        exporter.configureTransactions(transaction.getTransactionManager());
        TenantContext.set(new TenantContext(9L,"ops@example.test","OPERATIONS",null,null,Set.of(2L),Set.of("order:read")));
        assertThatThrownBy(()->exporter.exportDetails(id,"pdf","https://portal.example.test")).isInstanceOf(ResponseStatusException.class);
        assertThat(reads.get()).isZero();
        TenantContext.set(new TenantContext(9L,"ops@example.test","OPERATIONS",null,null,Set.of(1L),Set.of("order:read")));
        var file=exporter.exportDetails(id,"pdf","https://portal.example.test");
        assertThat(reads.get()).isEqualTo(2);
        try(var reader=new com.lowagie.text.pdf.PdfReader(file.bytes())) {
            var text=new StringBuilder();for(int page=1;page<=reader.getNumberOfPages();page++)text.append(new com.lowagie.text.pdf.parser.PdfTextExtractor(reader).getTextFromPage(page));
            assertThat(text.toString()).contains("32","22","321","11");
            int images=0;for(int index=1;index<reader.getXrefSize();index++)
                if(reader.getPdfObject(index)instanceof com.lowagie.text.pdf.PdfDictionary object&&com.lowagie.text.pdf.PdfName.IMAGE.equals(object.getAsName(com.lowagie.text.pdf.PdfName.SUBTYPE)))images++;
            assertThat(images).isEqualTo(2);
        }
        assertThatThrownBy(()->exporter.exportDetails(id,"xlsx","https://portal.example.test")).isInstanceOf(ResponseStatusException.class).hasMessageContaining("Only PDF");
    }
    private Map<String,Object> uploadLine(String id,String key,int color) {
        try {
            var image=new BufferedImage(2,2,BufferedImage.TYPE_INT_RGB);image.setRGB(0,0,color);var output=new ByteArrayOutputStream();ImageIO.write(image,"png",output);
            return tx(()->forms.upload(id,"DESIGN",output.toByteArray(),"line-design.png",null,java.util.UUID.fromString(key)));
        } catch(java.io.IOException error) {throw new AssertionError(error);}
    }

    // Every prototype offers an optional upload, and bill books and fliers additionally take several
    // print reference images plus a note. Only the notebook design existed before.
    @Test
    void printReferencesAcceptSeveralImagesWhereADesignKeepsOnlyTheCurrentOne() {
        var created = create(true, 400, 600);
        var first = upload(created.id(), "PRINT_REFERENCE", 1);
        var second = upload(created.id(), "PRINT_REFERENCE", 2);
        assertThat(second.get("id")).isNotEqualTo(first.get("id"));
        // Both stay current: a reference set is a set, not a replacement.
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.catalog_order_assets WHERE order_id = :id AND asset_kind = 'PRINT_REFERENCE' AND superseded_at IS NULL")
                .param("id", created.id()).query(Long.class).single()).isEqualTo(2L);
        // A design still supersedes, so there is exactly one current design.
        upload(created.id(), "DESIGN", 3);
        upload(created.id(), "DESIGN", 4);
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.catalog_order_assets WHERE order_id = :id AND asset_kind = 'DESIGN' AND superseded_at IS NULL")
                .param("id", created.id()).query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    void optionalUploadsAreOfferedForEveryCategoryAndNeverBlockPlacement() {
        // The stored offers are what each prototype asked for; the default artwork upload is derived, never seeded.
        var offers = jdbc.sql("SELECT category_code, params ->> 'assetKind' AS kind FROM catalog.product_form_rules WHERE rule_type = 'OFFER_ASSET' ORDER BY category_code, kind")
                .query((rs, n) -> rs.getString("category_code") + ":" + rs.getString("kind")).list();
        assertThat(offers).containsExactlyInAnyOrder(
                "BELTS:DESIGN", "BILLBOOKS:DESIGN", "BILLBOOKS:PRINT_REFERENCE",
                "FLEX:DESIGN", "FLIERS:DESIGN", "FLIERS:PRINT_REFERENCE", "NOTEBOOKS:DESIGN",
                "TIES:DESIGN", "CERTIFICATES:DESIGN", "CERTIFICATES:PRINT_REFERENCE",
                "REPORT_CARDS:DESIGN");
        // Every orderable category's form offers artwork: its own rule where it has one, otherwise the default.
        var orderable = products.categories(false).stream().filter(category -> Boolean.TRUE.equals(category.get("formEnabled")))
                .map(category -> String.valueOf(category.get("code"))).toList();
        assertThat(orderable).contains("TROPHIES", "BROCHURES", "FLUTE_BOARDS", "STANDEES", "NOTEBOOKS", "FLEX");
        for (String code : orderable) {
            assertThat(designOffers(products.form(code, false))).as(code).hasSize(1);
        }
        // The flex PDF is 10 MB in the prototype where the images are 5 MB.
        assertThat(jdbc.sql("SELECT params ->> 'maxBytes' FROM catalog.product_form_rules WHERE rule_type = 'OFFER_ASSET' AND category_code = 'FLEX'")
                .query(String.class).single()).isEqualTo("10485760");
        // A non-customised order places with no attachment at all, as it did before.
        var created = create(false, 25, 30);
        assertThat(tx(() -> orders.placeOrder(created.id(), 7L)).status()).isNotNull();
    }

    /**
     * The default optional artwork upload (2026-11-12), for the categories that state no artwork rule of their own. The form
     * a client receives and the server's upload check both read it, and a category created later gets it without a
     * migration.
     */
    @Test
    void categoriesWithoutTheirOwnArtworkRuleOfferTheDefaultUploadOnTheFormAndOnTheServer() throws Exception {
        for (String code : List.of("TROPHIES", "BROCHURES", "FLUTE_BOARDS", "STANDEES")) {
            var offer = designOffers(products.form(code, false)).getFirst();
            assertThat(offer).as(code).doesNotContainKey("id")
                    .containsEntry("message", "Sample design (optional)").containsEntry("matchOptions", Map.of());
            assertThat(asMap(offer.get("params"))).as(code).containsEntry("label", "Sample design (optional)")
                    .containsEntry("accept", "image/png,image/jpeg,image/webp,application/pdf").containsEntry("maxBytes", 5242880);
        }
        // The builder edits stored rules, and the default is not one; a category with its own offer shows that one only.
        assertThat(designOffers(products.form("TROPHIES", true))).isEmpty();
        assertThat(designOffers(products.form("FLEX", false)).getFirst()).containsKey("id");

        tx(() -> {
            jdbc.sql("INSERT INTO catalog.product_categories (code, label, emoji, description, order_type, form_enabled, sort_order) VALUES ('TEST_PRINTS', 'Test prints', '', '', 'One-time', true, 99)").update();
            assertThat(designOffers(products.form("TEST_PRINTS", false))).as("a category created later").hasSize(1);
            return null;
        });
        jdbc.sql("DELETE FROM catalog.product_categories WHERE code = 'TEST_PRINTS'").update();

        // The order's form snapshot carries the offer, the server takes a design for it, and enforces its 5 MB cap.
        var created = trophyOrder();
        assertThat(designOffers(tx(() -> forms.detail(created.id())).get("formDefinition"))).hasSize(1);
        assertThat(upload(created.id(), "DESIGN", 5).get("assetKind")).isEqualTo("DESIGN");
        assertThatThrownBy(() -> tx(() -> forms.upload(created.id(), "DESIGN", oversizedPng(), "large.png")))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused ->
                        assertThat(refused.getReason()).isEqualTo("Upload a nonempty file of 5 MB or smaller"));
    }

    @Test
    void aCategorysOwnArtworkRuleReplacesTheDefaultAndAnInactiveOneSwitchesTheUploadOff() throws Exception {
        var created = trophyOrder();
        long ruleId = jdbc.sql("""
                INSERT INTO catalog.product_form_rules (category_code, rule_type, target_field, match_options, params, priority, message)
                VALUES ('TROPHIES', 'OFFER_ASSET', NULL, '{}'::jsonb,
                        '{"assetKind":"DESIGN","label":"Trophy artwork","accept":"application/pdf","maxBytes":10485760}'::jsonb, 40, 'Trophy artwork')
                RETURNING id
                """).query(Long.class).single();
        try {
            var offers = designOffers(products.form("TROPHIES", false));
            assertThat(offers).hasSize(1);
            assertThat(asMap(offers.getFirst().get("params"))).containsEntry("label", "Trophy artwork").containsEntry("maxBytes", 10485760);
            // The category's own 10 MB cap applies, so a 6 MB file passes the size check and is refused only as a damaged image.
            assertThatThrownBy(() -> tx(() -> forms.upload(created.id(), "DESIGN", oversizedPng(), "large.png")))
                    .isInstanceOfSatisfying(ResponseStatusException.class, refused ->
                            assertThat(refused.getReason()).isEqualTo("This file is damaged or is not a valid PDF or image."));

            jdbc.sql("UPDATE catalog.product_form_rules SET active = false WHERE id = :id").param("id", ruleId).update();
            assertThat(designOffers(products.form("TROPHIES", false))).as("an inactive own rule switches the upload off").isEmpty();
            assertThatThrownBy(() -> upload(created.id(), "DESIGN", 6))
                    .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(refused.getReason()).isEqualTo("This product does not take an artwork upload");
                    });
            assertThat(jdbc.sql("SELECT count(*) FROM catalog.catalog_order_assets WHERE order_id = :id").param("id", created.id())
                    .query(Long.class).single()).isZero();
        } finally {
            jdbc.sql("DELETE FROM catalog.product_form_rules WHERE id = :id").param("id", ruleId).update();
        }
    }

    private static List<Map<String, Object>> designOffers(Object definition) {
        return rulesOf(definition).stream().filter(rule -> "OFFER_ASSET".equals(rule.get("ruleType"))
                && "DESIGN".equals(asMap(rule.get("params")).get("assetKind"))).toList();
    }

    private static CatalogReadRepository.CatalogOrderRow trophyOrder() {
        var data = Map.of("orderSelections", Map.of(), "lines", List.of(
                Map.of("selections", Map.of("VARIANT", "T_WM001_A", "AWARD_TEXT", "Award winner", "STICKER_ONLY", "NO"), "bookCount", 1, "pageCount", 1)));
        return tx(() -> orders.createOrder(Map.of("category", "TROPHIES", "orderData", data)));
    }

    /** 6 MB that starts like a PNG: over the default 5 MB cap, and not a decodable image. */
    private static byte[] oversizedPng() {
        byte[] bytes = new byte[6 * 1024 * 1024];
        System.arraycopy(new byte[]{(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10}, 0, bytes, 0, 8);
        return bytes;
    }

    private Map<String, Object> upload(String id, String kind, int color) {
        try {
            BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
            image.setRGB(0, 0, color);
            var output = new ByteArrayOutputStream();
            ImageIO.write(image, "png", output);
            return tx(() -> forms.upload(id, kind, output.toByteArray(), "artwork.png"));
        } catch (java.io.IOException ex) { throw new AssertionError(ex); }
    }

    /** Puts a draft where placement left notebook orders before the tracker existed: on the approval flow, no tracker attributes. */
    private static void placeBeforeTheTracker(String id, boolean custom) {
        // Historical import fixture: explicitly use the current placement protocol, then preserve the old flow facts.
        tx(()->{new CatalogWorkflowPlacementProtocol(jdbc).placementTime("NOTEBOOK_ORDER_TRACKER","NOTEBOOKS",custom);
        jdbc.sql("""
                UPDATE catalog.catalog_orders SET status = :status, design_status = :design, superadmin_approval_status = :approval,
                    pricing_status = 'PENDING_PRICING', placed_at = now(), placed_by = 7, attributes = '{}'::jsonb WHERE id = :id
                """).param("id", id).param("status", custom ? "DESIGN_APPROVAL" : "PROCESSING")
                .param("design", custom ? "PENDING" : "NOT_REQUIRED").param("approval", custom ? "NOT_SUBMITTED" : "PENDING").update();return null;});
    }

    private static boolean managed(String id) {
        return Boolean.TRUE.equals(jdbc.sql("SELECT (attributes ->> 'trackerManaged')::boolean FROM catalog.catalog_orders WHERE id = :id")
                .param("id", id).query(Boolean.class).optional().orElse(false));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> detailLines(Map<String, Object> detail) { return (List<Map<String, Object>>) detail.get("lines"); }
    private static <T> T tx(Supplier<T> operation) { return transaction.execute(status -> operation.get()); }
    private static void school(long id) { TenantContext.set(new TenantContext(7L, "school@example.test", "ADMIN", id, null, Set.of(), Set.of("order:create", "order:read", "order:update"))); }
    private static void superadmin() { TenantContext.set(new TenantContext(99L, "superadmin@example.test", "SUPERADMIN", null, null, java.util.Set.of(), com.custoking.ims.schoolcoreservice.security.SuperadminOrderTestPermissions.ALL)); }
}
