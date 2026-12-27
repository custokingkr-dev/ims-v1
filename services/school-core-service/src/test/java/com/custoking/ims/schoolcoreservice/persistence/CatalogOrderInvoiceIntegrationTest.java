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
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Order invoices issued from accepted quotations (quotation and billing PR 2, task 2) against real PostgreSQL: the frozen
 * snapshot and its number, who may issue and see it, payment status, the seller details and their version, one invoice
 * per order under concurrency, and numbers per Indian financial year.
 */
class CatalogOrderInvoiceIntegrationTest {
    static final ObjectMapper JSON = new ObjectMapper();
    /** The quotation fixture's totals (see {@code CatalogOrderQuotationIntegrationTest#body}). */
    static final long GRAND = 328_600;
    static final long GST = 48_600;
    /** 26 December 2026, 11:30 in India: financial year 2026-27. */
    static final Instant NOW = Instant.parse("2026-12-26T06:00:00Z");
    static final long OPERATOR = 55L;

    static PostgreSQLContainer<?> pg;
    static JdbcClient jdbc;
    static DataSourceTransactionManager transactions;
    static TransactionTemplate transaction;
    static CatalogReadRepository orders;
    static CatalogOrderFormService forms;
    static CatalogOrderQuotationService quotations;
    static CatalogOrderInvoiceService invoices;
    static OutboxWriter outbox;
    static String defaultTerms;
    @TempDir static Path assets;

    @BeforeAll
    static void setup() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker required");
        pg = new PostgreSQLContainer<>("postgres:16").withUsername("owner").withPassword("owner");
        pg.start();
        var dataSource = new DriverManagerDataSource(pg.getJdbcUrl(), "owner", "owner");
        jdbc = JdbcClient.create(dataSource);
        // As in dev and prod, so the migrations' grants and the dedicated runtime ACL apply to these roles.
        jdbc.sql("CREATE ROLE app_rt LOGIN PASSWORD 'app_rt' NOINHERIT NOCREATEROLE NOCREATEDB NOBYPASSRLS").update();
        jdbc.sql("CREATE ROLE ims_school_core_rt LOGIN PASSWORD 'ims_school_core_rt' NOINHERIT NOCREATEROLE NOCREATEDB NOBYPASSRLS").update();
        jdbc.sql("ALTER DEFAULT PRIVILEGES FOR ROLE owner GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO app_rt").update();
        for (String schema : List.of("tenant_school", "catalog")) {
            Flyway.configure().dataSource(pg.getJdbcUrl(), "owner", "owner").schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration/" + schema).load().migrate();
        }
        transactions = new DataSourceTransactionManager(dataSource);
        transaction = new TransactionTemplate(transactions);
        outbox = new OutboxWriter(jdbc, new ObjectMapper(), "tenant_school");
        var products = new ProductCatalogRepository(jdbc, new ObjectMapper(), outbox, true);
        forms = new CatalogOrderFormService(jdbc, products, new ProductFormRuleEngine(),
                new CatalogOrderAssetStorage("", "local", assets.toString()), outbox, null);
        orders = new CatalogReadRepository(jdbc, outbox);
        orders.configureProductForms(forms, products);
        quotations = new CatalogOrderQuotationService(jdbc, forms, new CatalogOrderQuotationRepository(jdbc),
                new CatalogOrderInvoiceRepository(jdbc), outbox);
        invoices = service(Clock.fixed(NOW, ZoneOffset.UTC));
        jdbc.sql("""
                INSERT INTO tenant_school.schools(id, name, short_code, city, state, active, created_at)
                VALUES (1,'School A','SCA','Pune','Maharashtra',true,now()),(2,'School B','SCB','Mysuru',NULL,true,now())
                """).update();
        jdbc.sql("INSERT INTO tenant_school.school_module_entitlements(school_id,module_code,enabled) VALUES (1,'ORDERS',true),(2,'ORDERS',true)").update();
        defaultTerms = jdbc.sql("SELECT terms FROM catalog.invoice_seller_profile WHERE id = 1").query(String.class).single();
    }

    static CatalogOrderInvoiceService service(Clock clock) {
        var service = new CatalogOrderInvoiceService(forms, new CatalogOrderQuotationRepository(jdbc), new CatalogOrderInvoiceRepository(jdbc),
                outbox, new ObjectMapper(), clock);
        service.configureTransactions(transactions);
        return service;
    }

    @BeforeEach
    void clear() {
        tx(() -> {
            // An issued invoice is frozen and outlives its order; the test owner (a superuser) clears them with triggers off.
            jdbc.sql("SET LOCAL session_replication_role = replica").update();
            jdbc.sql("DELETE FROM catalog.order_invoices").update();
            jdbc.sql("DELETE FROM catalog.invoice_number_counters").update();
            jdbc.sql("SET LOCAL session_replication_role = origin").update();
            jdbc.sql("DELETE FROM catalog.catalog_orders").update();
            jdbc.sql("DELETE FROM tenant_school.outbox_events").update();
            jdbc.sql("""
                    UPDATE catalog.invoice_seller_profile SET name = 'Custoking', address_line1 = '', address_line2 = '', gstin = '',
                        pan = '', state_name = '', state_code = '', contact_phone = '', contact_email = '', bank_name = '',
                        bank_account_number = '', bank_ifsc = '', default_due_days = 15, terms = :terms, version = 1, updated_by = NULL
                    WHERE id = 1""").param("terms", defaultTerms).update();
            return null;
        });
        schoolAdmin(1);
    }

    @AfterEach void clearContext() { TenantContext.clear(); }
    @AfterAll static void stop() { if (pg != null) pg.stop(); }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"FLIERS", "TIES"})
    void firstStageBillingRequiresSentQuotationSchoolConfirmationAndInvoiceReceipt(String category) {
        String id = placed(category);
        boolean awards = "TIES".equals(category);
        jdbc.sql("""
                UPDATE catalog.catalog_orders SET order_details_billing = true, status = :status,
                    attributes = attributes || jsonb_build_object('trackerPending', false, 'workflowStep', jsonb_build_object('completed', 0))
                WHERE id = :id
                """).param("id", id).param("status", awards ? "IN_PROGRESS" : "ORDER_DETAILS").update();
        assertThat(quotations.machineStatus(id)).containsEntry("orderStatus", "ORDER_DETAILS");
        operator();
        tx(() -> { quotations.save(id, body(null)); return null; });

        TenantContext.set(new TenantContext(8L, "operations@example.test", "OPERATIONS", null, null,
                Set.of(1L), Set.of("order:read", "order:update")));
        assertThat(map(tx(() -> quotations.view(id)).get("capabilities"))).containsEntry("edit", false)
                .containsEntry("download", true).containsEntry("send", true).containsEntry("acceptOnBehalf", false);
        assertThat(refusal(() -> quotations.save(id, body(1L)))).isEqualTo(403);
        assertThat(refusal(() -> quotations.accept(id, 1L, "School confirmed in WhatsApp"))).isEqualTo(409);
        assertThat(refusal(() -> invoices.issue(id, 1L))).isEqualTo(409);
        tx(() -> { quotations.send(id, 1L); return null; });
        assertThat(refusal(() -> quotations.accept(id, 2L, null))).isEqualTo(400);
        var before = forms.lines(id).getFirst();
        var definition = ProductOrderFixtures.orderData(category);
        var editedLine = new LinkedHashMap<>(list(definition.get("lines")).getFirst());
        editedLine.put("lineKey", before.get("lineKey"));
        editedLine.put("bookCount", awards ? 60 : 3010);
        var edit = Map.<String, Object>of("version", order(id).get("version"), "requiredByDate", "2027-01-12",
                "notes", "School updated the quantity",
                "orderData", Map.of("orderSelections", definition.get("orderSelections"), "lines", List.of(editedLine)));
        tx(() -> { quotations.editOrderDetails(id, edit); return null; });
        assertThat(forms.lines(id).getFirst().get("id")).isEqualTo(before.get("id"));
        assertThat(refusal(() -> quotations.send(id, quotationVersion(id)))).isEqualTo(409);

        operator();
        tx(() -> { quotations.save(id, body(quotationVersion(id))); return null; });
        TenantContext.set(new TenantContext(8L, "operations@example.test", "OPERATIONS", null, null,
                Set.of(1L), Set.of("order:read", "order:update")));
        tx(() -> { quotations.send(id, quotationVersion(id)); return null; });
        tx(() -> { quotations.accept(id, quotationVersion(id), "School confirmed all Sub Items in WhatsApp"); return null; });

        var invoice = tx(() -> invoices.issue(id, quotationVersion(id)));
        assertThat(refusal(() -> quotations.editOrderDetails(id, edit))).isEqualTo(409);
        assertThat(invoices.pdf(id).bytes()).isNotEmpty();
        assertThat(quotations.machineStatus(id)).containsEntry("invoiceSent", false);
        assertThat(refusal(() -> invoices.markSent(id, "00000000-0000-0000-0000-000000000001"))).isEqualTo(409);
        tx(() -> { invoices.markSent(id, String.valueOf(invoice.get("id"))); return null; });
        assertThat(quotations.machineStatus(id)).containsEntry("invoiceSent", true);
        var sentOrder = order(id);
        tx(() -> { invoices.markSent(id, String.valueOf(invoice.get("id"))); return null; });
        assertThat(order(id).get("version")).isEqualTo(sentOrder.get("version"));
        assertThat(sentOrder.get("invoice_sent_by")).isEqualTo(8L);
        assertThat(invoiceCount()).isEqualTo(1);
    }

    @Test
    void issuesFromAcceptedQuotation() {
        String id = accepted("FLIERS");
        operator();
        var before = map(tx(() -> quotations.view(id)).get("capabilities"));
        assertThat(before).containsEntry("issueInvoice", true).containsEntry("downloadInvoice", false).containsEntry("markPaid", false);

        var issued = tx(() -> invoices.issue(id, 2L));

        assertThat(issued).containsEntry("invoiceNumber", "CK/2026-27/0001").containsEntry("issuedOn", "2026-12-26")
                .containsEntry("dueOn", "2027-01-10").containsEntry("paymentStatus", "AWAITING_PAYMENT");
        assertThat(number(issued.get("grandTotalPaise"))).isEqualTo(GRAND);
        var row = invoiceRow(id);
        assertThat(String.valueOf(row.get("id"))).isEqualTo(issued.get("id"));
        assertThat(row.get("invoice_number")).isEqualTo("CK/2026-27/0001");
        assertThat(row.get("financial_year")).isEqualTo("2026-27");
        assertThat(number(row.get("sequence_no"))).isEqualTo(1);
        assertThat(String.valueOf(row.get("issued_on"))).isEqualTo("2026-12-26");
        assertThat(String.valueOf(row.get("due_on"))).isEqualTo("2027-01-10");
        assertThat(number(row.get("grand_total_paise"))).isEqualTo(GRAND);
        assertThat(number(row.get("gst_total_paise"))).isEqualTo(GST);
        assertThat(number(row.get("school_id"))).isEqualTo(1);
        assertThat(number(row.get("created_by"))).isEqualTo(OPERATOR);
        assertThat(row.get("paid_at")).isNull();

        // The snapshot alone is enough to print the invoice: seller, buyer, lines, totals, GST, notes and the numbers.
        var snapshot = snapshot(id);
        assertThat(map(snapshot.get("seller"))).containsEntry("name", "Custoking").containsEntry("gstin", "").containsEntry("pan", "")
                .containsEntry("bankIfsc", "").containsEntry("terms", defaultTerms).containsKeys("addressLine1", "addressLine2",
                        "stateName", "stateCode", "contactPhone", "contactEmail", "bankName", "bankAccountNumber", "defaultDueDays");
        assertThat(number(map(snapshot.get("seller")).get("defaultDueDays"))).isEqualTo(15);
        assertThat(map(snapshot.get("buyer"))).containsEntry("name", "School A").containsEntry("code", "SCA")
                .containsEntry("billingAddress", "Pune, Maharashtra").containsEntry("gstin", "");
        var lines = list(snapshot.get("lines"));
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).containsEntry("description", "Fliers A4 130 GSM");
        assertThat(number(lines.get(0).get("quantity"))).isEqualTo(1000);
        assertThat(number(lines.get(0).get("ratePaise"))).isEqualTo(250);
        assertThat(number(lines.get(0).get("amountPaise"))).isEqualTo(250_000);
        assertThat(number(lines.get(1).get("amountPaise"))).isEqualTo(50_000);
        var totals = map(snapshot.get("totals"));
        assertThat(totals).containsKeys("subtotalPaise", "discountValuePaise", "taxablePaise", "cgstPaise", "sgstPaise", "igstPaise",
                "gstTotalPaise", "shippingPaise", "grandTotalPaise");
        assertThat(number(totals.get("subtotalPaise"))).isEqualTo(300_000);
        assertThat(number(totals.get("cgstPaise"))).isEqualTo(24_300);
        assertThat(number(totals.get("grandTotalPaise"))).isEqualTo(GRAND);
        assertThat(snapshot).containsEntry("gstMode", "CGST_SGST").containsEntry("notes", "Delivery in two weeks")
                .containsEntry("orderId", id).containsEntry("invoiceNumber", "CK/2026-27/0001")
                .containsEntry("issuedOn", "2026-12-26").containsEntry("dueOn", "2027-01-10");
        assertThat(number(snapshot.get("gstRate"))).isEqualTo(18);
        assertThat(number(snapshot.get("quotationVersion"))).as("the accepted version that was invoiced").isEqualTo(2);
        assertThat(snapshot.get("orderNumber")).isNotNull();

        assertThat(quotationStatus(id)).isEqualTo("INVOICED");
        assertThat(quotationVersion(id)).isEqualTo(3);

        var events = jdbc.sql("""
                SELECT event_key, aggregate_type, aggregate_id, school_id, payload::text AS payload FROM tenant_school.outbox_events
                WHERE event_type = 'catalog-order.invoice-issued.v1'
                """).query().listOfRows();
        assertThat(events).singleElement().satisfies(event -> {
            assertThat(event.get("event_key")).isEqualTo("CatalogOrderInvoiceIssued:" + id);
            assertThat(event.get("aggregate_type")).isEqualTo("CatalogOrder");
            assertThat(event.get("aggregate_id")).isEqualTo(id);
            assertThat(number(event.get("school_id"))).isEqualTo(1);
            var payload = JSON.readValue(String.valueOf(event.get("payload")), new TypeReference<Map<String, Object>>() {});
            assertThat(payload).containsOnlyKeys("orderId", "schoolId", "invoiceId", "invoiceNumber", "grandTotalPaise", "gstTotalPaise", "actorId");
            assertThat(payload).containsEntry("orderId", id).containsEntry("invoiceId", issued.get("id"))
                    .containsEntry("invoiceNumber", "CK/2026-27/0001");
            assertThat(number(payload.get("schoolId"))).isEqualTo(1);
            assertThat(number(payload.get("grandTotalPaise"))).isEqualTo(GRAND);
            assertThat(number(payload.get("gstTotalPaise"))).isEqualTo(GST);
            assertThat(number(payload.get("actorId"))).isEqualTo(OPERATOR);
        });

        // The quotation view carries the summary, and the next steps follow from it.
        var view = tx(() -> quotations.view(id));
        assertThat(map(view.get("invoice"))).containsOnlyKeys("id", "invoiceNumber", "issuedOn", "dueOn", "grandTotalPaise", "paymentStatus")
                .containsEntry("id", issued.get("id")).containsEntry("invoiceNumber", "CK/2026-27/0001")
                .containsEntry("paymentStatus", "AWAITING_PAYMENT");
        assertThat(map(view.get("capabilities"))).containsEntry("issueInvoice", false).containsEntry("downloadInvoice", true)
                .containsEntry("markPaid", true).containsEntry("reopen", false).containsEntry("edit", false);

        // One invoice per order: a second issue is a 409 and burns no number.
        assertThat(refusal(() -> invoices.issue(id, 3L))).isEqualTo(409);
        assertThat(invoiceCount()).isEqualTo(1);
        assertThat(counter("2026-27")).isEqualTo(1);
    }

    @Test
    void refusesUnlessAccepted() {
        operator();
        String none = placed("FLEX");
        operator();
        assertThat(refusal(() -> invoices.issue(none, 1L))).as("no quotation").isEqualTo(404);

        String draft = placed("FLIERS");
        operator();
        tx(() -> { quotations.save(draft, body(null)); return null; });
        assertThat(refusal(() -> invoices.issue(draft, 1L))).as("draft").isEqualTo(409);
        assertThat(map(tx(() -> quotations.view(draft)).get("capabilities"))).containsEntry("issueInvoice", false);

        staff();
        tx(() -> { quotations.send(draft, 1L); return null; });
        operator();
        assertThat(refusal(() -> invoices.issue(draft, 2L))).as("sent").isEqualTo(409);
        assertThat(map(tx(() -> quotations.view(draft)).get("capabilities"))).containsEntry("issueInvoice", false);

        // Accepted but issued from a stale screen: 409.
        staff();
        tx(() -> { quotations.accept(draft, 2L, null); return null; });
        operator();
        assertThat(refusal(() -> invoices.issue(draft, 2L))).as("stale version").isEqualTo(409);

        // Accepted on an order cancelled since: closed, 409.
        String cancelled = accepted("STANDEES");
        jdbc.sql("UPDATE catalog.catalog_orders SET status = 'CANCELLED' WHERE id = :id").param("id", cancelled).update();
        operator();
        assertThat(refusal(() -> invoices.issue(cancelled, 2L))).as("cancelled order").isEqualTo(409);
        assertThat(map(tx(() -> quotations.view(cancelled)).get("capabilities"))).containsEntry("issueInvoice", false);

        // Other categories have no quotation to invoice.
        assertThat(refusal(() -> invoices.issue("CK-NOPE", 1L))).isEqualTo(404);

        assertThat(invoiceCount()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.invoice_number_counters").query(Long.class).single())
                .as("a refused issue burns no number").isZero();
        assertThat(quotationStatus(draft)).isEqualTo("ACCEPTED");
    }

    /** Two Operator Superadmins press Generate invoice together: one invoice, one number; the other is refused with 409. */
    @Test
    void concurrentIssueCreatesOneInvoice() throws Exception {
        String id = accepted("CERTIFICATES");
        CountDownLatch firstIssued = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);

        var threads = java.util.concurrent.Executors.newFixedThreadPool(2);
        CompletableFuture<Object> first = CompletableFuture.supplyAsync(() -> asOperator(() -> tx(() -> {
            var result = invoices.issue(id, 2L);
            firstIssued.countDown();
            // Hold this transaction open until the second one is blocked on the lock it took.
            await(secondStarted);
            waitForLockWaiter();
            return result;
        })), threads);
        CompletableFuture<Object> second = CompletableFuture.supplyAsync(() -> asOperator(() -> {
            await(firstIssued);
            secondStarted.countDown();
            return tx(() -> invoices.issue(id, 2L));
        }), threads);

        Set<Object> outcomes = new HashSet<>();
        try {
            for (var future : List.of(first, second)) outcomes.add(outcome(future));
        } finally {
            threads.shutdownNow();
        }
        // The loser waited for the winner's lock and then found the quotation invoiced (not the unique-key backstop).
        assertThat(outcomes).containsExactlyInAnyOrder("issued", "409 This order already has an invoice");
        assertThat(invoiceCount()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(DISTINCT invoice_number) FROM catalog.order_invoices").query(Long.class).single()).isEqualTo(1);
        assertThat(counter("2026-27")).as("the refused issue burned no number").isEqualTo(1);
        assertThat(quotationStatus(id)).isEqualTo("INVOICED");
        assertThat(jdbc.sql("SELECT count(*) FROM tenant_school.outbox_events WHERE event_type = 'catalog-order.invoice-issued.v1'")
                .query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void onlyOperatorSuperadminIssues() {
        String id = accepted("BILLBOOKS");

        // Superadmin, even holding invoice:create (identity seeds give it to SUPERADMIN), is refused: the role decides.
        TenantContext.set(new TenantContext(99L, "superadmin@example.test", "SUPERADMIN", null, null, Set.of(),
                with(SuperadminOrderTestPermissions.ALL, "invoice:create", "invoice:read")));
        assertThat(refusal(() -> invoices.issue(id, 2L))).isEqualTo(403);
        assertThat(map(tx(() -> quotations.view(id)).get("capabilities"))).containsEntry("issueInvoice", false);
        assertThat(refusal(() -> invoices.sellerProfile())).isEqualTo(403);
        assertThat(refusal(() -> invoices.updateSellerProfile(seller(1L)))).isEqualTo(403);

        // A school admin holding invoice:create is refused too.
        TenantContext.set(new TenantContext(7L, "admin@school.test", "ADMIN", 1L, null, Set.of(),
                Set.of("order:read", "order:approve", "invoice:create", "invoice:read")));
        assertThat(refusal(() -> invoices.issue(id, 2L))).isEqualTo(403);
        assertThat(map(tx(() -> quotations.view(id)).get("capabilities"))).containsEntry("issueInvoice", false);

        // Operator Superadmin without invoice:create cannot issue.
        TenantContext.set(new TenantContext(OPERATOR, "operator@custoking.test", "OPERATOR_SUPERADMIN", null, null, Set.of(),
                without(OperatorAdminTestPermissions.ALL, "invoice:create")));
        assertThat(refusal(() -> invoices.issue(id, 2L))).isEqualTo(403);
        assertThat(map(tx(() -> quotations.view(id)).get("capabilities"))).containsEntry("issueInvoice", false);
        assertThat(invoiceCount()).isZero();

        operator();
        tx(() -> invoices.issue(id, 2L));
        assertThat(invoiceCount()).isEqualTo(1);
    }

    @Test
    void reopenRefusedOnceInvoiced() {
        String id = accepted("FLIERS");
        operator();
        tx(() -> invoices.issue(id, 2L));

        operator();
        assertThat(refusal(() -> quotations.reopen(id, 3L))).isEqualTo(409);
        assertThat(refusal(() -> quotations.save(id, body(3L)))).isEqualTo(409);
        assertThat(refusal(() -> quotations.accept(id, 3L, null))).isEqualTo(409);
        operator();
        assertThat(refusal(() -> quotations.reopen(id, 3L))).isEqualTo(409);
        assertThat(map(tx(() -> quotations.view(id)).get("capabilities"))).containsEntry("reopen", false).containsEntry("edit", false);
        assertThat(quotationStatus(id)).isEqualTo("INVOICED");
        assertThat(quotationVersion(id)).isEqualTo(3);
        assertThat(order(id).get("total_amount")).as("the agreed total stays on the order").isEqualTo(GRAND);
    }

    /** Even by SQL as the school-core runtime role, only the payment fields of an issued invoice can change. */
    @Test
    void invoiceRowIsFrozen() {
        String id = accepted("FLEX");
        operator();
        tx(() -> invoices.issue(id, 2L));

        var runtime = new SingleConnectionDataSource(pg.getJdbcUrl(), "ims_school_core_rt", "ims_school_core_rt", true);
        try {
            var client = JdbcClient.create(runtime);
            client.sql("SELECT set_config('app.current_school_id', '1', false), set_config('app.bypass_rls', 'off', false)").query().singleRow();
            assertThat(client.sql("SELECT count(*) FROM catalog.order_invoices WHERE order_id = :id").param("id", id)
                    .query(Long.class).single()).as("the runtime role sees the school's invoice").isEqualTo(1);
            assertThatThrownBy(() -> client.sql("UPDATE catalog.order_invoices SET grand_total_paise = 1 WHERE order_id = :id")
                    .param("id", id).update()).hasMessageContaining("order invoices are frozen");
            assertThatThrownBy(() -> client.sql("UPDATE catalog.order_invoices SET snapshot = '{}'::jsonb WHERE order_id = :id")
                    .param("id", id).update()).hasMessageContaining("order invoices are frozen");
            assertThatThrownBy(() -> client.sql("UPDATE catalog.order_invoices SET due_on = due_on + 30 WHERE order_id = :id")
                    .param("id", id).update()).hasMessageContaining("order invoices are frozen");
            assertThatThrownBy(() -> client.sql("DELETE FROM catalog.order_invoices WHERE order_id = :id").param("id", id).update())
                    .isInstanceOf(RuntimeException.class);
            assertThat(client.sql("UPDATE catalog.order_invoices SET payment_status = 'PAID', paid_at = now(), paid_by = 1 WHERE order_id = :id")
                    .param("id", id).update()).as("payment fields alone may change").isEqualTo(1);
        } finally {
            runtime.destroy();
        }
        var row = invoiceRow(id);
        assertThat(number(row.get("grand_total_paise"))).isEqualTo(GRAND);
        assertThat(String.valueOf(row.get("due_on"))).isEqualTo("2027-01-10");
        assertThat(snapshot(id)).containsEntry("invoiceNumber", "CK/2026-27/0001");
    }

    @Test
    void paymentStatusUpdates() {
        String id = accepted("NOTEBOOKS");
        operator();
        String invoiceId = String.valueOf(tx(() -> invoices.issue(id, 2L)).get("id"));
        Instant later = Instant.parse("2027-01-05T09:30:00Z");
        var payments = service(Clock.fixed(later, ZoneOffset.UTC));

        var paid = tx(() -> payments.setPaymentStatus(invoiceId, "PAID"));
        assertThat(paid).containsEntry("id", invoiceId).containsEntry("paymentStatus", "PAID").containsEntry("paidAt", later.toString());
        assertThat(number(paid.get("paidBy"))).isEqualTo(OPERATOR);
        var row = invoiceRow(id);
        assertThat(row.get("payment_status")).isEqualTo("PAID");
        assertThat(((java.sql.Timestamp) row.get("paid_at")).toInstant()).isEqualTo(later);
        assertThat(number(row.get("paid_by"))).isEqualTo(OPERATOR);
        assertThat(map(tx(() -> quotations.view(id)).get("invoice"))).containsEntry("paymentStatus", "PAID");

        // Setting the same status again changes nothing and returns the current state.
        var again = tx(() -> service(Clock.fixed(later.plusSeconds(3600), ZoneOffset.UTC)).setPaymentStatus(invoiceId, "PAID"));
        assertThat(again).containsEntry("paymentStatus", "PAID").containsEntry("paidAt", later.toString());

        // Back to awaiting payment clears who paid and when.
        var awaiting = tx(() -> payments.setPaymentStatus(invoiceId, "AWAITING_PAYMENT"));
        assertThat(awaiting).containsEntry("paymentStatus", "AWAITING_PAYMENT");
        assertThat(awaiting.get("paidAt")).isNull();
        assertThat(awaiting.get("paidBy")).isNull();
        row = invoiceRow(id);
        assertThat(row.get("paid_at")).isNull();
        assertThat(row.get("paid_by")).isNull();

        assertThat(refusal(() -> payments.setPaymentStatus(invoiceId, "CANCELLED"))).isEqualTo(400);
        assertThat(refusal(() -> payments.setPaymentStatus(invoiceId, null))).isEqualTo(400);
        assertThat(refusal(() -> payments.setPaymentStatus("00000000-0000-0000-0000-000000000000", "PAID"))).isEqualTo(404);
        assertThat(refusal(() -> payments.setPaymentStatus("not-a-uuid", "PAID"))).isEqualTo(404);

        staff();
        assertThat(refusal(() -> payments.setPaymentStatus(invoiceId, "PAID"))).as("Superadmin").isEqualTo(403);
        schoolAdmin(1);
        assertThat(refusal(() -> payments.setPaymentStatus(invoiceId, "PAID"))).as("the school").isEqualTo(403);
        assertThat(invoiceRow(id).get("payment_status")).isEqualTo("AWAITING_PAYMENT");
    }

    @Test
    void schoolSeesOwnInvoiceSummaryOnly() {
        String id = accepted("FLIERS");
        String notInvoiced = accepted("FLEX");
        operator();
        var issued = tx(() -> invoices.issue(id, 2L));

        schoolAdmin(1);
        var view = tx(() -> quotations.view(id));
        assertThat(map(view.get("invoice"))).containsOnlyKeys("id", "invoiceNumber", "issuedOn", "dueOn", "grandTotalPaise", "paymentStatus")
                .containsEntry("id", issued.get("id")).containsEntry("invoiceNumber", "CK/2026-27/0001")
                .containsEntry("issuedOn", "2026-12-26").containsEntry("dueOn", "2027-01-10").containsEntry("paymentStatus", "AWAITING_PAYMENT");
        assertThat(map(view.get("capabilities"))).containsEntry("downloadInvoice", true).containsEntry("issueInvoice", false)
                .containsEntry("markPaid", false);
        assertThat(tx(() -> quotations.view(notInvoiced)).get("invoice")).isNull();
        assertThat(map(tx(() -> quotations.view(notInvoiced)).get("capabilities"))).containsEntry("downloadInvoice", false);

        // An accountant of the school reads the order, so may download its invoice too.
        TenantContext.set(new TenantContext(8L, "accounts@school.test", "ACCOUNTANT", 1L, null, Set.of(), Set.of("order:read")));
        assertThat(map(tx(() -> quotations.view(id)).get("capabilities"))).containsEntry("downloadInvoice", true);

        // Another school sees nothing of it.
        schoolAdmin(2);
        assertThat(refusal(() -> quotations.view(id))).isIn(403, 404);

        // Staff other than Operator Superadmin may not download the invoice.
        staff();
        assertThat(map(tx(() -> quotations.view(id)).get("capabilities"))).containsEntry("downloadInvoice", false)
                .containsEntry("markPaid", false).containsEntry("issueInvoice", false);
    }

    @Test
    void sellerProfileVersioned() {
        operator();
        var initial = tx(() -> invoices.sellerProfile());
        assertThat(initial).containsEntry("name", "Custoking").containsEntry("gstin", "").containsEntry("terms", defaultTerms);
        assertThat(number(initial.get("defaultDueDays"))).isEqualTo(15);
        assertThat(number(initial.get("version"))).isEqualTo(1);

        String first = accepted("FLIERS");
        operator();
        tx(() -> invoices.issue(first, 2L));

        var update = seller(1L);
        var saved = tx(() -> invoices.updateSellerProfile(update));
        assertThat(saved).containsEntry("name", "Custoking Prints").containsEntry("gstin", "27ABCDE1234F1Z5").containsEntry("pan", "ABCDE1234F")
                .containsEntry("bankIfsc", "HDFC0001234").containsEntry("stateCode", "27").containsEntry("addressLine2", "");
        assertThat(number(saved.get("version"))).isEqualTo(2);
        assertThat(number(saved.get("defaultDueDays"))).isEqualTo(30);
        assertThat(number(saved.get("updatedBy"))).isEqualTo(OPERATOR);
        assertThat(tx(() -> invoices.sellerProfile())).containsEntry("name", "Custoking Prints");

        // A second operator saving from the version they loaded is refused, and nothing changes.
        var stale = seller(1L);
        stale.put("name", "Someone else");
        assertThat(refusal(() -> invoices.updateSellerProfile(stale))).isEqualTo(409);
        assertThat(tx(() -> invoices.sellerProfile())).containsEntry("name", "Custoking Prints");

        // Invalid values are 400s with the field's message.
        for (var invalid : List.<Map.Entry<String, Object>>of(Map.entry("gstin", "27ABCDE1234F1X5"), Map.entry("pan", "ABCD1234F"),
                Map.entry("bankIfsc", "HDFC1001234"), Map.entry("defaultDueDays", 0), Map.entry("defaultDueDays", 366),
                Map.entry("defaultDueDays", "30"), Map.entry("name", ""), Map.entry("name", "x".repeat(201)),
                Map.entry("stateCode", "275"), Map.entry("terms", "x".repeat(2001)), Map.entry("bankAccountNumber", 12345))) {
            var body = seller(2L);
            body.put(invalid.getKey(), invalid.getValue());
            assertThat(refusal(() -> invoices.updateSellerProfile(body))).as(invalid.toString()).isEqualTo(400);
        }
        var noVersion = seller(null);
        assertThat(refusal(() -> invoices.updateSellerProfile(noVersion))).isEqualTo(400);
        assertThat(number(tx(() -> invoices.sellerProfile()).get("version"))).isEqualTo(2);

        // The earlier invoice keeps the seller details it was issued with; the next one takes the new details and due days.
        assertThat(map(snapshot(first).get("seller"))).containsEntry("name", "Custoking").containsEntry("gstin", "");
        String second = accepted("FLEX");
        operator();
        var next = tx(() -> invoices.issue(second, 2L));
        assertThat(next).containsEntry("dueOn", "2027-01-25");
        assertThat(map(snapshot(second).get("seller"))).containsEntry("name", "Custoking Prints").containsEntry("gstin", "27ABCDE1234F1Z5");

        // Reading the seller details needs invoice:read.
        TenantContext.set(new TenantContext(OPERATOR, "operator@custoking.test", "OPERATOR_SUPERADMIN", null, null, Set.of(),
                without(OperatorAdminTestPermissions.ALL, "invoice:read")));
        assertThat(refusal(() -> invoices.sellerProfile())).isEqualTo(403);
        TenantContext.set(new TenantContext(OPERATOR, "operator@custoking.test", "OPERATOR_SUPERADMIN", null, null, Set.of(),
                without(OperatorAdminTestPermissions.ALL, "invoice:create")));
        assertThat(refusal(() -> invoices.updateSellerProfile(seller(2L)))).isEqualTo(403);
    }

    /** The number follows the Indian date: 31 March 23:50 IST is the old year, 1 April 00:10 IST starts the new one at 0001. */
    @Test
    void numbersRestartPerFinancialYear() {
        String a = accepted("FLIERS");
        String b = accepted("FLEX");
        String c = accepted("STANDEES");
        operator();
        var lastEvening = service(Clock.fixed(Instant.parse("2027-03-31T18:20:00Z"), ZoneOffset.UTC));
        var firstMorning = service(Clock.fixed(Instant.parse("2027-03-31T18:40:00Z"), ZoneOffset.UTC));

        var first = tx(() -> lastEvening.issue(a, 2L));
        var second = tx(() -> lastEvening.issue(b, 2L));
        var third = tx(() -> firstMorning.issue(c, 2L));

        assertThat(first).containsEntry("invoiceNumber", "CK/2026-27/0001").containsEntry("issuedOn", "2027-03-31")
                .containsEntry("dueOn", "2027-04-15");
        assertThat(second).containsEntry("invoiceNumber", "CK/2026-27/0002");
        assertThat(third).containsEntry("invoiceNumber", "CK/2027-28/0001").containsEntry("issuedOn", "2027-04-01")
                .containsEntry("dueOn", "2027-04-16");
        assertThat(invoiceRow(c).get("financial_year")).isEqualTo("2027-28");
        assertThat(number(invoiceRow(c).get("sequence_no"))).isEqualTo(1);
        assertThat(counter("2026-27")).isEqualTo(2);
        assertThat(counter("2027-28")).isEqualTo(1);
    }

    /** Seller details edited after issue do not reach an issued invoice: its PDF prints the details frozen at issue. */
    @Test
    void invoiceKeepsSellerSnapshot() throws Exception {
        String id = accepted("FLIERS");
        operator();
        tx(() -> invoices.issue(id, 2L));
        tx(() -> invoices.updateSellerProfile(seller(1L)));
        assertThat(tx(() -> invoices.sellerProfile())).containsEntry("name", "Custoking Prints");

        var file = invoices.pdf(id);
        assertThat(file.name()).isEqualTo("CK/2026-27/0001");
        String text = pdfText(file.bytes());
        assertThat(text).contains("TAXINVOICE", "CK/2026-27/0001", "GSTIN:—", "PAN:—", "₹3,286.00", "SchoolA(SCA)");
        assertThat(text).doesNotContain("CustokingPrints").doesNotContain("27ABCDE1234F1Z5").doesNotContain("HDFC");

        // The school's own users may download it; Superadmin and other schools may not; an order without one is a 404.
        schoolAdmin(1);
        assertThat(invoices.pdf(id).bytes()).isNotEmpty();
        TenantContext.set(new TenantContext(8L, "accounts@school.test", "ACCOUNTANT", 1L, null, Set.of(), Set.of("order:read")));
        assertThat(invoices.pdf(id).bytes()).isNotEmpty();
        staff();
        assertThat(pdfRefusal(() -> invoices.pdf(id))).as("Superadmin").isEqualTo(403);
        schoolAdmin(2);
        assertThat(pdfRefusal(() -> invoices.pdf(id))).as("another school").isIn(403, 404);
        String notInvoiced = accepted("FLEX");
        schoolAdmin(1);
        assertThat(pdfRefusal(() -> invoices.pdf(notInvoiced))).as("no invoice yet").isEqualTo(404);
        assertThatThrownBy(() -> tx(() -> invoices.pdf(id))).as("never inside a transaction").isInstanceOf(IllegalStateException.class);
    }

    /** The Invoices screen's list (newest first, bounded) and statistics, whose month is the Indian one. */
    @Test
    void listsNewestFirstAndStatsUseTheIndianMonth() {
        String a = accepted("FLIERS");
        String b = accepted("FLEX");
        String c = accepted("STANDEES");
        operator();
        // 30 November 23:30 IST twice, then 1 December 00:30 IST (still 30 November in UTC).
        var november = service(Clock.fixed(Instant.parse("2026-11-30T18:00:00Z"), ZoneOffset.UTC));
        var december = service(Clock.fixed(Instant.parse("2026-11-30T19:00:00Z"), ZoneOffset.UTC));
        tx(() -> november.issue(a, 2L));
        tx(() -> november.issue(b, 2L));
        var newest = tx(() -> december.issue(c, 2L));

        var listed = tx(() -> invoices.list(100));
        assertThat(listed).extracting(row -> row.get("invoiceNumber"))
                .containsExactly("CK/2026-27/0003", "CK/2026-27/0002", "CK/2026-27/0001");
        assertThat(listed.get(0)).containsOnlyKeys("id", "invoiceNumber", "orderId", "orderNumber", "schoolId", "schoolName", "issuedOn",
                        "dueOn", "grandTotalPaise", "gstTotalPaise", "paymentStatus", "paidAt")
                .containsEntry("id", newest.get("id")).containsEntry("orderId", c).containsEntry("schoolName", "School A")
                .containsEntry("issuedOn", "2026-12-01").containsEntry("dueOn", "2026-12-16").containsEntry("paymentStatus", "AWAITING_PAYMENT");
        assertThat(listed.get(0).get("orderNumber")).isEqualTo(snapshot(c).get("orderNumber")).isNotNull();
        assertThat(number(listed.get(0).get("schoolId"))).isEqualTo(1);
        assertThat(number(listed.get(0).get("grandTotalPaise"))).isEqualTo(GRAND);
        assertThat(number(listed.get(0).get("gstTotalPaise"))).isEqualTo(GST);
        assertThat(listed.get(0).get("paidAt")).isNull();
        assertThat(tx(() -> invoices.list(2))).extracting(row -> row.get("invoiceNumber")).containsExactly("CK/2026-27/0003", "CK/2026-27/0002");
        assertThat(tx(() -> invoices.list(0))).as("at least one").hasSize(1);

        tx(() -> invoices.setPaymentStatus(String.valueOf(newest.get("id")), "PAID"));
        // In India it is already December, so one invoice was issued this month (in UTC it would still be November's two).
        var stats = tx(() -> december.stats());
        assertThat(stats).containsOnlyKeys("count", "totalPaise", "paidPaise", "awaitingPaise", "issuedThisMonth");
        assertThat(number(stats.get("count"))).isEqualTo(3);
        assertThat(number(stats.get("totalPaise"))).isEqualTo(3 * GRAND);
        assertThat(number(stats.get("paidPaise"))).isEqualTo(GRAND);
        assertThat(number(stats.get("awaitingPaise"))).isEqualTo(2 * GRAND);
        assertThat(number(stats.get("issuedThisMonth"))).isEqualTo(1);
        assertThat(number(tx(() -> november.stats()).get("issuedThisMonth"))).as("30 November in India").isEqualTo(2);

        // Only Operator Superadmin with invoice:read sees the list and the statistics.
        staff();
        assertThat(refusal(() -> invoices.list(100))).as("Superadmin").isEqualTo(403);
        assertThat(refusal(() -> invoices.stats())).as("Superadmin").isEqualTo(403);
        schoolAdmin(1);
        assertThat(refusal(() -> invoices.list(100))).as("the school").isEqualTo(403);
        TenantContext.set(new TenantContext(OPERATOR, "operator@custoking.test", "OPERATOR_SUPERADMIN", null, null, Set.of(),
                without(OperatorAdminTestPermissions.ALL, "invoice:read")));
        assertThat(refusal(() -> invoices.stats())).isEqualTo(403);
    }

    /**
     * The snapshot is frozen, so an invoice whose text the fonts cannot draw could never be downloaded: issue refuses it before a
     * number is taken, names the field, and says how to fix it. After the quotation is reopened and corrected it issues as 0001.
     */
    @Test
    void refusesAnInvoiceItCouldNotPrint() {
        String id = placedAt(1, "FLIERS");
        operator();
        var withEmoji = body(null);
        withEmoji.put("notes", "Thank you \uD83D\uDE00");
        tx(() -> { quotations.save(id, withEmoji); return null; });
        tx(() -> { quotations.accept(id, 1L, null); return null; });
        operator();

        var refused = refusedWith(() -> invoices.issue(id, 2L));
        assertThat(refused.getStatusCode().value()).isEqualTo(400);
        assertThat(refused.getReason()).isEqualTo(
                "The invoice cannot print a character in the notes. Reopen and edit the quotation, then accept and issue again.");
        assertThat(invoiceCount()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.invoice_number_counters").query(Long.class).single())
                .as("no number is used up").isZero();
        assertThat(quotationStatus(id)).isEqualTo("ACCEPTED");
        assertThat(jdbc.sql("SELECT count(*) FROM tenant_school.outbox_events WHERE event_type = 'catalog-order.invoice-issued.v1'")
                .query(Long.class).single()).isZero();

        // A line description is named by its line.
        String other = placedAt(1, "FLEX");
        operator();
        var badLine = body(null);
        badLine.put("lines", List.of(Map.of("description", "Flex banner", "quantity", 1, "ratePaise", 50_000),
                Map.of("description", "Banner \uD83C\uDF89", "quantity", 2, "ratePaise", 1_000)));
        tx(() -> { quotations.save(other, badLine); return null; });
        tx(() -> { quotations.accept(other, 1L, null); return null; });
        operator();
        assertThat(refusedWith(() -> invoices.issue(other, 2L)).getReason()).startsWith("The invoice cannot print a character in line 2.");

        // Reopened, corrected and accepted again, the first quotation issues with the year's first number.
        operator();
        tx(() -> { quotations.reopen(id, 2L); return null; });
        tx(() -> { quotations.save(id, body(quotationVersion(id))); return null; });
        tx(() -> { quotations.accept(id, quotationVersion(id), null); return null; });
        operator();
        assertThat(tx(() -> invoices.issue(id, quotationVersion(id)))).containsEntry("invoiceNumber", "CK/2026-27/0001");
        assertThat(invoices.pdf(id).bytes()).isNotEmpty();
    }

    /** Seller details the invoice fonts cannot draw are refused when saved, naming the field, so no invoice inherits them. */
    @Test
    void sellerDetailsTheInvoiceCannotPrintAreRefused() {
        operator();
        var update = seller(1L);
        update.put("terms", "Payment within 30 days \uD83D\uDE4F");
        var refused = refusedWith(() -> invoices.updateSellerProfile(update));
        assertThat(refused.getStatusCode().value()).isEqualTo(400);
        assertThat(refused.getReason()).isEqualTo("terms has a character the invoice cannot print");
        var name = seller(1L);
        name.put("name", "Custoking \uD83D\uDE00");
        assertThat(refusedWith(() -> invoices.updateSellerProfile(name)).getReason()).isEqualTo("name has a character the invoice cannot print");
        assertThat(number(tx(() -> invoices.sellerProfile()).get("version"))).as("nothing saved").isEqualTo(1);
        // Indian scripts and the rupee sign print, so they are accepted.
        var indian = seller(1L);
        indian.put("addressLine2", "पुणे, महाराष्ट्र ₹");
        assertThat(tx(() -> invoices.updateSellerProfile(indian))).containsEntry("addressLine2", "पुणे, महाराष्ट्र ₹");
    }

    /**
     * A field taller than a PDF page would also leave a frozen invoice nobody can download, so issue renders the invoice before a
     * number is taken and refuses it, naming the field when leaving out the seller's terms or the notes makes it fit. The terms are
     * written straight into the table (as details saved before the save-time check could be), since saving them is now refused.
     */
    @Test
    void refusesAnInvoiceThatWouldNotFitThePage() {
        String id = accepted("FLIERS");
        jdbc.sql("UPDATE catalog.invoice_seller_profile SET terms = :terms WHERE id = 1").param("terms", manyLines("Term", 70)).update();
        operator();

        var refused = refusedWith(() -> invoices.issue(id, 2L));
        assertThat(refused.getStatusCode().value()).isEqualTo(400);
        assertThat(refused.getReason()).isEqualTo("The invoice would not fit a field on the PDF page (the seller's terms). "
                + "Shorten the seller's terms, then issue the invoice again.");
        assertThat(invoiceCount()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.invoice_number_counters").query(Long.class).single())
                .as("no number is used up").isZero();
        assertThat(quotationStatus(id)).isEqualTo("ACCEPTED");
        assertThat(jdbc.sql("SELECT count(*) FROM tenant_school.outbox_events WHERE event_type = 'catalog-order.invoice-issued.v1'")
                .query(Long.class).single()).isZero();

        // Notes of as many lines: with the long terms as well neither alone is the cause; with the terms shortened, the notes are.
        String other = placedAt(1, "FLEX");
        operator();
        var longNotes = body(null);
        longNotes.put("notes", manyLines("Note", 70));
        tx(() -> { quotations.save(other, longNotes); return null; });
        tx(() -> { quotations.accept(other, 1L, null); return null; });
        operator();
        assertThat(refusedWith(() -> invoices.issue(other, 2L)).getReason()).isEqualTo("The invoice would not fit a field on the PDF page "
                + "(notes or terms). Reopen and edit the quotation, or shorten the seller's terms, then issue again.");
        jdbc.sql("UPDATE catalog.invoice_seller_profile SET terms = :terms WHERE id = 1").param("terms", defaultTerms).update();
        assertThat(refusedWith(() -> invoices.issue(other, 2L)).getReason()).isEqualTo("The invoice would not fit a field on the PDF page "
                + "(the notes). Reopen and edit the quotation, then accept and issue again.");
        assertThat(invoiceCount()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.invoice_number_counters").query(Long.class).single()).isZero();

        // With the terms shortened, the first quotation issues with the year's first number, and its PDF downloads.
        assertThat(tx(() -> invoices.issue(id, 2L))).containsEntry("invoiceNumber", "CK/2026-27/0001");
        assertThat(invoices.pdf(id).bytes()).isNotEmpty();
    }

    /** Seller terms too tall for the invoice's PDF page are refused when saved, so no invoice issued afterwards inherits them. */
    @Test
    void sellerTermsThatCannotFitAreRefused() {
        operator();
        var update = seller(1L);
        update.put("terms", manyLines("Term", 70));
        var refused = refusedWith(() -> invoices.updateSellerProfile(update));
        assertThat(refused.getStatusCode().value()).isEqualTo(400);
        assertThat(refused.getReason()).isEqualTo("terms do not fit on the invoice PDF page; use fewer or shorter lines");
        var stored = tx(() -> invoices.sellerProfile());
        assertThat(number(stored.get("version"))).as("nothing saved").isEqualTo(1);
        assertThat(stored).containsEntry("name", "Custoking").containsEntry("terms", defaultTerms);

        // Terms that fit the page, one per line, are saved.
        update.put("terms", manyLines("Term", 20));
        var saved = tx(() -> invoices.updateSellerProfile(update));
        assertThat(saved).containsEntry("terms", manyLines("Term", 20));
        assertThat(number(saved.get("version"))).isEqualTo(2);
    }

    /** The number counter commits with the issue or not at all, so taking a number outside a transaction is refused. */
    @Test
    void invoiceNumbersAreTakenOnlyInsideATransaction() {
        var repository = new CatalogOrderInvoiceRepository(jdbc);
        assertThatThrownBy(() -> repository.nextSequence("2026-27")).isInstanceOf(IllegalStateException.class)
                .hasMessage("An invoice number must be taken inside the issuing transaction");
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.invoice_number_counters").query(Long.class).single()).isZero();
        assertThat(tx(() -> repository.nextSequence("2026-27"))).isEqualTo(1);
    }

    // --- fixtures ---

    /** "Term 1." to "Term 70." for {@code manyLines("Term", 70)}: one printed line each, so 70 are more than a PDF page holds. */
    private static String manyLines(String word, int count) {
        var text = new StringBuilder();
        for (int line = 1; line <= count; line++) text.append(line > 1 ? "\n" : "").append(word).append(' ').append(line).append('.');
        return text.toString();
    }

    /** A quotation saved by staff (version 1) and accepted on the school's behalf (version 2). */
    private static String accepted(String category) {
        String id = placedAt(1, category);
        operator();
        tx(() -> { quotations.save(id, body(null)); return null; });
        tx(() -> { quotations.accept(id, 1L, null); return null; });
        return id;
    }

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

    private static Map<String, Object> seller(Long version) {
        var body = new LinkedHashMap<String, Object>();
        body.put("version", version);
        body.put("name", "  Custoking Prints ");
        body.put("addressLine1", "12 MG Road, Pune");
        body.put("addressLine2", "");
        body.put("gstin", "27abcde1234f1z5");
        body.put("pan", "abcde1234f");
        body.put("stateName", "Maharashtra");
        body.put("stateCode", "27");
        body.put("contactPhone", "+91 20 1234 5678");
        body.put("contactEmail", "accounts@custoking.test");
        body.put("bankName", "HDFC Bank");
        body.put("bankAccountNumber", "50100012345678");
        body.put("bankIfsc", "hdfc0001234");
        body.put("defaultDueDays", 30);
        body.put("terms", "Payment within 30 days.");
        return body;
    }

    private static String placed(String category) {
        return placedAt(1, category);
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

    private static Map<String, Object> order(String id) {
        return jdbc.sql("SELECT * FROM catalog.catalog_orders WHERE id = :id").param("id", id).query().singleRow();
    }

    private static Map<String, Object> invoiceRow(String orderId) {
        return jdbc.sql("SELECT * FROM catalog.order_invoices WHERE order_id = :id").param("id", orderId).query().singleRow();
    }

    private static Map<String, Object> snapshot(String orderId) {
        String text = jdbc.sql("SELECT snapshot::text FROM catalog.order_invoices WHERE order_id = :id").param("id", orderId)
                .query(String.class).single();
        return JSON.readValue(text, new TypeReference<Map<String, Object>>() {});
    }

    private static long invoiceCount() {
        return jdbc.sql("SELECT count(*) FROM catalog.order_invoices").query(Long.class).single();
    }

    private static long counter(String financialYear) {
        return jdbc.sql("SELECT last_sequence FROM catalog.invoice_number_counters WHERE financial_year = :fy").param("fy", financialYear)
                .query(Long.class).single();
    }

    private static String quotationStatus(String id) {
        return jdbc.sql("SELECT status FROM catalog.order_quotations WHERE order_id = :id").param("id", id).query(String.class).single();
    }

    private static long quotationVersion(String id) {
        return jdbc.sql("SELECT version FROM catalog.order_quotations WHERE order_id = :id").param("id", id).query(Long.class).single();
    }

    /** As {@link #refusal}, for the PDF, which must start outside a transaction. */
    private static int pdfRefusal(Runnable action) {
        try {
            action.run();
        } catch (ResponseStatusException refused) {
            return refused.getStatusCode().value();
        }
        throw new AssertionError("expected the call to be refused");
    }

    /** The PDF's text without whitespace: the shaping engine splits words with spaces when they are extracted. */
    private static String pdfText(byte[] pdf) throws Exception {
        var reader = new com.lowagie.text.pdf.PdfReader(pdf);
        try {
            var extractor = new com.lowagie.text.pdf.parser.PdfTextExtractor(reader);
            var all = new StringBuilder();
            for (int page = 1; page <= reader.getNumberOfPages(); page++) all.append(extractor.getTextFromPage(page));
            return all.toString().replace("\uFB01", "fi").replaceAll("\\s+", "");
        } finally {
            reader.close();
        }
    }

    /** The refusal a call ends in; fails when the call is not refused. */
    private static ResponseStatusException refusedWith(Runnable action) {
        try {
            tx(() -> { action.run(); return null; });
        } catch (ResponseStatusException refused) {
            return refused;
        }
        throw new AssertionError("expected the call to be refused");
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

    private static Object asOperator(Supplier<Object> work) {
        operator();
        try {
            return work.get();
        } finally {
            TenantContext.clear();
        }
    }

    /** "issued" for a successful issue, the HTTP status and reason for a refusal; anything else fails the test. */
    private static Object outcome(CompletableFuture<Object> future) throws Exception {
        try {
            future.get(60, TimeUnit.SECONDS);
            return "issued";
        } catch (java.util.concurrent.ExecutionException failed) {
            if (failed.getCause() instanceof ResponseStatusException refused) return refused.getStatusCode().value() + " " + refused.getReason();
            throw failed;
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) throw new AssertionError("timed out waiting for the other issue");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    /**
     * Waits until another session is blocked on a row lock, so the second issue really overlaps the first. Polled on its own
     * connection: inside the caller's transaction PostgreSQL would keep answering from the first activity snapshot.
     */
    private static void waitForLockWaiter() {
        var probe = JdbcClient.create(new DriverManagerDataSource(pg.getJdbcUrl(), "owner", "owner"));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            long waiting = probe.sql("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND datname = current_database()")
                    .query(Long.class).single();
            if (waiting > 0) return;
            try { Thread.sleep(50); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
        }
        throw new AssertionError("the second issue never waited for the first one's lock");
    }

    private static Set<String> with(Set<String> base, String... extra) {
        var all = new HashSet<>(base);
        all.addAll(List.of(extra));
        return all;
    }

    private static Set<String> without(Set<String> base, String... removed) {
        var all = new HashSet<>(base);
        List.of(removed).forEach(all::remove);
        return all;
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
        TenantContext.set(new TenantContext(99L, "superadmin@example.test", "SUPERADMIN", null, null, Set.of(),
                SuperadminOrderTestPermissions.ALL));
    }

    private static void operator() {
        TenantContext.set(new TenantContext(OPERATOR, "operator@custoking.test", "OPERATOR_SUPERADMIN", null, null, Set.of(),
                OperatorAdminTestPermissions.ALL));
    }
}
