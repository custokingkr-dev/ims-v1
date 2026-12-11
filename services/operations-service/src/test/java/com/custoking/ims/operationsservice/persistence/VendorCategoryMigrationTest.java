package com.custoking.ims.operationsservice.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VendorCategoryMigrationTest {
    @Test void suppliedLabelsKeepExistingMembershipsSelectionsAndStableCodes() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker not available");
        try (var pg = new PostgreSQLContainer<>("postgres:16")) {
            pg.start();
            migrate(pg, "23");
            var jdbc = JdbcClient.create(new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword()));
            jdbc.sql("INSERT INTO workflow.workflow_vendor_categories (code, name, sort_order) VALUES ('CUSTOM_SUPPLIES', 'Custom supplies', 88)").update();
            jdbc.sql("UPDATE workflow.workflow_vendor_categories SET active = false WHERE code = 'FILE_MAKERS'").update();
            long vendor = jdbc.sql("INSERT INTO workflow.workflow_vendors (name, phone) VALUES ('Archived supplier', '9876543210') RETURNING id")
                    .query(Long.class).single();
            jdbc.sql("INSERT INTO workflow.workflow_vendor_category_members VALUES (:v, 'SASHES')").param("v", vendor).update();
            long instance = jdbc.sql("INSERT INTO workflow.workflow_instances (definition_id, entity_type, entity_id, school_id, current_step, status) "
                    + "VALUES ('NOTEBOOK_ORDER_TRACKER', 'NOTEBOOK_ORDER', 'NB-MIGRATION', 10, 1, 'IN_PROGRESS') RETURNING id").query(Long.class).single();
            String selections = "{\"SASHES\":[" + vendor + "],\"BOARD_SUPPLIERS\":[1]}";
            jdbc.sql("INSERT INTO workflow.workflow_notebook_trackers (instance_id, school_id, order_id, customised, ordered_count, placed_at, "
                            + "time_zone, definition_id, category_code, item_code, item_noun, vendor_selections) VALUES (:id, 10, 'NB-MIGRATION', true, 1200, now(), "
                            + "'Asia/Kolkata', 'NOTEBOOK_ORDER_TRACKER', 'NOTEBOOKS', 'NB', 'notebook', CAST(:selections AS jsonb))")
                    .param("id", instance).param("selections", selections).update();
            String before = jdbc.sql("SELECT vendor_selections::text FROM workflow.workflow_notebook_trackers WHERE instance_id = :id")
                    .param("id", instance).query(String.class).single();
            migrate(pg, null);
            assertEquals(List.of("DIGITAL PRINTING", "FLEX", "DIGITAL PRINTERS", "TROPHY/MEDALS", "CAPS", "REGULAR UNIFORM FABRIC", "STATIONARY",
                    "ID CARDS", "TAILOR", "TIE/BELT", "BILL BOOKS", "SINGLE COLOR OFFSET", "FLUTE BOARDS", "NOTEBOOK BINDER", "COSTUMES",
                    "TWO WHEELER SCOOTY KOLKATA", "TAXY KOLKATA", "PHOTOGRAPHER", "TRANSPORTER", "HYD READYMADE", "FABRIC DISTRIBUTER",
                    "DUPLEX BOARD", "LAMINATION", "PAPER", "OFFSET PRINTER", "DUPLEX BOARDS", "LASER PRINTING", "PHOTOPAPER PRINTING", "BATCH", "FILES", "SINGLE COLOR PRINTER"),
                    jdbc.sql("SELECT name FROM workflow.workflow_vendor_categories WHERE sort_order <= 31 ORDER BY sort_order").query(String.class).list());
            assertEquals(37, jdbc.sql("SELECT count(*) FROM workflow.workflow_vendor_categories").query(Integer.class).single());
            assertEquals(6, jdbc.sql("SELECT count(*) FROM workflow.workflow_vendor_categories WHERE NOT active").query(Integer.class).single());
            assertEquals("Custom supplies|88|true", jdbc.sql("SELECT name || '|' || sort_order || '|' || active FROM workflow.workflow_vendor_categories WHERE code = 'CUSTOM_SUPPLIES'").query(String.class).single());
            assertFalse(jdbc.sql("SELECT active FROM workflow.workflow_vendor_categories WHERE code = 'FILE_MAKERS'").query(Boolean.class).single());
            assertEquals("DUPLEX BOARD", jdbc.sql("SELECT name FROM workflow.workflow_vendor_categories WHERE code = 'BOARD_SUPPLIERS'").query(String.class).single());
            assertEquals("NOTEBOOK BINDER", jdbc.sql("SELECT name FROM workflow.workflow_vendor_categories WHERE code = 'BINDERS'").query(String.class).single());
            assertEquals(1, jdbc.sql("SELECT count(*) FROM workflow.workflow_vendor_category_members WHERE vendor_id = :v AND category_code = 'SASHES'")
                    .param("v", vendor).query(Integer.class).single());
            assertEquals(before, jdbc.sql("SELECT vendor_selections::text FROM workflow.workflow_notebook_trackers WHERE instance_id = :id")
                    .param("id", instance).query(String.class).single());
            assertTrue(jdbc.sql("SELECT count(*) > 0 FROM workflow.workflow_vendor_category_members WHERE category_code = 'BOARD_SUPPLIERS'").query(Boolean.class).single());
        }
    }

    private static void migrate(PostgreSQLContainer<?> pg, String version) {
        var config = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword()).schemas("workflow").defaultSchema("workflow")
                .locations("classpath:db/migration/workflow");
        if (version != null) config.target(version);
        config.load().migrate();
    }
}
