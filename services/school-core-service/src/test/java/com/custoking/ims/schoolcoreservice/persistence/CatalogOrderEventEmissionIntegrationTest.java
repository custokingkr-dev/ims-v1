package com.custoking.ims.schoolcoreservice.persistence;

import com.custoking.ims.schoolcoreservice.outbox.OutboxWriter;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves catalog order mutations emit {@code catalog-order.upserted.v1} onto
 * tenant_school.outbox_events inside the same transaction (Reporting Decoupling SP4, mirrors
 * {@link ReferenceEventEmissionIntegrationTest}).
 */
class CatalogOrderEventEmissionIntegrationTest {

    static PostgreSQLContainer<?> PG;
    static DataSource dataSource;
    static JdbcClient jdbc;
    static CatalogReadRepository repo;

    @BeforeAll
    static void setUp() throws Exception {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker required");
        PG = new PostgreSQLContainer<>("postgres:16").withUsername("owner").withPassword("owner");
        PG.start();
        for (String schema : new String[] {"tenant_school", "catalog"}) {
            Flyway.configure()
                    .dataSource(PG.getJdbcUrl(), "owner", "owner")
                    .schemas(schema)
                    .defaultSchema(schema)
                    .locations("classpath:db/migration/" + schema)
                    .load()
                    .migrate();
        }
        dataSource = new DriverManagerDataSource(PG.getJdbcUrl(), "owner", "owner");
        jdbc = JdbcClient.create(dataSource);
        repo = new CatalogReadRepository(jdbc, new OutboxWriter(jdbc, new ObjectMapper(), "tenant_school"));
    }

    @AfterAll
    static void tearDown() {
        if (PG != null) PG.stop();
    }

    @BeforeEach
    void resetData() throws Exception {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            st.execute("DELETE FROM tenant_school.outbox_events");
            st.execute("DELETE FROM catalog.catalog_orders");
            st.execute("DELETE FROM tenant_school.schools");
            st.execute("""
                    INSERT INTO tenant_school.schools
                        (id, name, short_code, active, created_at)
                    VALUES (1, 'Test School', 'TS', true, now())
                    """);
        }
    }

    static long countOutbox() {
        return jdbc.sql("SELECT count(*) FROM tenant_school.outbox_events WHERE event_type = 'catalog-order.upserted.v1'").query(Long.class).single();
    }

    @Test
    void createOrderEmitsCatalogOrderUpsertedInSameTransaction() {
        Map<String, Object> request = Map.of(
                "schoolId", 1,
                "category", "STATIONERY",
                "subtotal", 1000,
                "gst", 180,
                "totalAmount", 1180,
                "status", "DRAFT");

        var created = repo.createOrder(request);

        List<String[]> rows = jdbc.sql("""
                SELECT event_type, event_key
                FROM tenant_school.outbox_events
                WHERE aggregate_type = 'CatalogOrder' AND aggregate_id = :id
                """)
                .param("id", created.id())
                .query((rs, n) -> new String[] {rs.getString("event_type"), rs.getString("event_key")})
                .list();

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)[0]).isEqualTo("catalog-order.upserted.v1");
        assertThat(rows.get(0)[1]).isEqualTo("CatalogOrderUpserted:" + created.id());
    }

    @Test
    void orderStatsExposesActiveDeliveredServiceAndTermSpend() {
        // Two active (placed, in-flight) orders — one of them a service category; one delivered
        // (DELIVERED); one draft (not placed); one approved-but-not-yet-delivered (still active).
        // termSpend excludes the draft.
        repo.createOrder(Map.of("schoolId", 1, "category", "STATIONERY", "totalAmount", 1180, "status", "PROCESSING"));
        repo.createOrder(Map.of("schoolId", 1, "category", "HOUSEKEEPING", "totalAmount", 5000, "status", "PROCESSING"));
        repo.createOrder(Map.of("schoolId", 1, "category", "UNIFORMS", "totalAmount", 2000, "status", "DELIVERED"));
        repo.createOrder(Map.of("schoolId", 1, "category", "STATIONERY", "totalAmount", 999, "status", "DRAFT"));
        repo.createOrder(Map.of("schoolId", 1, "category", "NOTEBOOKS", "totalAmount", 3000, "status", "APPROVED"));

        Map<String, Object> stats = repo.orderStats(1L);

        assertThat(((Number) stats.get("activeOrders")).longValue()).isEqualTo(3L);
        assertThat(((Number) stats.get("activeServices")).longValue()).isEqualTo(1L);
        assertThat(((Number) stats.get("deliveredCount")).longValue()).isEqualTo(1L);
        assertThat(((Number) stats.get("termSpend")).longValue()).isEqualTo(1180L + 5000L + 2000L + 3000L);
    }

    @Test
    void aNotebookIsActiveWhileItsTrackerRunsAndDeliveredWhenItEnds() {
        repo.createOrder(Map.of("schoolId", 1, "category", "NOTEBOOKS", "totalAmount", 0, "status", "PRINTING_PRESS"));
        repo.createOrder(Map.of("schoolId", 1, "category", "NOTEBOOKS", "totalAmount", 0, "status", "DELIVERY_INVOICING"));
        repo.createOrder(Map.of("schoolId", 1, "category", "NOTEBOOKS", "totalAmount", 0, "status", "COMPLETED"));

        Map<String, Object> stats = repo.orderStats(1L);

        assertThat(((Number) stats.get("activeOrders")).longValue()).isEqualTo(2L);
        assertThat(((Number) stats.get("deliveredCount")).longValue()).isEqualTo(1L);
        assertThat(((Number) repo.orderStats(null).get("deliveredCount")).longValue()).isEqualTo(1L);
    }

    @Test
    void markDeliveredMovesApprovedToDeliveredAndEmits() {
        var created = repo.createOrder(Map.of("schoolId", 1, "category", "STATIONERY",
                "totalAmount", 1180, "status", "APPROVED"));
        long before = countOutbox();

        var delivered = repo.markDelivered(created.id(), 42L);

        assertThat(delivered.status()).isEqualTo("DELIVERED");
        String status = jdbc.sql("SELECT status FROM catalog.catalog_orders WHERE id = :id")
                .param("id", created.id()).query(String.class).single();
        assertThat(status).isEqualTo("DELIVERED");
        Long deliveredBy = jdbc.sql("SELECT delivered_by FROM catalog.catalog_orders WHERE id = :id")
                .param("id", created.id()).query(Long.class).single();
        assertThat(deliveredBy).isEqualTo(42L);
        assertThat(countOutbox()).isEqualTo(before + 1);
    }

    @Test
    void markDeliveredRejectsNonApprovedOrder() {
        var created = repo.createOrder(Map.of("schoolId", 1, "category", "STATIONERY",
                "totalAmount", 1180, "status", "PROCESSING"));
        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                () -> repo.markDelivered(created.id(), 42L));
    }

    @Test
    void placeOrderEmitsAnotherCatalogOrderUpsertedEvent() {
        var created = repo.createOrder(Map.of(
                "schoolId", 1,
                "category", "STATIONERY",
                "subtotal", 1000,
                "gst", 180,
                "totalAmount", 1180,
                "status", "DRAFT"));
        long before = countOutbox();

        repo.placeOrder(created.id(), null);

        assertThat(countOutbox()).isEqualTo(before + 1);
        String latestType = jdbc.sql("""
                SELECT event_type FROM tenant_school.outbox_events
                WHERE aggregate_type = 'CatalogOrder' AND aggregate_id = :id AND event_type='catalog-order.upserted.v1'
                ORDER BY id DESC LIMIT 1
                """)
                .param("id", created.id())
                .query(String.class)
                .single();
        assertThat(latestType).isEqualTo("catalog-order.upserted.v1");
    }

    /** Design D11 and §3.6: the legacy placement mints the number too, and the event carries it with the item code. */
    @Test
    void aLegacyPlacementMintsTheOrderNumberAndTheEventCarriesIt() {
        var created = repo.createOrder(Map.of("schoolId", 1, "category", "NOTEBOOKS", "totalAmount", 0, "status", "DRAFT"));
        assertThat(created.orderNumber()).as("a draft has no number").isNull();

        var placed = repo.placeOrder(created.id(), 7L);

        assertThat(placed.orderNumber()).matches("NB-TS_IN-\\d{6}\\d{4}");
        assertThat(placed.itemCode()).isEqualTo("NB");
        var payload = jdbc.sql("""
                SELECT payload ->> 'orderNumber' || ' ' || (payload ->> 'itemCode') FROM tenant_school.outbox_events
                WHERE aggregate_id = :id AND event_type='catalog-order.upserted.v1' ORDER BY id DESC LIMIT 1
                """).param("id", created.id()).query(String.class).single();
        assertThat(payload).isEqualTo(placed.orderNumber() + " NB");

        var stationery = repo.createOrder(Map.of("schoolId", 1, "category", "STATIONERY", "totalAmount", 0, "status", "DRAFT"));
        assertThat(repo.placeOrder(stationery.id(), 7L).orderNumber()).as("a category without a code").isNull();
    }

    /**
     * The repository still creates a legacy order in the status it is given (the controllers always ask for DRAFT). An order
     * created already placed is numbered when it is created, as a placement is, and the event carries the number: catalog
     * V38's commit-time trigger fires only when an existing order leaves DRAFT, so nothing else would ever number it.
     */
    @Test
    void aLegacyOrderCreatedAlreadyPlacedIsNumberedAtOnceAndTheEventCarriesIt() {
        var tie = repo.createOrder(Map.of("schoolId", 1, "category", "TIES", "totalAmount", 0, "status", "PROCESSING"));

        assertThat(tie.orderNumber()).matches("TIE-TS_IN-\\d{6}0001");
        var payload = jdbc.sql("""
                SELECT payload ->> 'orderNumber' FROM tenant_school.outbox_events WHERE aggregate_id = :id AND event_type='catalog-order.upserted.v1' ORDER BY id DESC LIMIT 1
                """).param("id", tie.id()).query(String.class).single();
        assertThat(payload).isEqualTo(tie.orderNumber());
        assertThat(repo.createOrder(Map.of("schoolId", 1, "category", "TIES", "totalAmount", 0, "status", "DRAFT")).orderNumber())
                .as("a draft").isNull();
        assertThat(repo.createOrder(Map.of("schoolId", 1, "category", "STATIONERY", "totalAmount", 0, "status", "PROCESSING")).orderNumber())
                .as("a category without a code").isNull();
    }
}
