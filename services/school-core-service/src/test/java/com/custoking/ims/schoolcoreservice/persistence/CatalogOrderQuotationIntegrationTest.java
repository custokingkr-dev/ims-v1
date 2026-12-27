package com.custoking.ims.schoolcoreservice.persistence;

import com.custoking.ims.schoolcoreservice.catalog.domain.ProductFormRuleEngine;
import com.custoking.ims.schoolcoreservice.infrastructure.CatalogOrderAssetStorage;
import com.custoking.ims.schoolcoreservice.outbox.OutboxWriter;
import com.custoking.ims.schoolcoreservice.security.OperatorAdminTestPermissions;
import com.custoking.ims.schoolcoreservice.security.SuperadminOrderTestPermissions;
import com.custoking.ims.schoolcoreservice.security.TenantContext;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The order quotation (quotation and billing PR 1, task 3) against real PostgreSQL: the one-time prefill, server-side
 * totals, versioned saves, who may see and accept it, the order mirror on acceptance and reopen, and the old per-line
 * quote refused for the six quotation categories while every other category keeps it.
 */
class CatalogOrderQuotationIntegrationTest {
    static final ObjectMapper JSON = new ObjectMapper();
    /** {@link #body}: subtotal 3,00,000; 10% discount 30,000; taxable 2,70,000; CGST and SGST 24,300 each; shipping 10,000. */
    static final long GRAND = 328_600;
    static final long GST = 48_600;

    static PostgreSQLContainer<?> pg;
    static JdbcClient jdbc;
    static TransactionTemplate transaction;
    static CatalogReadRepository orders;
    static CatalogOrderFormService forms;
    static CatalogOrderQuotationService quotations;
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
        var products = new ProductCatalogRepository(jdbc, new ObjectMapper(), outbox, true);
        forms = new CatalogOrderFormService(jdbc, products, new ProductFormRuleEngine(),
                new CatalogOrderAssetStorage("", "local", assets.toString()), outbox, null);
        orders = new CatalogReadRepository(jdbc, outbox);
        orders.configureProductForms(forms, products);
        quotations = new CatalogOrderQuotationService(jdbc, forms, new CatalogOrderQuotationRepository(jdbc), new CatalogOrderInvoiceRepository(jdbc), outbox);
        jdbc.sql("""
                INSERT INTO tenant_school.schools(id, name, short_code, city, state, active, created_at)
                VALUES (1,'School A','SCA','Pune','Maharashtra',true,now()),(2,'School B','SCB','Mysuru',NULL,true,now())
                """).update();
        jdbc.sql("INSERT INTO tenant_school.school_module_entitlements(school_id,module_code,enabled) VALUES (1,'ORDERS',true),(2,'ORDERS',true)").update();
    }

    @BeforeEach
    void clear() {
        tx(() -> {
            jdbc.sql("DELETE FROM catalog.catalog_orders").update();
            jdbc.sql("DELETE FROM tenant_school.outbox_events").update();
            return null;
        });
        schoolAdmin(1);
    }

    @AfterEach void clearContext() { TenantContext.clear(); }
    @AfterAll static void stop() { if (pg != null) pg.stop(); }

    @Test
    void staffPrefillUsesOrderLinesAndOldUnitPrice() {
        String id = placed("NOTEBOOKS", Map.of("orderSelections", Map.of("CUSTOMIZATION", "NON_CUSTOMIZED"), "lines", List.of(
                Map.of("selections", Map.of("SIZE", "LONG", "RULING", "SINGLE_RULE"), "bookCount", 25, "pageCount", 198),
                Map.of("selections", Map.of("SIZE", "JUMBO_LONG", "RULING", "FOUR_RULE"), "bookCount", 30, "pageCount", 100))));
        // The old quote's saved unit price on the first line becomes its rate; the second line was never priced.
        jdbc.sql("UPDATE catalog.catalog_order_lines SET unit_price_paise = 1250 WHERE order_id = :id AND line_no = 1").param("id", id).update();
        List<Map<String, Object>> labels = items(id);
        List<Map<String, Object>> persisted = jdbc.sql("SELECT book_count FROM catalog.catalog_order_lines WHERE order_id = :id ORDER BY line_no")
                .param("id", id).query().listOfRows();

        staff();
        var view = tx(() -> quotations.view(id));
        assertThat(view.get("orderId")).isEqualTo(id);
        assertThat(view.get("categoryCode")).isEqualTo("NOTEBOOKS");
        assertThat(view.get("applicable")).isEqualTo(true);
        assertThat(view.get("quotation")).isNull();
        var prefill = map(view.get("prefill"));
        assertThat(map(prefill.get("buyer"))).containsEntry("name", "School A").containsEntry("code", "SCA")
                .containsEntry("billingAddress", "Pune, Maharashtra").containsEntry("gstin", "");
        var lines = list(prefill.get("lines"));
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0).get("description")).as("the order screen's own line label").isEqualTo(labels.get(0).get("name"));
        assertThat(lines.get(1).get("description")).isEqualTo(labels.get(1).get("name"));
        assertThat(String.valueOf(lines.get(0).get("description"))).contains("printed pages");
        long firstCount = ((Number) persisted.get(0).get("book_count")).longValue();
        assertThat(number(lines.get(0).get("quantity"))).isEqualTo(firstCount);
        assertThat(number(lines.get(0).get("ratePaise"))).isEqualTo(1250);
        assertThat(number(lines.get(0).get("amountPaise"))).isEqualTo(firstCount * 1250);
        assertThat(number(lines.get(1).get("quantity"))).isEqualTo(((Number) persisted.get(1).get("book_count")).longValue());
        assertThat(number(lines.get(1).get("ratePaise"))).isZero();
        assertThat(map(view.get("capabilities"))).containsEntry("edit", true).containsEntry("send", false)
                .containsEntry("accept", false).containsEntry("acceptOnBehalf", false).containsEntry("reopen", false)
                .containsEntry("download", false);

        // The prefill is one-time: once a quotation is saved it is the quotation that is read.
        tx(() -> { quotations.save(id, body(null)); return null; });
        var saved = tx(() -> quotations.view(id));
        assertThat(saved.get("prefill")).isNull();
        assertThat(saved.get("quotation")).isNotNull();

        // A school user never sees a prefill, and a school without a state shows its city alone.
        schoolAdmin(1);
        assertThat(tx(() -> quotations.view(id)).get("prefill")).isNull();
        schoolAdmin(2);
        String other = placedAt(2, "FLIERS");
        staff();
        var otherBuyer = map(map(tx(() -> quotations.view(other)).get("prefill")).get("buyer"));
        assertThat(otherBuyer).containsEntry("name", "School B").containsEntry("billingAddress", "Mysuru");
    }

    @Test
    void superadminCanReadAndShareButCannotSetTheQuotationAmount() {
        String id = placed("FLIERS");
        TenantContext.set(new TenantContext(98L, "superadmin@example.test", "SUPERADMIN", null, null, Set.of(),
                SuperadminOrderTestPermissions.ALL));
        assertThat(map(tx(() -> quotations.view(id)).get("capabilities"))).containsEntry("edit", false);
        assertThat(refusal(() -> quotations.save(id, body(null)))).isEqualTo(403);

        staff();
        tx(() -> { quotations.save(id, body(null)); return null; });

        TenantContext.set(new TenantContext(98L, "superadmin@example.test", "SUPERADMIN", null, null, Set.of(),
                SuperadminOrderTestPermissions.ALL));
        var view = tx(() -> quotations.view(id));
        assertThat(map(view.get("capabilities"))).containsEntry("edit", false).containsEntry("send", true)
                .containsEntry("download", true);
        assertThat(refusal(() -> quotations.save(id, body(1L)))).isEqualTo(403);
        assertThat(number(map(tx(() -> quotations.view(id)).get("quotation")).get("version"))).isEqualTo(1L);
    }

    @Test
    void saveComputesTotalsServerSide() {
        String id = placed("FLIERS");
        staff();
        var body = body(null);
        body.put("totals", Map.of("grandTotalPaise", 1, "gstTotalPaise", 1));
        body.put("grandTotalPaise", 1);
        body.put("subtotalPaise", 5);
        tx(() -> { quotations.save(id, body); return null; });

        var quotation = map(tx(() -> quotations.view(id)).get("quotation"));
        assertThat(quotation.get("status")).isEqualTo("DRAFT");
        assertThat(number(quotation.get("version"))).isEqualTo(1);
        assertThat(map(quotation.get("totals"))).containsEntry("subtotalPaise", 300_000L).containsEntry("discountValuePaise", 30_000L)
                .containsEntry("taxablePaise", 270_000L).containsEntry("cgstPaise", 24_300L).containsEntry("sgstPaise", 24_300L)
                .containsEntry("igstPaise", 0L).containsEntry("gstTotalPaise", GST).containsEntry("shippingPaise", 10_000L)
                .containsEntry("grandTotalPaise", GRAND);
        assertThat(list(quotation.get("lines"))).extracting(line -> number(line.get("amountPaise"))).containsExactly(250_000L, 50_000L);
        assertThat(map(quotation.get("buyer"))).containsEntry("name", "School A").containsEntry("gstin", "");
        assertThat(quotation.get("gstMode")).isEqualTo("CGST_SGST");
        assertThat(number(quotation.get("gstRate"))).isEqualTo(18);
        assertThat(jdbc.sql("SELECT grand_total_paise FROM catalog.order_quotations WHERE order_id = :id").param("id", id)
                .query(Long.class).single()).isEqualTo(GRAND);
        assertThat(map(tx(() -> quotations.view(id)).get("capabilities"))).containsEntry("edit", true).containsEntry("send", true)
                .containsEntry("acceptOnBehalf", true).containsEntry("reopen", false).containsEntry("download", true);

        // An invalid draft is a 400 with the field's message, and nothing changes.
        var invalid = body(1L);
        invalid.put("gstRate", 10);
        assertThat(refusal(() -> quotations.save(id, invalid))).isEqualTo(400);
        assertThat(version(id)).isEqualTo(1);
    }

    /** As many lines as an order may have (200), so a prefill from any valid order can be saved; the table accepts them. */
    @Test
    void saveHoldsAsManyLinesAsAnOrder() {
        String id = placed("FLIERS");
        staff();
        var body = body(null);
        body.put("lines", java.util.stream.IntStream.rangeClosed(1, 200)
                .mapToObj(n -> Map.<String, Object>of("description", "Item " + n, "quantity", 1, "ratePaise", 100)).toList());
        tx(() -> { quotations.save(id, body); return null; });
        var quotation = map(tx(() -> quotations.view(id)).get("quotation"));
        assertThat(list(quotation.get("lines"))).hasSize(200);
        assertThat(number(list(quotation.get("lines")).getLast().get("lineNo"))).isEqualTo(200);
        assertThat(number(map(quotation.get("totals")).get("subtotalPaise"))).isEqualTo(20_000);
    }

    /**
     * A quotation that totals nothing can be saved but not sent, nor accepted by staff straight from draft: a zero rate,
     * and a full discount with no shipping, both reach zero.
     */
    @Test
    void zeroTotalCannotBeSentOrAcceptedFromDraft() {
        String id = placed("FLIERS");
        staff();
        var unpriced = body(null);
        unpriced.put("lines", List.of(Map.of("description", "Sample fliers", "quantity", 10, "ratePaise", 0)));
        unpriced.put("shippingPaise", 0);
        tx(() -> { quotations.save(id, unpriced); return null; });
        var view = tx(() -> quotations.view(id));
        assertThat(number(map(map(view.get("quotation")).get("totals")).get("grandTotalPaise"))).isZero();
        assertThat(map(view.get("capabilities"))).containsEntry("edit", true).containsEntry("send", false)
                .containsEntry("acceptOnBehalf", false);
        assertThat(refusal(() -> quotations.send(id, 1L))).isEqualTo(409);
        assertThat(reason(() -> quotations.send(id, 1L)))
                .isEqualTo("Add at least one line and a total above zero before the quotation is sent or accepted");
        assertThat(refusal(() -> quotations.accept(id, 1L, null))).isEqualTo(409);

        var discounted = body(1L);
        discounted.put("discountBasisPoints", 10_000);
        discounted.put("shippingPaise", 0);
        tx(() -> { quotations.save(id, discounted); return null; });
        var discountedView = tx(() -> quotations.view(id));
        assertThat(number(map(map(discountedView.get("quotation")).get("totals")).get("grandTotalPaise"))).isZero();
        assertThat(map(discountedView.get("capabilities"))).containsEntry("send", false).containsEntry("acceptOnBehalf", false);
        assertThat(refusal(() -> quotations.send(id, 2L))).isEqualTo(409);
        assertThat(refusal(() -> quotations.accept(id, 2L, null))).isEqualTo(409);
        assertThat(status(id)).isEqualTo("DRAFT");
        assertThat(version(id)).isEqualTo(2);
        assertThat(order(id).get("pricing_status")).isEqualTo("PENDING_PRICING");

        // Priced again, it can be sent.
        tx(() -> { quotations.save(id, body(2L)); return null; });
        assertThat(map(tx(() -> quotations.view(id)).get("capabilities"))).containsEntry("send", true).containsEntry("acceptOnBehalf", true);
    }

    @Test
    void staleVersionIsRefused() {
        String id = placed("FLEX");
        staff();
        tx(() -> { quotations.save(id, body(null)); return null; });
        tx(() -> { quotations.save(id, body(1L)); return null; });
        assertThat(version(id)).isEqualTo(2);
        // A second staff member saving from the screen they loaded at version 1, or as if nothing were saved yet.
        assertThat(refusal(() -> quotations.save(id, body(1L)))).isEqualTo(409);
        assertThat(refusal(() -> quotations.save(id, body(null)))).isEqualTo(409);
        assertThat(refusal(() -> quotations.send(id, 1L))).isEqualTo(409);
        assertThat(refusal(() -> quotations.accept(id, 1L, null))).isEqualTo(409);
        assertThat(version(id)).isEqualTo(2);
        assertThat(status(id)).isEqualTo("DRAFT");
    }

    @Test
    void schoolSeesNothingWhileDraft() {
        String id = placed("STANDEES");
        staff();
        tx(() -> { quotations.save(id, body(null)); return null; });

        schoolAdmin(1);
        var draft = tx(() -> quotations.view(id));
        assertThat(draft.get("quotation")).isNull();
        assertThat(draft.get("prefill")).isNull();
        assertThat(map(draft.get("capabilities"))).doesNotContainValue(true);
        assertThat(refusal(() -> quotations.accept(id, 1L, null))).as("a school accepts only a sent quotation").isEqualTo(409);
        assertThat(refusal(() -> quotations.save(id, body(1L)))).as("only staff edit").isEqualTo(403);

        staff();
        tx(() -> { quotations.send(id, 1L); return null; });
        schoolAdmin(1);
        var sent = tx(() -> quotations.view(id));
        assertThat(map(sent.get("quotation")).get("status")).isEqualTo("SENT");
        assertThat(map(sent.get("quotation")).get("sentBy")).isEqualTo(99L);
        assertThat(sent.get("prefill")).isNull();
        assertThat(map(sent.get("capabilities"))).containsEntry("accept", true).containsEntry("download", true)
                .containsEntry("edit", false).containsEntry("send", false).containsEntry("acceptOnBehalf", false)
                .containsEntry("reopen", false);
    }

    @Test
    void pdfIsForStaffAlwaysAndForTheSchoolOnlyOnceNotDraft() {
        String id = placed("STANDEES");
        quotations.configureTransactions(transaction.getTransactionManager());
        staff();
        assertThat(pdfRefusal(id)).as("no quotation yet").isEqualTo(404);
        tx(() -> { quotations.save(id, body(null)); return null; });
        var draft = quotations.pdf(id);
        assertThat(new String(draft.bytes(), 0, 4, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF");
        assertThat(draft.name()).isNotBlank();

        schoolAdmin(1);
        assertThat(pdfRefusal(id)).as("a school never gets a draft").isEqualTo(404);
        staff();
        tx(() -> { quotations.send(id, 1L); return null; });
        schoolAdmin(1);
        assertThat(quotations.pdf(id).bytes()).isNotEmpty();
        schoolAdmin(2);
        assertThat(pdfRefusal(id)).as("another school's order").isIn(403, 404);
    }

    @Test
    void pdfMustStartOutsideATransactionAndNeedsTransactionSupport() {
        String id = placed("STANDEES");
        staff();
        tx(() -> { quotations.save(id, body(null)); return null; });
        var unconfigured = new CatalogOrderQuotationService(jdbc, forms, new CatalogOrderQuotationRepository(jdbc), new CatalogOrderInvoiceRepository(jdbc), new OutboxWriter(jdbc, new ObjectMapper(), "tenant_school"));
        assertThatThrownBy(() -> unconfigured.pdf(id)).isInstanceOf(IllegalStateException.class);

        quotations.configureTransactions(transaction.getTransactionManager());
        assertThatThrownBy(() -> tx(() -> quotations.pdf(id))).isInstanceOf(IllegalStateException.class).hasMessageContaining("outside a transaction");
        assertThat(quotations.pdf(id).bytes()).isNotEmpty();
    }

    private static int pdfRefusal(String id) {
        try {
            quotations.pdf(id);
        } catch (ResponseStatusException refused) {
            return refused.getStatusCode().value();
        }
        throw new AssertionError("expected the call to be refused");
    }

    @Test
    void schoolAdminAcceptsSentQuotation() {
        String id = placed("FLIERS");
        staff();
        tx(() -> { quotations.save(id, body(null)); return null; });
        tx(() -> { quotations.send(id, 1L); return null; });
        long orderVersion = orderVersion(id);
        jdbc.sql("DELETE FROM tenant_school.outbox_events").update();

        schoolAdmin(1);
        tx(() -> { quotations.accept(id, 2L, "  Approved by the principal  "); return null; });

        var quotation = map(tx(() -> quotations.view(id)).get("quotation"));
        assertThat(quotation.get("status")).isEqualTo("ACCEPTED");
        assertThat(quotation.get("acceptedVia")).isEqualTo("SCHOOL");
        assertThat(quotation.get("acceptedBy")).isEqualTo(7L);
        assertThat(quotation.get("acceptNote")).isEqualTo("Approved by the principal");
        assertThat(quotation.get("acceptedAt")).isNotNull();
        var order = order(id);
        assertThat(order.get("total_amount")).isEqualTo(GRAND);
        assertThat(order.get("gst")).isEqualTo(GST);
        assertThat(order.get("subtotal")).isEqualTo(GRAND - GST);
        assertThat(order.get("pricing_status")).isEqualTo("QUOTED");
        assertThat(order.get("quoted_by")).isEqualTo(7L);
        assertThat(order.get("quoted_at")).isNotNull();
        assertThat(number(order.get("version"))).isEqualTo(orderVersion + 1);
        assertThat(upserted(id)).as("the order's own event carries the agreed total")
                .singleElement().satisfies(payload -> {
                    assertThat(number(payload.get("totalAmount"))).isEqualTo(GRAND);
                    assertThat(payload.get("pricingStatus")).isEqualTo("QUOTED");
                });
        assertThat(map(tx(() -> quotations.view(id)).get("capabilities"))).containsEntry("accept", false);
    }

    @Test
    void accountantCannotAccept() {
        String id = placed("BILLBOOKS");
        staff();
        tx(() -> { quotations.save(id, body(null)); return null; });
        tx(() -> { quotations.send(id, 1L); return null; });

        // Even holding order:approve, an accountant reads the sent quotation and cannot accept it.
        TenantContext.set(new TenantContext(8L, "accounts@school.test", "ACCOUNTANT", 1L, null, Set.of(),
                Set.of("order:read", "order:approve")));
        var view = tx(() -> quotations.view(id));
        assertThat(map(view.get("quotation")).get("status")).isEqualTo("SENT");
        assertThat(map(view.get("capabilities"))).containsEntry("accept", false).containsEntry("download", true);
        assertThat(refusal(() -> quotations.accept(id, 2L, null))).isEqualTo(403);

        // A school admin without order:approve cannot either.
        TenantContext.set(new TenantContext(7L, "admin@school.test", "SCHOOL_ADMIN", 1L, null, Set.of(), Set.of("order:read")));
        assertThat(refusal(() -> quotations.accept(id, 2L, null))).isEqualTo(403);
        assertThat(status(id)).isEqualTo("SENT");
    }

    @Test
    void staffAcceptsOnBehalfFromDraft() {
        String id = placed("CERTIFICATES");
        staff();
        tx(() -> { quotations.save(id, body(null)); return null; });
        tx(() -> { quotations.accept(id, 1L, "Confirmed by phone with the principal"); return null; });

        var quotation = map(tx(() -> quotations.view(id)).get("quotation"));
        assertThat(quotation.get("status")).isEqualTo("ACCEPTED");
        assertThat(quotation.get("acceptedVia")).isEqualTo("ON_BEHALF");
        assertThat(quotation.get("acceptedBy")).isEqualTo(99L);
        assertThat(quotation.get("acceptNote")).isEqualTo("Confirmed by phone with the principal");
        assertThat(order(id).get("pricing_status")).isEqualTo("QUOTED");
        assertThat(order(id).get("total_amount")).isEqualTo(GRAND);
        assertThat(map(tx(() -> quotations.view(id)).get("capabilities"))).containsEntry("edit", false)
                .containsEntry("acceptOnBehalf", false).containsEntry("reopen", true).containsEntry("download", true);

        // A note over 300 characters is a 400, not a server error.
        String other = placedAt(1, "FLIERS");
        staff();
        tx(() -> { quotations.save(other, body(null)); return null; });
        assertThat(refusal(() -> quotations.accept(other, 1L, "x".repeat(301)))).isEqualTo(400);
    }

    @Test
    void otherSchoolCannotReadOrAccept() {
        String id = placed("FLIERS");
        staff();
        tx(() -> { quotations.save(id, body(null)); return null; });
        tx(() -> { quotations.send(id, 1L); return null; });

        schoolAdmin(2);
        assertThat(refusal(() -> quotations.view(id))).isIn(403, 404);
        assertThat(refusal(() -> quotations.accept(id, 2L, null))).isIn(403, 404);
        assertThat(status(id)).isEqualTo("SENT");
        assertThat(order(id).get("pricing_status")).isEqualTo("PENDING_PRICING");
    }

    @Test
    void acceptedIsLockedUntilReopened() {
        String id = placed("FLIERS");
        staff();
        tx(() -> { quotations.save(id, body(null)); return null; });
        tx(() -> { quotations.send(id, 1L); return null; });
        tx(() -> { quotations.accept(id, 2L, null); return null; });

        assertThat(refusal(() -> quotations.save(id, body(3L)))).isEqualTo(409);
        assertThat(refusal(() -> quotations.send(id, 3L))).isEqualTo(409);
        assertThat(refusal(() -> quotations.accept(id, 3L, null))).isEqualTo(409);
        schoolAdmin(1);
        assertThat(refusal(() -> quotations.reopen(id, 3L))).as("only staff reopen").isEqualTo(403);

        staff();
        tx(() -> { quotations.reopen(id, 3L); return null; });
        assertThat(status(id)).isEqualTo("DRAFT");
        tx(() -> { quotations.save(id, body(4L)); return null; });
        assertThat(version(id)).isEqualTo(5);

        // An invoiced quotation (written by the invoice change) refuses every one of these.
        jdbc.sql("UPDATE catalog.order_quotations SET status = 'INVOICED' WHERE order_id = :id").param("id", id).update();
        assertThat(refusal(() -> quotations.save(id, body(5L)))).isEqualTo(409);
        assertThat(refusal(() -> quotations.send(id, 5L))).isEqualTo(409);
        assertThat(refusal(() -> quotations.accept(id, 5L, null))).isEqualTo(409);
        assertThat(refusal(() -> quotations.reopen(id, 5L))).isEqualTo(409);
        assertThat(map(tx(() -> quotations.view(id)).get("capabilities"))).containsEntry("edit", false).containsEntry("send", false)
                .containsEntry("acceptOnBehalf", false).containsEntry("reopen", false).containsEntry("download", true);
    }

    @Test
    void reopenClearsMirroredTotals() {
        String id = placed("FLEX");
        staff();
        tx(() -> { quotations.save(id, body(null)); return null; });
        tx(() -> { quotations.accept(id, 1L, null); return null; });
        assertThat(order(id).get("total_amount")).isEqualTo(GRAND);
        long orderVersion = orderVersion(id);
        jdbc.sql("DELETE FROM tenant_school.outbox_events").update();

        tx(() -> { quotations.reopen(id, 2L); return null; });

        var order = order(id);
        assertThat(order.get("subtotal")).isEqualTo(0L);
        assertThat(order.get("gst")).isEqualTo(0L);
        assertThat(order.get("total_amount")).isEqualTo(0L);
        assertThat(order.get("pricing_status")).isEqualTo("PENDING_PRICING");
        assertThat(number(order.get("version"))).isEqualTo(orderVersion + 1);
        assertThat(upserted(id)).singleElement().satisfies(payload -> {
            assertThat(number(payload.get("totalAmount"))).isZero();
            assertThat(payload.get("pricingStatus")).isEqualTo("PENDING_PRICING");
        });
        var quotation = map(tx(() -> quotations.view(id)).get("quotation"));
        assertThat(quotation.get("status")).isEqualTo("DRAFT");
        assertThat(quotation.get("acceptedVia")).isNull();

        // Reopening a sent quotation leaves the order alone: nothing was mirrored.
        tx(() -> { quotations.send(id, 3L); return null; });
        long beforeReopen = orderVersion(id);
        tx(() -> { quotations.reopen(id, 4L); return null; });
        assertThat(orderVersion(id)).isEqualTo(beforeReopen);
    }

    @Test
    void cancelledOrderRefusesWrites() {
        String id = placed("FLIERS");
        staff();
        tx(() -> { quotations.save(id, body(null)); return null; });
        tx(() -> { quotations.send(id, 1L); return null; });
        jdbc.sql("UPDATE catalog.catalog_orders SET status = 'CANCELLED' WHERE id = :id").param("id", id).update();

        assertThat(refusal(() -> quotations.save(id, body(2L)))).isEqualTo(409);
        assertThat(refusal(() -> quotations.send(id, 2L))).isEqualTo(409);
        assertThat(refusal(() -> quotations.accept(id, 2L, null))).isEqualTo(409);
        assertThat(refusal(() -> quotations.reopen(id, 2L))).isEqualTo(409);
        schoolAdmin(1);
        assertThat(refusal(() -> quotations.accept(id, 2L, null))).isEqualTo(409);
        assertThat(map(tx(() -> quotations.view(id)).get("capabilities"))).containsEntry("accept", false);
        assertThat(status(id)).isEqualTo("SENT");
        assertThat(order(id).get("pricing_status")).isEqualTo("PENDING_PRICING");

        // A draft order is not placed yet: no quotation either.
        String draft = tx(() -> orders.createOrder(Map.of("category", "FLIERS", "orderData", ProductOrderFixtures.orderData("FLIERS")))).id();
        staff();
        assertThat(refusal(() -> quotations.save(draft, body(null)))).isEqualTo(409);
        assertThat(map(tx(() -> quotations.view(draft)).get("capabilities"))).containsEntry("edit", false);
    }

    @Test
    void ineligibleCategoryIsRefused() {
        String id = tx(() -> orders.createOrder(Map.of("category", "TROPHIES", "orderData", ProductOrderFixtures.orderData("TROPHIES")))).id();
        staff();
        for (Runnable action : List.<Runnable>of(() -> quotations.view(id), () -> quotations.save(id, body(null)),
                () -> quotations.send(id, 1L), () -> quotations.accept(id, 1L, null), () -> quotations.reopen(id, 1L))) {
            assertThat(refusal(action)).isEqualTo(409);
        }
        assertThat(reason(() -> quotations.view(id)))
                .isEqualTo("Quotations apply to notebook, flier, flex, bill book, standee and certificate orders");
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.order_quotations").query(Long.class).single()).isZero();
        assertThat(List.of("NOTEBOOKS", "FLIERS", "FLEX", "BILLBOOKS", "BILL_BOOKS", "STANDEES", "CERTIFICATES"))
                .allMatch(CatalogOrderQuotationService::eligible);
        assertThat(List.of("TROPHIES", "MEDALS", "TIES", "BROCHURES", "FLUTE_BOARDS", "")).noneMatch(CatalogOrderQuotationService::eligible);
        assertThat(CatalogOrderQuotationService.eligible(null)).isFalse();
    }

    @Test
    void oldQuoteRefusedForEligibleCategory() {
        String id = placed("FLIERS");
        staff();
        var old = oldQuote(id, 350, 1800);
        assertThat(refusal(() -> forms.quote(id, old))).isEqualTo(409);
        assertThat(reason(() -> forms.quote(id, old))).isEqualTo("This order is priced through its quotation");
        assertThat(order(id).get("pricing_status")).isEqualTo("PENDING_PRICING");
        assertThat(order(id).get("total_amount")).isEqualTo(0L);
    }

    @Test
    void oldQuoteStillWorksForTrophies() {
        // A trophy order captured before its production workflow, on the approval flow (as CatalogOrderFormIntegrationTest).
        String id = tx(() -> orders.createOrder(Map.of("category", "TROPHIES", "orderData", ProductOrderFixtures.orderData("TROPHIES")))).id();
        ProductOrderFixtures.legacyTrophySnapshot(jdbc, id);
        assertThat(tx(() -> orders.placeOrder(id, 7L)).status()).isEqualTo("PROCESSING");
        staff();
        tx(() -> { forms.quote(id, oldQuote(id, 280_100, 900)); return null; });
        var order = order(id);
        assertThat(order.get("pricing_status")).isEqualTo("QUOTED");
        assertThat(order.get("total_amount")).isEqualTo(3 * 280_100L + 900);
        assertThat(tx(() -> orders.approveBySuperadmin(id)).status()).isEqualTo("APPROVED");
    }

    @Test
    void acceptanceAppendsOutboxEvent() {
        String id = placed("NOTEBOOKS");
        staff();
        tx(() -> { quotations.save(id, body(null)); return null; });
        tx(() -> { quotations.accept(id, 1L, null); return null; });

        var events = jdbc.sql("""
                SELECT event_key, aggregate_type, aggregate_id, school_id, payload::text AS payload FROM tenant_school.outbox_events
                WHERE event_type = 'catalog-order.quotation-accepted.v1'
                """).query().listOfRows();
        assertThat(events).singleElement().satisfies(event -> {
            assertThat(event.get("event_key")).isEqualTo("CatalogOrderQuotationAccepted:" + id + ":2");
            assertThat(event.get("aggregate_type")).isEqualTo("CatalogOrder");
            assertThat(event.get("aggregate_id")).isEqualTo(id);
            assertThat(number(event.get("school_id"))).isEqualTo(1);
            var payload = JSON.readValue(String.valueOf(event.get("payload")), new TypeReference<Map<String, Object>>() {});
            assertThat(payload).containsOnlyKeys("orderId", "schoolId", "actorId", "via", "grandTotalPaise", "gstTotalPaise");
            assertThat(payload.get("orderId")).isEqualTo(id);
            assertThat(number(payload.get("schoolId"))).isEqualTo(1);
            assertThat(number(payload.get("actorId"))).isEqualTo(99);
            assertThat(payload.get("via")).isEqualTo("ON_BEHALF");
            assertThat(number(payload.get("grandTotalPaise"))).isEqualTo(GRAND);
            assertThat(number(payload.get("gstTotalPaise"))).isEqualTo(GST);
        });
        // A notebook order on its workflow was not priced before; once accepted it carries the agreed amount.
        assertThat(order(id).get("pricing_status")).isEqualTo("QUOTED");
    }

    /** The order workflow engine's read (PR 3): no user, no quotation is 200 with no status, an unknown order is 404. */
    @Test
    void machineStatusAnswersWithoutAUser() {
        String id = placed("FLIERS");
        TenantContext.clear();
        assertThat(quotations.machineStatus(id)).containsEntry("orderId", id).containsEntry("status", null).containsEntry("accepted", false);

        staff();
        tx(() -> { quotations.save(id, body(null)); return null; });
        tx(() -> { quotations.send(id, 1L); return null; });
        TenantContext.clear();
        assertThat(quotations.machineStatus(id)).containsEntry("status", "SENT").containsEntry("accepted", false);

        staff();
        tx(() -> { quotations.accept(id, 2L, null); return null; });
        TenantContext.clear();
        assertThat(quotations.machineStatus(id)).containsEntry("status", "ACCEPTED").containsEntry("accepted", true);

        jdbc.sql("UPDATE catalog.order_quotations SET status = 'INVOICED' WHERE order_id = :id").param("id", id).update();
        assertThat(quotations.machineStatus(id)).containsEntry("status", "INVOICED").containsEntry("accepted", true);

        assertThatThrownBy(() -> quotations.machineStatus("CK-NO-SUCH-ORDER")).isInstanceOfSatisfying(ResponseStatusException.class,
                refused -> assertThat(refused.getStatusCode().value()).isEqualTo(404));
    }

    // --- fixtures ---

    private static Map<String, Object> body(Long version) {
        var body = new LinkedHashMap<String, Object>();
        body.put("version", version);
        body.put("buyerName", "School A");
        body.put("buyerCode", "SCA");
        body.put("billingAddress", "Pune, Maharashtra");
        body.put("lines", List.of(Map.of("description", "Fliers A4 130 GSM", "quantity", 1000, "ratePaise", 250),
                Map.of("description", "Design charge", "quantity", 1, "ratePaise", 50_000)));
        body.put("discountBasisPoints", 1000);
        body.put("discountPaise", 0);
        body.put("shippingPaise", 10_000);
        body.put("gstMode", "CGST_SGST");
        body.put("gstRate", 18);
        body.put("notes", "Delivery in two weeks");
        return body;
    }

    private static String placed(String category) {
        return placed(category, ProductOrderFixtures.orderData(category));
    }

    private static String placedAt(long school, String category) {
        schoolAdmin(school);
        return placed(category, ProductOrderFixtures.orderData(category));
    }

    /** Saved by the school's admin from the seeded form and placed by them, as the school does. */
    private static String placed(String category, Map<String, Object> orderData) {
        String id = tx(() -> orders.createOrder(Map.of("category", category, "orderData", orderData))).id();
        assertThat(tx(() -> orders.placeOrder(id, 7L)).status()).as(category).isNotEqualTo("DRAFT");
        return id;
    }

    private static Map<String, Object> oldQuote(String id, int unit, int gst) {
        var detail = tx(() -> forms.detail(id));
        return Map.of("version", detail.get("version"), "gstPaise", gst,
                "lines", list(detail.get("lines")).stream().map(line -> Map.of("id", line.get("id"), "unitPricePaise", unit)).toList());
    }

    /** The compatibility items the order screen lists, written by the form service when the draft was saved. */
    private static List<Map<String, Object>> items(String id) {
        String data = jdbc.sql("SELECT order_data FROM catalog.catalog_orders WHERE id = :id").param("id", id).query(String.class).single();
        return list(JSON.readValue(data, new TypeReference<Map<String, Object>>() {}).get("items"));
    }

    private static Map<String, Object> order(String id) {
        return jdbc.sql("SELECT * FROM catalog.catalog_orders WHERE id = :id").param("id", id).query().singleRow();
    }

    private static long orderVersion(String id) { return number(order(id).get("version")); }

    private static long version(String id) {
        return jdbc.sql("SELECT version FROM catalog.order_quotations WHERE order_id = :id").param("id", id).query(Long.class).single();
    }

    private static String status(String id) {
        return jdbc.sql("SELECT status FROM catalog.order_quotations WHERE order_id = :id").param("id", id).query(String.class).single();
    }

    private static List<Map<String, Object>> upserted(String id) {
        return jdbc.sql("SELECT payload::text FROM tenant_school.outbox_events WHERE event_type = 'catalog-order.upserted.v1' AND aggregate_id = :id")
                .param("id", id).query(String.class).list().stream()
                .map(text -> JSON.readValue(text, new TypeReference<Map<String, Object>>() {})).toList();
    }

    /** The HTTP status a refused call carries; fails when the call is not refused. */
    private static int refusal(Runnable action) {
        try {
            tx(() -> { action.run(); return null; });
        } catch (ResponseStatusException refused) {
            return refused.getStatusCode().value();
        }
        throw new AssertionError("expected the call to be refused");
    }

    private static String reason(Runnable action) {
        try {
            tx(() -> { action.run(); return null; });
        } catch (ResponseStatusException refused) {
            return refused.getReason();
        }
        throw new AssertionError("expected the call to be refused");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) { return (Map<String, Object>) value; }
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) { return (List<Map<String, Object>>) value; }
    private static long number(Object value) { return ((Number) value).longValue(); }
    private static <T> T tx(Supplier<T> operation) { return transaction.execute(status -> operation.get()); }

    private static void schoolAdmin(long school) {
        TenantContext.set(new TenantContext(7L, "admin@school.test", "ADMIN", school, null, Set.of(),
                Set.of("order:create", "order:read", "order:update", "order:approve")));
    }

    private static void staff() {
        TenantContext.set(new TenantContext(99L, "operator-admin@example.test", "OPERATOR_SUPERADMIN", null, null, Set.of(),
                OperatorAdminTestPermissions.ALL));
    }
}
