package com.custoking.ims.schoolcoreservice.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

class PrintOrderDetailsMigrationTest {
    @Test
    void currentChoicesAndOpenUnmanagedTiesAdoptWithoutRewritingHistoricalOrCustomOrders() throws Exception {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker required");
        try (var pg = new PostgreSQLContainer<>("postgres:16")) {
            pg.start();
            migrate(pg, "tenant_school", null);
            migrate(pg, "catalog", "41");
            var jdbc = JdbcClient.create(new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword()));
            insert(jdbc, "open", "TIES", "PROCESSING", 2, "{}");
            insert(jdbc, "prequeued", "TIES", "DESIGN_APPROVAL", 2, "{}");
            insert(jdbc, "draft", "TIES", "DRAFT", 2, "{}");
            insert(jdbc, "legacy", "TIES", "PROCESSING", 1, "{}");
            insert(jdbc, "other", "TROPHIES", "PROCESSING", 2, "{}");
            insert(jdbc, "custom", "TIES", "PROCESSING", 2, "{\"workflowDefinition\":\"FLEX_ORDER_WORKFLOW\",\"keep\":7}");
            insert(jdbc, "managed", "TIES", "HEAD_APPROVAL", 2,
                    "{\"trackerManaged\":true,\"trackerPending\":false,\"workflowDefinition\":\"FLEX_ORDER_WORKFLOW\"}");
            for (String status : List.of("CANCELLED", "DELIVERED", "FULFILLED", "REJECTED", "RETURNED", "COMPLETED")) {
                insert(jdbc, "closed-" + status, "TIES", status, 2, "{}");
            }
            jdbc.sql("INSERT INTO catalog.order_workflow_creation_queue(order_id,school_id,attempts,last_error) VALUES('managed',1,3,'existing retry')").update();
            jdbc.sql("INSERT INTO catalog.order_workflow_creation_queue(order_id,school_id,attempts,last_error) VALUES('prequeued',1,4,'keep retry state')").update();
            String before = unchangedRows(jdbc);
            // Exercise V42 and all pre-production migrations before seeding another historical form.
            // V47 intentionally refuses a new structured form that omits its production profile.
            migrate(pg, "catalog", "46");
            assertThat(jdbc.sql("SELECT COALESCE(workflow_definition,'') FROM catalog.product_categories WHERE code='TIES'").query(String.class).single())
                    .isEqualTo("GENERAL_ITEM_ORDER_WORKFLOW");
            assertThat(jdbc.sql("SELECT attributes->>'workflowDefinition' FROM catalog.catalog_orders WHERE id='open'").query(String.class).single())
                    .isEqualTo("GENERAL_ITEM_ORDER_WORKFLOW");
            assertThat(jdbc.sql("SELECT attributes @> '{\"trackerManaged\":true,\"trackerPending\":true}'::jsonb FROM catalog.catalog_orders WHERE id='open'").query(Boolean.class).single())
                    .isTrue();
            assertThat(jdbc.sql("SELECT order_id FROM catalog.order_workflow_creation_queue ORDER BY order_id").query(String.class).list())
                    .containsExactly("managed", "open", "prequeued");
            assertThat(jdbc.sql("SELECT attempts FROM catalog.order_workflow_creation_queue WHERE order_id='managed'").query(Integer.class).single()).isEqualTo(3);
            assertThat(jdbc.sql("SELECT attempts FROM catalog.order_workflow_creation_queue WHERE order_id='prequeued'").query(Integer.class).single()).isEqualTo(4);
            assertThat(jdbc.sql("SELECT attributes->>'trackerManaged' FROM catalog.catalog_orders WHERE id='prequeued'").query(String.class).single()).isEqualTo("true");
            assertThat(unchangedRows(jdbc)).isEqualTo(before);
            assertThat(jdbc.sql("SELECT form_snapshot::text FROM catalog.catalog_orders WHERE id='open'").query(String.class).single())
                    .isEqualTo("{\"keep\": \"frozen form\"}");
            assertThat(jdbc.sql("SELECT option_selections->'NUMBERING_BASED_ON'->>'label' FROM catalog.catalog_order_lines WHERE order_id='open'")
                    .query(String.class).single()).isEqualTo("Slips and pages");
            assertThat(jdbc.sql("SELECT array_agg(o.code ORDER BY o.sort_order,o.id)::text FROM catalog.product_options o JOIN catalog.product_option_groups g ON g.id=o.group_id WHERE g.category_code='BILLBOOKS' AND g.code='NUMBERING_BASED_ON' AND o.active")
                    .query(String.class).single()).isEqualTo("{SLIPS,PAGES}");
            assertThat(jdbc.sql("SELECT count(*) FROM catalog.product_options o JOIN catalog.product_option_groups g ON g.id=o.group_id WHERE (g.category_code='BILLBOOKS' AND g.code='SLIPS_PER_PAGE' AND o.code IN ('S6','CUSTOM') OR g.category_code='BELTS' AND g.code='BUCKLE_TYPE' AND o.code='PC') AND o.active")
                    .query(Integer.class).single()).isEqualTo(3);
            String after = allRows(jdbc);
            replay(pg);
            assertThat(allRows(jdbc)).isEqualTo(after);

            // A deliberately configured category is retained, and enrollment uses its selected definition.
            jdbc.sql("UPDATE catalog.product_categories SET workflow_definition='FLIER_ORDER_WORKFLOW' WHERE code='TIES'").update();
            insert(jdbc, "configured-category", "TIES", "PROCESSING", 2, "{}");
            replay(pg);
            assertThat(jdbc.sql("SELECT workflow_definition FROM catalog.product_categories WHERE code='TIES'").query(String.class).single())
                    .isEqualTo("FLIER_ORDER_WORKFLOW");
            assertThat(jdbc.sql("SELECT attributes->>'workflowDefinition' FROM catalog.catalog_orders WHERE id='configured-category'").query(String.class).single())
                    .isEqualTo("FLIER_ORDER_WORKFLOW");
            assertThat(unchangedRows(jdbc)).isEqualTo(before);
            String historicalOrders = allRows(jdbc);
            migrate(pg, "catalog", null);
            assertThat(allRows(jdbc)).as("production activation preserves all captured orders and retry state").isEqualTo(historicalOrders);
            assertThat(jdbc.sql("""
                    SELECT count(*) FROM catalog.catalog_orders
                    WHERE order_details_billing OR quotation_review_required OR invoice_sent_at IS NOT NULL OR invoice_sent_by IS NOT NULL
                    """).query(Integer.class).single()).as("earlier orders need reviewed billing enrollment").isZero();
        }
    }

    private static void insert(JdbcClient jdbc, String id, String category, String status, int version, String attributes) {
        jdbc.sql("""
                INSERT INTO catalog.catalog_orders(id,school_id,category,status,subtotal,gst,total_amount,form_version,
                    form_snapshot,order_selections,attributes,order_number)
                VALUES(:id,1,:category,:status,0,0,0,:version,'{"keep":"frozen form"}'::jsonb,'{}'::jsonb,
                    CAST(:attributes AS jsonb),CASE WHEN :status='DRAFT' THEN NULL ELSE :id END)
                """).param("id", id).param("category", category).param("status", status).param("version", version)
                .param("attributes", attributes).update();
        jdbc.sql("""
                INSERT INTO catalog.catalog_order_lines(order_id,school_id,line_no,option_selections,requested_book_count,
                    book_count,requested_page_count,page_count)
                VALUES(:id,1,1,'{"NUMBERING_BASED_ON":{"code":"SLIPS_AND_PAGES","label":"Slips and pages"}}'::jsonb,7,7,1,1)
                """).param("id", id).update();
    }

    private static String unchangedRows(JdbcClient jdbc) {
        // Compare all pre-existing business fields; V46 adds automation bookkeeping.
        return jdbc.sql("SELECT jsonb_agg(to_jsonb(o)-ARRAY['design_generation','operations_image_uploads','operations_admin_image_uploads','automation_refresh_pending','automation_refresh_at','automation_refresh_next_attempt_at','automation_refresh_attempts','automation_placement_recorded','automation_completion_recorded'] ORDER BY id)::text FROM catalog.catalog_orders o WHERE id NOT IN ('open','prequeued','configured-category')")
                .query(String.class).single();
    }

    private static String allRows(JdbcClient jdbc) {
        return jdbc.sql("SELECT jsonb_build_object('orders',(SELECT jsonb_agg(to_jsonb(o)-ARRAY['order_details_billing','quotation_review_required','invoice_sent_at','invoice_sent_by'] ORDER BY id) FROM catalog.catalog_orders o),'queue',(SELECT jsonb_agg(to_jsonb(q) ORDER BY order_id) FROM catalog.order_workflow_creation_queue q))::text")
                .query(String.class).single();
    }

    private static void replay(PostgreSQLContainer<?> pg) throws Exception {
        try (var input = PrintOrderDetailsMigrationTest.class.getResourceAsStream("/db/migration/catalog/V42__print_order_details_and_tie_workflows.sql");
             var connection = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())) {
            assertThat(input).isNotNull();
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute(new String(input.readAllBytes(), StandardCharsets.UTF_8));
            }
            connection.commit();
        }
    }

    private static void migrate(PostgreSQLContainer<?> pg, String schema, String version) {
        var configuration = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
                .schemas(schema).defaultSchema(schema).locations("classpath:db/migration/" + schema);
        if (version != null) configuration.target(version);
        configuration.load().migrate();
    }
}
