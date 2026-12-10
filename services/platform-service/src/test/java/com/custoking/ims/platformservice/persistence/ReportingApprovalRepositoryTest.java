package com.custoking.ims.platformservice.persistence;

import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportingApprovalRepositoryTest {

    static PostgreSQLContainer<?> PG;
    static DataSource dataSource;
    static JdbcClient jdbcClient;

    private ReportingApprovalRepository approvals;

    @BeforeAll
    static void setUpContainer() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(),
                "Docker not available — skipping approval-command HTTP rewrite test");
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
    static void tearDownContainer() {
        com.custoking.ims.platformservice.TestDataSources.close(dataSource);
        if (PG != null) {
            PG.stop();
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("TRUNCATE TABLE reporting.fact_firefighting_request, reporting.fact_catalog_order");
        }
        approvals = new ReportingApprovalRepository(jdbcClient);
    }

    private void seedFirefighting(String code, String status) throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO reporting.fact_firefighting_request (code, status) VALUES ('"
                    + code + "', '" + status + "')");
        }
    }

    @Test
    void catalogApprovalExposesPendingPricingInsteadOfOnlyAZeroAmount() {
        jdbcClient.sql("""
                INSERT INTO reporting.fact_catalog_order
                    (id, school_id, category, status, total_amount, superadmin_approval_status,
                     form_version, pricing_status)
                VALUES ('CK-NB-PENDING', 7, 'NOTEBOOKS', 'PROCESSING', 0, 'PENDING', 2, 'PENDING_PRICING')
                """).update();

        assertThat(approvals.approvals(20)).singleElement().satisfies(order -> {
            assertThat(order).containsEntry("formVersion", 2);
            assertThat(order).containsEntry("pricingStatus", "PENDING_PRICING");
            assertThat(order).containsEntry("sourceId", "CK-NB-PENDING");
        });
    }

    @Test
    void anApprovalShowsTheOrderNumberAsItsInvoiceNumberAndFallsBackToTheCkId() {
        jdbcClient.sql("""
                INSERT INTO reporting.fact_catalog_order
                    (id, school_id, category, status, total_amount, superadmin_approval_status,
                     form_version, pricing_status, order_number, created_at)
                VALUES ('CK-FE-1', 7, 'FLIERS', 'PROCESSING', 500, 'PENDING', 2, 'QUOTED',
                        'FE-DPS_GUR-26-11-13-0001', now()),
                       ('CK-UNI-1', 7, 'UNIFORMS', 'PROCESSING', 900, 'PENDING', 1, 'NOT_APPLICABLE',
                        NULL, now() - interval '1 hour')
                """).update();

        assertThat(approvals.approvals(20)).satisfiesExactly(
                numbered -> {
                    assertThat(numbered).containsEntry("sourceId", "CK-FE-1");
                    assertThat(numbered).containsEntry("invoiceNo", "FE-DPS_GUR-26-11-13-0001");
                    assertThat(numbered).containsEntry("orderNumber", "FE-DPS_GUR-26-11-13-0001");
                },
                unnumbered -> {
                    assertThat(unnumbered).containsEntry("sourceId", "CK-UNI-1");
                    assertThat(unnumbered).containsEntry("invoiceNo", "CK-UNI-1");
                    assertThat(unnumbered).containsEntry("orderNumber", null);
                });
    }

    @Test
    void resolvesCatalogDecisionsAndDefaultReason() {
        assertThat(approvals.decide("catalog:CK-1", "approve", Map.of()))
                .isEqualTo(Map.of("command", "CATALOG_APPROVE"));
        assertThat(approvals.decide("catalog:CK-1", "reject", Map.of("decisionNote", "Missing invoice")))
                .isEqualTo(Map.of("command", "CATALOG_REJECT", "note", "Missing invoice"));
        assertThat(approvals.decide("catalog:CK-1", "reject", null))
                .isEqualTo(Map.of("command", "CATALOG_REJECT", "note", "Returned by Superadmin"));
    }

    @Test
    void resolvesOnlyTheProjectedFirefightingStageAndPreservesDecisionNotes() throws Exception {
        seedFirefighting("FF-1", "AWAITING_BURSAR");
        seedFirefighting("FF-2", "AWAITING_PRINCIPAL");
        seedFirefighting("FF-3", "APPROVED");
        assertThat(approvals.approvals(10)).filteredOn(row -> "FF-1".equals(row.get("sourceId")))
                .singleElement().satisfies(row -> assertThat(row).containsEntry("expectedStatus", "AWAITING_BURSAR"));
        assertThat(approvals.decide("firefighting:FF-1", "approve", Map.of("expectedStatus", "AWAITING_BURSAR", "decisionNote", "Reviewed")))
                .isEqualTo(Map.of("command", "BURSAR_APPROVE", "note", "Reviewed"));
        assertThat(approvals.decide("firefighting:FF-2", "approve", Map.of("expectedStatus", "AWAITING_PRINCIPAL")))
                .isEqualTo(Map.of("command", "PRINCIPAL_APPROVE", "note", ""));
        assertThat(approvals.decide("firefighting:FF-3", "approve", Map.of("expectedStatus", "APPROVED")))
                .isEqualTo(Map.of("command", "CUSTOKING_APPROVE"));
        assertThat(approvals.decide("firefighting:FF-2", "reject", Map.of("expectedStatus", "AWAITING_PRINCIPAL", "reason", "Not needed", "actorName", "Ignored")))
                .isEqualTo(Map.of("command", "FIREFIGHTING_REJECT", "expectedStatus", "AWAITING_PRINCIPAL", "note", "Not needed"));
    }

    @Test
    void repeatingTheReviewedDecisionAfterProjectionOrRestartCannotSelectAnotherStage() throws Exception {
        seedFirefighting("FF-1", "AWAITING_BURSAR");
        var reviewed = Map.<String, Object>of("expectedStatus", "AWAITING_BURSAR");
        assertThat(approvals.decide("firefighting:FF-1", "approve", reviewed)).containsEntry("command", "BURSAR_APPROVE");
        jdbcClient.sql("UPDATE reporting.fact_firefighting_request SET status = 'AWAITING_PRINCIPAL' WHERE code = 'FF-1'").update();
        var restarted = new ReportingApprovalRepository(jdbcClient);
        for (String action : java.util.List.of("approve", "reject")) {
            assertThatThrownBy(() -> restarted.decide("firefighting:FF-1", action, reviewed))
                    .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                            assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        }
    }

    @Test
    void unboundAndInvalidProcurementDecisionsCannotSelectACommand() throws Exception {
        seedFirefighting("FF-1", "AWAITING_BURSAR");
        for (String action : java.util.List.of("approve", "reject")) {
            assertThatThrownBy(() -> approvals.decide("firefighting:FF-1", action, Map.of()))
                    .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                            assertThat(error.getStatusCode()).isEqualTo(HttpStatus.PRECONDITION_REQUIRED));
            assertThatThrownBy(() -> approvals.decide("firefighting:FF-1", action, Map.of("expectedStatus", "PENDING")))
                    .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                            assertThat(error.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
    }

    @Test
    void decideFirefightingUnknownCodeThrowsNotFound() {
        assertThatThrownBy(() -> approvals.decide("firefighting:MISSING", "approve", Map.of("expectedStatus", "AWAITING_BURSAR")))
                .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));

    }

    @Test
    void decideFirefightingTerminalStatusConflictsWithTheReviewedStage() throws Exception {
        seedFirefighting("FF-5", "CUSTOKING_APPROVED");

        assertThatThrownBy(() -> approvals.decide("firefighting:FF-5", "approve", Map.of("expectedStatus", "APPROVED")))
                .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }
}
