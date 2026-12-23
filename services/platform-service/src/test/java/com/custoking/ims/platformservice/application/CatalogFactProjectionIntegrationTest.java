package com.custoking.ims.platformservice.application;

import com.custoking.ims.platformservice.application.projection.CatalogFactProjector;
import com.custoking.ims.platformservice.persistence.CatalogFactReadRepository;
import com.custoking.ims.platformservice.persistence.ReportingCommandRepository;
import com.custoking.ims.platformservice.persistence.ReportingEventInboxRepository;
import com.custoking.ims.platformservice.persistence.ReportingEventInboxRepository.ReportingEventInboxRecord;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves the reporting.fact_catalog_order projection (Reporting Decoupling SP4): school-core
 * catalog-order.upserted.v1 events land in the reporting fact read-model via
 * ReportingEventInboxProcessor, and the projection is idempotent — the inbox dedups by
 * eventId, and CatalogFactReadRepository upserts are ON CONFLICT (id) DO UPDATE, so replaying
 * the same event never duplicates a row. Mirrors DimensionProjectionIntegrationTest (SP1).
 */
class CatalogFactProjectionIntegrationTest {

    static PostgreSQLContainer<?> PG;
    static DataSource dataSource;
    static JdbcClient jdbcClient;

    private ReportingEventInboxRepository inbox;
    private ReportingCommandRepository commands;
    private CatalogFactReadRepository catalogFactRead;
    private ReportingEventInboxProcessor processor;

    @BeforeAll
    static void setUpContainer() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(),
                "Docker not available — skipping catalog fact projection integration test");
        PG = new PostgreSQLContainer<>("postgres:16").withUsername("owner").withPassword("owner");
        PG.start();

        Flyway.configure()
                .dataSource(PG.getJdbcUrl(), "owner", "owner")
                .schemas("reporting").defaultSchema("reporting")
                .locations("classpath:db/migration/reporting")
                .load().migrate();

        HikariDataSource pool = new HikariDataSource();
        pool.setJdbcUrl(PG.getJdbcUrl());
        pool.setUsername("owner");
        pool.setPassword("owner");
        pool.setMaximumPoolSize(2);
        dataSource = pool;
        jdbcClient = JdbcClient.create(dataSource);
    }

    @AfterAll
    static void tearDown() {
        com.custoking.ims.platformservice.TestDataSources.close(dataSource);
        if (PG != null) PG.stop();
    }

    @BeforeEach
    void setUp() throws Exception {
        inbox = new ReportingEventInboxRepository(jdbcClient);
        commands = new ReportingCommandRepository(jdbcClient);
        catalogFactRead = new CatalogFactReadRepository(jdbcClient);
        ObjectMapper objectMapper = new ObjectMapper();
        processor = new ReportingEventInboxProcessor(inbox, commands, java.util.List.of(
                new CatalogFactProjector(catalogFactRead, objectMapper)), 50);
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            st.execute("TRUNCATE reporting.reporting_event_inbox, reporting.command_center_feed, "
                    + "reporting.fact_catalog_order");
        }
    }

    private void feedCatalogOrderEvent(String eventId, String orderId, long schoolId, String status) {
        String payload = "{\"id\":\"" + orderId + "\",\"schoolId\":" + schoolId + ",\"category\":\"STATIONERY\","
                + "\"status\":\"" + status + "\",\"totalAmount\":1180,\"superadminApprovalStatus\":\"PENDING\","
                + "\"designStatus\":\"NOT_REQUIRED\",\"notes\":\"Please expedite\"}";
        String envelope = "{\"eventId\":\"" + eventId + "\",\"eventType\":\"catalog-order.upserted.v1\","
                + "\"payload\":" + payload + "}";
        inbox.record(new ReportingEventInboxRecord(
                eventId,
                null,
                "catalog-order.upserted.v1",
                "v1",
                "CatalogOrder",
                orderId,
                schoolId,
                null,
                Optional.of(OffsetDateTime.now()),
                OffsetDateTime.now(),
                envelope,
                payload
        ));
    }

    private long countOrderRows(String orderId) throws Exception {
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT count(*) FROM reporting.fact_catalog_order WHERE id = ?")) {
            ps.setString(1, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    @Test
    void aLegacyUnversionedSnapshotPreservesTheRecordedVendorPayment() {
        String order = "CK-DUE";
        OffsetDateTime paid = OffsetDateTime.parse("2026-01-02T12:00:00Z");
        catalogFactRead.upsert(order, 10L, "STATIONERY", "APPROVED", 1180L, "APPROVED", paid,
                paid.minusDays(1), null, "NOT_REQUIRED", null);
        feedCatalogOrderEvent(UUID.randomUUID().toString(), order, 10L, "FULFILLED");
        assertEquals(1, processor.processBatch());
        assertEquals(Optional.of(paid), jdbcClient.sql("SELECT vendor_paid_at FROM reporting.fact_catalog_order WHERE id=:id")
                .param("id", order).query(OffsetDateTime.class).optional());
        assertEquals("FULFILLED", jdbcClient.sql("SELECT status FROM reporting.fact_catalog_order WHERE id=:id")
                .param("id", order).query(String.class).single());
    }

    private void feedNotebookOrderEvent(String eventId, String orderId, long version,
                                       String pricingStatus, long totalAmount) {
        Map<String, Object> payload = Map.of(
                "id", orderId, "schoolId", 7L, "category", "NOTEBOOKS", "status", "PROCESSING",
                "totalAmount", totalAmount, "superadminApprovalStatus", "PENDING",
                "formVersion", 2, "pricingStatus", pricingStatus, "version", version);
        ObjectMapper mapper = new ObjectMapper();
        inbox.record(new ReportingEventInboxRecord(eventId, null, "catalog-order.upserted.v1", "v1",
                "CatalogOrder", orderId, 7L, null, Optional.of(OffsetDateTime.now()), OffsetDateTime.now(),
                mapper.writeValueAsString(Map.of("eventId", eventId, "eventType", "catalog-order.upserted.v1",
                        "payload", payload)), mapper.writeValueAsString(payload)));
    }

    @Test
    void projectsCatalogOrderUpsertedEventIntoFactCatalogOrder() throws Exception {
        feedCatalogOrderEvent(UUID.randomUUID().toString(), "CK-1001", 7L, "DRAFT");

        int processed = processor.processBatch();

        assertEquals(1, processed);
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT school_id, category, status, total_amount, notes, form_version, pricing_status "
                             + "FROM reporting.fact_catalog_order WHERE id = ?")) {
            ps.setString(1, "CK-1001");
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next(), "expected a fact_catalog_order row for CK-1001");
                assertEquals(7L, rs.getLong("school_id"));
                assertEquals("STATIONERY", rs.getString("category"));
                assertEquals("DRAFT", rs.getString("status"));
                assertEquals(1180L, rs.getLong("total_amount"));
                assertEquals("Please expedite", rs.getString("notes"));
                assertEquals(1, rs.getInt("form_version"));
                assertEquals("NOT_APPLICABLE", rs.getString("pricing_status"));
            }
        }
    }

    @Test
    void quotationProjectsPricingAndTotalsAndRejectsDelayedUnquotedEvents() throws Exception {
        feedNotebookOrderEvent(UUID.randomUUID().toString(), "CK-NB-1", 1, "PENDING_PRICING", 0);
        assertEquals(1, processor.processBatch());
        assertEquals("PENDING_PRICING", jdbcClient.sql(
                "SELECT pricing_status FROM reporting.fact_catalog_order WHERE id = 'CK-NB-1'")
                .query(String.class).single());

        String quoteEventId = UUID.randomUUID().toString();
        feedNotebookOrderEvent(quoteEventId, "CK-NB-1", 2, "QUOTED", 4_480_000);
        assertEquals(1, processor.processBatch());
        feedNotebookOrderEvent(UUID.randomUUID().toString(), "CK-NB-1", 1, "PENDING_PRICING", 0);
        assertEquals(1, processor.processBatch());
        feedNotebookOrderEvent(quoteEventId, "CK-NB-1", 2, "QUOTED", 4_480_000);
        assertEquals(0, processor.processBatch());

        Map<String, Object> order = jdbcClient.sql("""
                SELECT form_version, pricing_status, total_amount, source_version
                FROM reporting.fact_catalog_order WHERE id = 'CK-NB-1'
                """).query().singleRow();
        assertEquals(2, order.get("form_version"));
        assertEquals("QUOTED", order.get("pricing_status"));
        assertEquals(4_480_000L, order.get("total_amount"));
        assertEquals(2L, order.get("source_version"));
        assertEquals(1, countOrderRows("CK-NB-1"));
    }

    @Test
    void legacyEventCannotEraseVersionedNotebookPricing() {
        feedNotebookOrderEvent(UUID.randomUUID().toString(), "CK-NB-2", 3, "QUOTED", 2_000_000);
        assertEquals(1, processor.processBatch());
        feedCatalogOrderEvent(UUID.randomUUID().toString(), "CK-NB-2", 7L, "DRAFT");
        assertEquals(1, processor.processBatch());

        assertEquals("QUOTED", jdbcClient.sql(
                "SELECT pricing_status FROM reporting.fact_catalog_order WHERE id = 'CK-NB-2'")
                .query(String.class).single());
    }

    private void feedNumberedOrderEvent(String orderId, long version, String status, String orderNumber) {
        Map<String, Object> payload = new java.util.LinkedHashMap<>(Map.of(
                "id", orderId, "schoolId", 7L, "category", "FLIERS", "status", status,
                "totalAmount", 500L, "superadminApprovalStatus", "PENDING",
                "formVersion", 2, "pricingStatus", "QUOTED", "version", version));
        if (orderNumber != null) {
            payload.put("orderNumber", orderNumber);
            payload.put("itemCode", "FE");
        }
        String eventId = UUID.randomUUID().toString();
        ObjectMapper mapper = new ObjectMapper();
        inbox.record(new ReportingEventInboxRecord(eventId, null, "catalog-order.upserted.v1", "v1",
                "CatalogOrder", orderId, 7L, null, Optional.of(OffsetDateTime.now()), OffsetDateTime.now(),
                mapper.writeValueAsString(Map.of("eventId", eventId, "eventType", "catalog-order.upserted.v1",
                        "payload", payload)), mapper.writeValueAsString(payload)));
    }

    private String storedOrderNumber(String orderId) {
        return (String) jdbcClient.sql("SELECT order_number FROM reporting.fact_catalog_order WHERE id = :id")
                .param("id", orderId).query().singleRow().get("order_number");
    }

    @Test
    void theOrderNumberIsProjectedAndAnEventWithoutOneKeepsTheStoredNumber() throws Exception {
        feedNumberedOrderEvent("CK-FE-1", 1, "DRAFT", null);
        assertEquals(1, processor.processBatch());
        assertEquals(null, storedOrderNumber("CK-FE-1"), "a draft has no number yet");

        feedNumberedOrderEvent("CK-FE-1", 2, "ORDER_DETAILS", "FE-DPS_GUR-26-11-13-0001");
        assertEquals(1, processor.processBatch());
        assertEquals("FE-DPS_GUR-26-11-13-0001", storedOrderNumber("CK-FE-1"));

        // An older emitter (or a replay of one) sends no number: the number, once minted, is never erased.
        feedNumberedOrderEvent("CK-FE-1", 3, "DESIGNING_ACTIVITY", null);
        assertEquals(1, processor.processBatch());
        assertEquals("FE-DPS_GUR-26-11-13-0001", storedOrderNumber("CK-FE-1"));
        assertEquals("DESIGNING_ACTIVITY", jdbcClient.sql(
                "SELECT status FROM reporting.fact_catalog_order WHERE id = 'CK-FE-1'").query(String.class).single());
        assertEquals(1, countOrderRows("CK-FE-1"));
    }

    @Test
    void sameEventIdReplayed_isDedupedByInbox_doesNotDuplicateFactRow() throws Exception {
        String eventId = UUID.randomUUID().toString();
        feedCatalogOrderEvent(eventId, "CK-1002", 7L, "DRAFT");
        int firstBatch = processor.processBatch();
        assertEquals(1, firstBatch);

        feedCatalogOrderEvent(eventId, "CK-1002", 7L, "DRAFT");
        int secondBatch = processor.processBatch();

        assertEquals(0, secondBatch, "replayed event with the same eventId must not be reprocessed");
        assertEquals(1, countOrderRows("CK-1002"));
    }

    @Test
    void laterEventForSameOrder_upsertsLatestStatus() throws Exception {
        feedCatalogOrderEvent(UUID.randomUUID().toString(), "CK-1003", 7L, "DRAFT");
        processor.processBatch();

        feedCatalogOrderEvent(UUID.randomUUID().toString(), "CK-1003", 7L, "AWAITING_APPROVAL");
        int processed = processor.processBatch();

        assertEquals(1, processed);
        assertEquals(1, countOrderRows("CK-1003"));
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT status FROM reporting.fact_catalog_order WHERE id = ?")) {
            ps.setString(1, "CK-1003");
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals("AWAITING_APPROVAL", rs.getString("status"));
            }
        }
    }

    @Test
    void catalogOrderUpsertedEvent_projectsToFact_butDoesNotCreateCommandCenterFeedRow() throws Exception {
        String eventId = UUID.randomUUID().toString();
        feedCatalogOrderEvent(eventId, "CK-1004", 7L, "DRAFT");

        int processed = processor.processBatch();

        assertEquals(1, processed);
        assertEquals(1, countOrderRows("CK-1004"));
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT count(*) FROM reporting.command_center_feed WHERE source_type = 'EVENT_INBOX' AND source_id = ?")) {
            ps.setString(1, eventId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                assertEquals(0, rs.getLong(1),
                        "catalog fact projection must not create command_center_feed rows");
            }
        }
    }
}
