package com.custoking.ims.schoolcoreservice.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

/** Catalog V50 on a real PostgreSQL: RLS and FORCE, the freeze trigger, and the per-year number counter. */
class CatalogOrderInvoiceMigrationIntegrationTest {
    static final String NEXT_NUMBER = "INSERT INTO catalog.invoice_number_counters (financial_year, last_sequence) VALUES (:fy, 1) "
            + "ON CONFLICT (financial_year) DO UPDATE SET last_sequence = invoice_number_counters.last_sequence + 1 RETURNING last_sequence";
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
        // As in dev and prod: scripts/create-app-rt-role.sql default privileges give app_rt DML on every new table.
        owner.sql("ALTER DEFAULT PRIVILEGES FOR ROLE owner GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO app_rt").update();
        for (String schema : List.of("tenant_school", "catalog")) {
            Flyway.configure().dataSource(pg.getJdbcUrl(), "owner", "owner").schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration/" + schema).load().migrate();
        }
        owner.sql("GRANT USAGE ON SCHEMA catalog TO app_rt").update();
        owner.sql("INSERT INTO tenant_school.schools (id, name, short_code, city, state, active, created_at, time_zone) VALUES "
                + "(1, 'School One', 'ONE', 'Pune', 'MH', true, now(), 'Asia/Kolkata'), (2, 'School Two', 'TWO', 'Pune', 'MH', true, now(), 'Asia/Kolkata')").update();
        order("CK-9101", 1);
        order("CK-9102", 2);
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

    private static SingleConnectionDataSource runtime(String role, long school) {
        var dataSource = new SingleConnectionDataSource(pg.getJdbcUrl(), role, role, true);
        JdbcClient.create(dataSource).sql("SELECT set_config('app.current_school_id', :s, false), set_config('app.bypass_rls', 'off', false)")
                .param("s", String.valueOf(school)).query().singleRow();
        return dataSource;
    }

    private static void invoice(JdbcClient client, String orderId, long school, String number, String fy, long seq) {
        client.sql("""
                INSERT INTO catalog.order_invoices (id, order_id, school_id, invoice_number, financial_year, sequence_no, issued_on, due_on,
                    snapshot, gst_total_paise, grand_total_paise, created_by)
                VALUES (gen_random_uuid(), :o, :s, :n, :fy, :seq, DATE '2026-12-26', DATE '2027-01-10', '{"k":1}'::jsonb, 18000, 118000, 7)
                """).param("o", orderId).param("s", school).param("n", number).param("fy", fy).param("seq", seq).update();
    }

    @Test void newTablesForceRowLevelSecurityWithPolicy() {
        var rows = owner.sql("""
                SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'catalog' AND c.relname = 'order_invoices'
                  AND c.relrowsecurity AND c.relforcerowsecurity
                  AND EXISTS (SELECT 1 FROM pg_policy p WHERE p.polrelid = c.oid AND p.polname = 'tenant_isolation')
                """).query(String.class).list();
        assertThat(rows).containsExactly("order_invoices");
        assertThat(owner.sql("SELECT relrowsecurity FROM pg_class WHERE oid = 'catalog.invoice_number_counters'::regclass")
                .query(Boolean.class).single()).isFalse();
    }

    @Test void tenantIsolationHidesOtherSchoolsInvoices() {
        for (String role : List.of("app_rt", "ims_school_core_rt")) {
            var dataSource = runtime(role, 1);
            try {
                var client = JdbcClient.create(dataSource);
                String number = "CK/2026-27/T" + role.length();
                // Own school: allowed. Other school's order: refused by the policy.
                order("CK-ISO-" + role, 1);
                invoice(client, "CK-ISO-" + role, 1, number, "2026-27", 100 + role.length());
                assertThat(client.sql("SELECT count(*) FROM catalog.order_invoices WHERE invoice_number = :n").param("n", number)
                        .query(Long.class).single()).isEqualTo(1);
                assertThatThrownBy(() -> invoice(client, "CK-9102", 2, number + "x", "2026-27", 900 + role.length()))
                        .isInstanceOf(RuntimeException.class);
                var other = runtime(role, 2);
                try {
                    assertThat(JdbcClient.create(other).sql("SELECT count(*) FROM catalog.order_invoices WHERE invoice_number = :n")
                            .param("n", number).query(Long.class).single()).isZero();
                } finally {
                    other.destroy();
                }
            } finally {
                dataSource.destroy();
            }
        }
    }

    @Test void freezeTriggerRefusesEverythingButPaymentFields() {
        for (String role : List.of("app_rt", "ims_school_core_rt")) {
            var dataSource = runtime(role, 1);
            try {
                var client = JdbcClient.create(dataSource);
                String orderId = "CK-FRZ-" + role;
                order(orderId, 1);
                String number = "CK/2026-27/F" + role.length();
                invoice(client, orderId, 1, number, "2026-27", 200 + role.length());

                assertThatThrownBy(() -> client.sql("UPDATE catalog.order_invoices SET grand_total_paise = 1 WHERE invoice_number = :n")
                        .param("n", number).update()).hasMessageContaining("order invoices are frozen");
                assertThatThrownBy(() -> client.sql("UPDATE catalog.order_invoices SET snapshot = '{\"k\":2}'::jsonb WHERE invoice_number = :n")
                        .param("n", number).update()).hasMessageContaining("order invoices are frozen");
                assertThatThrownBy(() -> client.sql("UPDATE catalog.order_invoices SET invoice_number = 'CK/2026-27/9999' WHERE invoice_number = :n")
                        .param("n", number).update()).hasMessageContaining("order invoices are frozen");
                // Payment fields alone may change.
                assertThat(client.sql("UPDATE catalog.order_invoices SET payment_status = 'PAID', paid_at = now(), paid_by = 9 WHERE invoice_number = :n")
                        .param("n", number).update()).isEqualTo(1);
                assertThat(client.sql("SELECT payment_status FROM catalog.order_invoices WHERE invoice_number = :n").param("n", number)
                        .query(String.class).single()).isEqualTo("PAID");
                // ... but not together with a frozen field.
                assertThatThrownBy(() -> client.sql("UPDATE catalog.order_invoices SET payment_status = 'AWAITING_PAYMENT', gst_total_paise = 0 WHERE invoice_number = :n")
                        .param("n", number).update()).hasMessageContaining("order invoices are frozen");
                assertThatThrownBy(() -> client.sql("DELETE FROM catalog.order_invoices WHERE invoice_number = :n")
                        .param("n", number).update()).hasRootCauseMessage("ERROR: permission denied for table order_invoices");   // no DELETE grant at all
                assertThatThrownBy(() -> client.sql("DELETE FROM catalog.invoice_number_counters").update())
                        .hasRootCauseMessage("ERROR: permission denied for table invoice_number_counters");
                assertThatThrownBy(() -> client.sql("TRUNCATE catalog.order_invoices").update())
                        .hasRootCauseMessage("ERROR: permission denied for table order_invoices");
                // The trigger is the second line of defence: it refuses DELETE even for the owner with RLS bypassed.
                var ownerSession = new SingleConnectionDataSource(pg.getJdbcUrl(), "owner", "owner", true);
                try {
                    var ownerClient = JdbcClient.create(ownerSession);
                    ownerClient.sql("SELECT set_config('app.bypass_rls', 'on', false)").query().singleRow();
                    assertThatThrownBy(() -> ownerClient.sql("DELETE FROM catalog.order_invoices WHERE invoice_number = :n")
                            .param("n", number).update()).hasMessageContaining("order invoices are frozen");
                } finally {
                    ownerSession.destroy();
                }
                assertThat(client.sql("SELECT count(*) FROM catalog.order_invoices WHERE invoice_number = :n").param("n", number)
                        .query(Long.class).single()).isEqualTo(1);
            } finally {
                dataSource.destroy();
            }
        }
    }

    /** An invoiced quotation is the invoice's source: the runtime roles may edit quotations and their lines but never delete one. */
    @Test void runtimeRolesCannotDeleteAQuotation() {
        for (String role : List.of("app_rt", "ims_school_core_rt")) {
            String orderId = "CK-QDEL-" + role;
            order(orderId, 1);
            owner.sql("""
                    INSERT INTO catalog.order_quotations (order_id, school_id, status, buyer_name, gst_mode, gst_rate, subtotal_paise,
                        discount_value_paise, taxable_paise, cgst_paise, sgst_paise, igst_paise, gst_total_paise, grand_total_paise)
                    VALUES (:o, 1, 'INVOICED', 'School One', 'NONE', 0, 100, 0, 100, 0, 0, 0, 0, 100)
                    """).param("o", orderId).update();
            owner.sql("""
                    INSERT INTO catalog.order_quotation_lines (order_id, school_id, line_no, description, quantity, rate_paise, amount_paise)
                    VALUES (:o, 1, 1, 'Fliers', 1, 100, 100)
                    """).param("o", orderId).update();
            var dataSource = runtime(role, 1);
            try {
                var client = JdbcClient.create(dataSource);
                assertThat(client.sql("SELECT count(*) FROM catalog.order_quotations WHERE order_id = :o").param("o", orderId)
                        .query(Long.class).single()).as(role + " sees the quotation").isEqualTo(1);
                assertThatThrownBy(() -> client.sql("DELETE FROM catalog.order_quotations WHERE order_id = :o").param("o", orderId).update())
                        .as(role).hasRootCauseMessage("ERROR: permission denied for table order_quotations");
                assertThatThrownBy(() -> client.sql("TRUNCATE catalog.order_quotations").update())
                        .as(role).hasRootCauseMessage("ERROR: permission denied for table order_quotations");
                assertThat(client.sql("UPDATE catalog.order_quotations SET notes = 'x' WHERE order_id = :o").param("o", orderId).update())
                        .as(role + " still updates").isEqualTo(1);
                // Saving a draft replaces its lines, so the lines keep DELETE.
                assertThat(client.sql("DELETE FROM catalog.order_quotation_lines WHERE order_id = :o").param("o", orderId).update())
                        .as(role + " still replaces lines").isEqualTo(1);
            } finally {
                dataSource.destroy();
            }
            assertThat(owner.sql("SELECT count(*) FROM catalog.order_quotations WHERE order_id = :o").param("o", orderId)
                    .query(Long.class).single()).isEqualTo(1);
        }
    }

    @Test void invoiceOutlivesOrderAndRowsAreConstrained() {
        order("CK-9103", 1);
        var dataSource = runtime("app_rt", 1);
        try {
            var client = JdbcClient.create(dataSource);
            invoice(client, "CK-9103", 1, "CK/2026-27/0500", "2026-27", 500);
            // Same order twice, same number twice, same (year, sequence) twice, bad year, bad status: all refused.
            assertThatThrownBy(() -> invoice(client, "CK-9103", 1, "CK/2026-27/0501", "2026-27", 501)).isInstanceOf(RuntimeException.class);
            order("CK-9104", 1);
            assertThatThrownBy(() -> invoice(client, "CK-9104", 1, "CK/2026-27/0500", "2026-27", 502)).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> invoice(client, "CK-9104", 1, "CK/2026-27/0503", "2026-27", 500)).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> invoice(client, "CK-9104", 1, "CK/2026-27/0504", "2026/27", 504)).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> invoice(client, "CK-9104", 1, "CK/2026-27/0000", "2026-27", 0)).isInstanceOf(RuntimeException.class);
            // Even the owner (with RLS bypassed) cannot delete the order out from under its invoice.
            var ownerSession = new SingleConnectionDataSource(pg.getJdbcUrl(), "owner", "owner", true);
            try {
                var ownerClient = JdbcClient.create(ownerSession);
                ownerClient.sql("SELECT set_config('app.bypass_rls', 'on', false)").query().singleRow();
                assertThatThrownBy(() -> ownerClient.sql("DELETE FROM catalog.catalog_orders WHERE id = 'CK-9103'").update())
                        .hasMessageContaining("order_invoices");
            } finally {
                ownerSession.destroy();
            }
            assertThat(client.sql("SELECT payment_status FROM catalog.order_invoices WHERE order_id = 'CK-9103'").query(String.class).single())
                    .isEqualTo("AWAITING_PAYMENT");
        } finally {
            dataSource.destroy();
        }
    }

    @Test void counterIncrementsPerYearAndRollbackBurnsNothing() {
        var dataSource = runtime("app_rt", 1);
        try {
            var client = JdbcClient.create(dataSource);
            assertThat(client.sql(NEXT_NUMBER).param("fy", "2026-27").query(Long.class).single()).isEqualTo(1);
            assertThat(client.sql(NEXT_NUMBER).param("fy", "2026-27").query(Long.class).single()).isEqualTo(2);
            assertThat(client.sql(NEXT_NUMBER).param("fy", "2027-28").query(Long.class).single()).isEqualTo(1);

            var coreRuntime = runtime("ims_school_core_rt", 1);   // the dedicated role takes the same numbers
            try {
                var core = JdbcClient.create(coreRuntime);
                assertThat(core.sql(NEXT_NUMBER).param("fy", "2028-29").query(Long.class).single()).isEqualTo(1);
                assertThat(core.sql(NEXT_NUMBER).param("fy", "2028-29").query(Long.class).single()).isEqualTo(2);
            } finally {
                coreRuntime.destroy();
            }

            var connection = dataSource.getConnection();
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                var rs = statement.executeQuery(NEXT_NUMBER.replace(":fy", "'2026-27'"));
                rs.next();
                assertThat(rs.getLong(1)).isEqualTo(3);
            }
            connection.rollback();
            connection.setAutoCommit(true);
            assertThat(client.sql(NEXT_NUMBER).param("fy", "2026-27").query(Long.class).single()).isEqualTo(3);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        } finally {
            dataSource.destroy();
        }
    }
}
