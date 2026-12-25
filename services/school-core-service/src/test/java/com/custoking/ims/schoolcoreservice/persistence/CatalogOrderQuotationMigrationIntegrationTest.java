package com.custoking.ims.schoolcoreservice.persistence;

import com.custoking.ims.schoolcoreservice.catalog.domain.QuotationDraft;
import com.custoking.ims.schoolcoreservice.catalog.domain.QuotationMath;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Catalog V49 on a real PostgreSQL: RLS and FORCE, the seller profile's write rule, and the repository's version checks. */
class CatalogOrderQuotationMigrationIntegrationTest {
    static PostgreSQLContainer<?> pg;
    static JdbcClient owner;

    @BeforeAll
    static void migrate() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker required");
        pg = new PostgreSQLContainer<>("postgres:16").withUsername("owner").withPassword("owner");
        pg.start();
        owner = JdbcClient.create(new DriverManagerDataSource(pg.getJdbcUrl(), "owner", "owner"));
        owner.sql("CREATE ROLE app_rt LOGIN PASSWORD 'app_rt' NOINHERIT NOCREATEROLE NOCREATEDB NOBYPASSRLS").update();
        owner.sql("CREATE ROLE ims_school_core_rt LOGIN PASSWORD 'ims_school_core_rt' NOINHERIT NOCREATEROLE NOCREATEDB NOBYPASSRLS").update();
        // scripts/create-app-rt-role.sql sets these default privileges in every environment, so a table the owner creates
        // afterwards hands app_rt full DML unless its migration takes some back.
        owner.sql("ALTER DEFAULT PRIVILEGES FOR ROLE owner GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO app_rt").update();
        for (String schema : List.of("tenant_school", "catalog")) {
            Flyway.configure().dataSource(pg.getJdbcUrl(), "owner", "owner").schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration/" + schema).load().migrate();
        }
        owner.sql("INSERT INTO tenant_school.schools (id, name, short_code, city, state, active, created_at, time_zone) VALUES "
                + "(1, 'School One', 'ONE', 'Pune', 'MH', true, now(), 'Asia/Kolkata'), (2, 'School Two', 'TWO', 'Pune', 'MH', true, now(), 'Asia/Kolkata')").update();
        order("CK-9001", 1);
        order("CK-9002", 2);
    }

    @AfterAll
    static void stop() {
        if (pg != null) pg.stop();
    }

    private static void order(String id, long school) {
        owner.sql("""
                INSERT INTO catalog.catalog_orders (id, school_id, category, order_data, subtotal, gst, total_amount, status,
                    design_status, superadmin_approval_status, created_at, form_version, attributes, version)
                VALUES (:id, :school, 'FLIERS', '{}', 0, 0, 0, 'DRAFT', 'NOT_REQUIRED', 'PENDING', now(), 2, '{}'::jsonb, 1)
                """).param("id", id).param("school", school).update();
    }

    private static QuotationDraft draft(long rate) {
        return QuotationDraft.parse(Map.of("buyerName", "Buyer", "gstMode", "IGST", "gstRate", 18,
                "lines", List.of(Map.of("description", "Fliers", "quantity", 100, "ratePaise", rate))));
    }

    private static QuotationMath.Totals totals(QuotationDraft d) {
        return QuotationMath.compute(d.lines().stream().map(l -> new QuotationMath.Line(l.quantity(), l.ratePaise())).toList(), 0, 0,
                d.gstMode(), d.gstRate(), d.shippingPaise());
    }

    private static SingleConnectionDataSource runtime(long school) {
        var dataSource = new SingleConnectionDataSource(pg.getJdbcUrl(), "ims_school_core_rt", "ims_school_core_rt", true);
        JdbcClient.create(dataSource).sql("SELECT set_config('app.current_school_id', :s, false), set_config('app.bypass_rls', 'off', false)")
                .param("s", String.valueOf(school)).query().singleRow();
        return dataSource;
    }

    @Test void newTablesForceRowLevelSecurityWithPolicies() {
        var rows = owner.sql("""
                SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'catalog' AND c.relname IN ('order_quotations','order_quotation_lines','invoice_seller_profile')
                  AND c.relrowsecurity AND c.relforcerowsecurity
                  AND EXISTS (SELECT 1 FROM pg_policy p WHERE p.polrelid = c.oid)
                """).query(String.class).list();
        assertThat(rows).containsExactlyInAnyOrder("order_quotations", "order_quotation_lines", "invoice_seller_profile");
    }

    @Test void repositoryVersionChecksAndTenantIsolation() {
        var dataSource = runtime(1);
        try {
            var repository = new CatalogOrderQuotationRepository(JdbcClient.create(dataSource));
            QuotationDraft draft = draft(5000);
            repository.upsert("CK-9001", 1, draft, totals(draft), 7, null);
            var saved = repository.find("CK-9001", false).orElseThrow();
            assertThat(saved.version()).isEqualTo(1);
            assertThat(saved.status()).isEqualTo("DRAFT");
            assertThat(saved.subtotalPaise()).isEqualTo(500_000);
            assertThat(saved.grandTotalPaise()).isEqualTo(590_000);
            assertThat(repository.lines("CK-9001")).hasSize(1);

            assertThatThrownBy(() -> repository.upsert("CK-9001", 1, draft, totals(draft), 7, null)).isInstanceOf(ResponseStatusException.class);
            assertThatThrownBy(() -> repository.upsert("CK-9001", 1, draft, totals(draft), 7, 9L)).isInstanceOf(ResponseStatusException.class);
            QuotationDraft edited = draft(6000);
            repository.upsert("CK-9001", 1, edited, totals(edited), 7, 1L);
            assertThat(repository.find("CK-9001", false).orElseThrow().version()).isEqualTo(2);
            assertThat(repository.lines("CK-9001").get(0).ratePaise()).isEqualTo(6000);

            repository.markSent("CK-9001", 7, 2);
            assertThatThrownBy(() -> repository.markSent("CK-9001", 7, 2)).isInstanceOf(ResponseStatusException.class);
            repository.markSent("CK-9001", 7, 3);   // re-send from SENT
            assertThat(repository.find("CK-9001", false).orElseThrow()).extracting("status", "version").containsExactly("SENT", 4L);
            repository.upsert("CK-9001", 1, edited, totals(edited), 7, 4L);   // save from SENT returns it to DRAFT
            var resaved = repository.find("CK-9001", false).orElseThrow();
            assertThat(resaved).extracting("status", "version", "sentAt").containsExactly("DRAFT", 5L, null);
            repository.markSent("CK-9001", 7, 5);
            repository.markAccepted("CK-9001", 8, 6, "ON_BEHALF", " phoned ");
            var accepted = repository.find("CK-9001", true).orElseThrow();
            assertThat(accepted).extracting("status", "version", "acceptedVia", "acceptNote").containsExactly("ACCEPTED", 7L, "ON_BEHALF", "phoned");
            assertThatThrownBy(() -> repository.upsert("CK-9001", 1, edited, totals(edited), 7, 7L)).isInstanceOf(ResponseStatusException.class);
            repository.reopen("CK-9001", 7, 7);
            var reopened = repository.find("CK-9001", false).orElseThrow();
            assertThat(reopened.status()).isEqualTo("DRAFT");
            assertThat(reopened.acceptedVia()).isNull();
            assertThat(reopened.reopenedBy()).isEqualTo(7L);

            // School 1's session cannot see or write school 2's order.
            assertThat(repository.find("CK-9002", false)).isEmpty();
            assertThatThrownBy(() -> repository.upsert("CK-9002", 2, draft, totals(draft), 7, null)).isInstanceOf(RuntimeException.class);
        } finally {
            dataSource.destroy();
        }
    }

    @Test void acceptRulesDependOnWhoAccepts() {
        var dataSource = runtime(1);
        try {
            var repository = new CatalogOrderQuotationRepository(JdbcClient.create(dataSource));
            order("CK-9010", 1);
            QuotationDraft draft = draft(100);
            repository.upsert("CK-9010", 1, draft, totals(draft), 7, null);
            assertThatThrownBy(() -> repository.markAccepted("CK-9010", 7, 1, "SCHOOL", null)).isInstanceOf(ResponseStatusException.class);
            repository.markAccepted("CK-9010", 7, 1, "ON_BEHALF", null);   // staff accept straight from DRAFT
            assertThat(repository.find("CK-9010", false).orElseThrow().status()).isEqualTo("ACCEPTED");
            order("CK-9011", 1);
            repository.upsert("CK-9011", 1, draft, totals(draft), 7, null);
            repository.markSent("CK-9011", 7, 1);
            repository.markAccepted("CK-9011", 9, 2, "SCHOOL", null);
            assertThat(repository.find("CK-9011", false).orElseThrow().acceptedVia()).isEqualTo("SCHOOL");
        } finally {
            dataSource.destroy();
        }
    }

    @Test void concurrentFirstCreateGivesTheSecondA409() {
        var dataSource = runtime(1);
        try {
            var repository = new CatalogOrderQuotationRepository(JdbcClient.create(dataSource));
            order("CK-9020", 1);
            QuotationDraft draft = draft(100);
            repository.upsert("CK-9020", 1, draft, totals(draft), 7, null);
            // A second connection that read "no row" before the first committed: the insert path itself must give 409.
            var inserter = new CatalogOrderQuotationRepository(JdbcClient.create(dataSource)) {
                @Override public java.util.Optional<QuotationRow> find(String orderId, boolean forUpdate) { return java.util.Optional.empty(); }
            };
            assertThatThrownBy(() -> inserter.upsert("CK-9020", 1, draft, totals(draft), 8, null))
                    .isInstanceOf(ResponseStatusException.class).extracting(e -> ((ResponseStatusException) e).getStatusCode().value()).isEqualTo(409);
        } finally {
            dataSource.destroy();
        }
    }

    @Test void sellerProfileIsSeededReadableAndWriteProtected() {
        var dataSource = runtime(1);
        try {
            var repository = new CatalogOrderQuotationRepository(JdbcClient.create(dataSource));
            var profile = repository.sellerProfile();
            assertThat(profile.name()).isEqualTo("Custoking");
            assertThat(profile.defaultDueDays()).isEqualTo(15);
            assertThat(profile.terms()).isEqualTo("1. Payment due within the stated due date.\n2. Goods once dispatched are not returnable except for manufacturing defects.\n3. Subject to local jurisdiction.");
            var client = JdbcClient.create(dataSource);
            assertThat(client.sql("UPDATE catalog.invoice_seller_profile SET name = 'Hacked' WHERE id = 1").update()).isZero();
            assertThatThrownBy(() -> client.sql("INSERT INTO catalog.invoice_seller_profile (id) VALUES (2)").update()).isInstanceOf(RuntimeException.class);
            client.sql("SELECT set_config('app.bypass_rls', 'on', false)").query().singleRow();
            assertThat(client.sql("UPDATE catalog.invoice_seller_profile SET name = 'Custoking Print', version = version + 1 WHERE id = 1").update()).isEqualTo(1);
        } finally {
            dataSource.destroy();
        }
    }

    @Test void theRuntimeRoleCannotDeleteTheSellerRowEvenWithDefaultPrivileges() {
        owner.sql("GRANT USAGE ON SCHEMA catalog TO app_rt").update();
        var client = JdbcClient.create(new DriverManagerDataSource(pg.getJdbcUrl(), "app_rt", "app_rt"));
        assertThatThrownBy(() -> client.sql("DELETE FROM catalog.invoice_seller_profile WHERE id = 1").update())
                .rootCause().hasMessageContaining("permission denied for table invoice_seller_profile");
        assertThatThrownBy(() -> client.sql("TRUNCATE catalog.invoice_seller_profile").update())
                .rootCause().hasMessageContaining("permission denied for table invoice_seller_profile");
        assertThat(client.sql("SELECT count(*) FROM catalog.invoice_seller_profile").query(Long.class).single()).isEqualTo(1L);
    }
}
