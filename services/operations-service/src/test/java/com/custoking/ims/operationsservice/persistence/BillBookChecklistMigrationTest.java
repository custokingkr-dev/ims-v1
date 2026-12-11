package com.custoking.ims.operationsservice.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import static org.junit.jupiter.api.Assertions.*;

class BillBookChecklistMigrationTest {
    @Test void oldChecksKeepTheirMeaningAndEvidenceWhileNewRequirementsRemainUnchecked() throws Exception {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker not available");
        try (var pg = new PostgreSQLContainer<>("postgres:16")) {
            pg.start();
            migrate(pg, "24");
            var jdbc = JdbcClient.create(new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword()));
            long active = insert(jdbc, "BILL_BOOK_ORDER_WORKFLOW", "ACTIVE", "{\"qcChecks\":[0,1,2],\"qcNotes\":\"Keep this note\",\"other\":{\"value\":42}}", "active");
            long completed = insert(jdbc, "BILL_BOOK_ORDER_WORKFLOW", "COMPLETED", "{\"qcChecks\":[2]}", "done");
            long imported = insert(jdbc, "BILL_BOOK_ORDER_WORKFLOW", "ACTIVE", "{\"qcChecks\":[2,0,0,99,\"1\"]}", "imported");
            long flier = insert(jdbc, "FLIER_ORDER_WORKFLOW", "ACTIVE", "{\"qcChecks\":[0,1,2]}", "flier");
            long malformed = insert(jdbc, "BILL_BOOK_ORDER_WORKFLOW", "ACTIVE", "{\"qcChecks\":\"old text\"}", "malformed");
            long empty = insert(jdbc, "BILL_BOOK_ORDER_WORKFLOW", "ACTIVE", "{}", "empty");
            migrate(pg, null);
            assertEquals("[0, 1, 7]", field(jdbc, active, "billBookQcChecks"));
            assertEquals("[0, 1, 2]", field(jdbc, active, "qcChecks"));
            assertEquals("Keep this note", jdbc.sql("SELECT data->>'qcNotes' FROM workflow.workflow_instance_steps WHERE instance_id=:id").param("id", active).query(String.class).single());
            assertEquals("{\"value\": 42}", field(jdbc, active, "other"));
            assertEquals("[7]", field(jdbc, completed, "billBookQcChecks"));
            assertEquals("[2]", field(jdbc, completed, "qcChecks"));
            assertEquals("COMPLETED", jdbc.sql("SELECT status FROM workflow.workflow_instance_steps WHERE instance_id=:id").param("id", completed).query(String.class).single());
            assertEquals("[0, 7]", field(jdbc, imported, "billBookQcChecks"));
            assertEquals("[2, 0, 0, 99, \"1\"]", field(jdbc, imported, "qcChecks"));
            assertEquals(8L, version(jdbc, active));
            assertEquals(8L, version(jdbc, completed));
            assertEquals("[0, 1, 2]", field(jdbc, flier, "qcChecks"));
            assertEquals(7L, version(jdbc, flier));
            assertEquals("\"old text\"", field(jdbc, malformed, "qcChecks"));
            assertEquals(7L, version(jdbc, malformed));
            assertEquals(7L, version(jdbc, empty));
            try (var in = getClass().getResourceAsStream("/db/migration/workflow/V25__bill_book_qc_checklist.sql");
                 var connection = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
                 var statement = connection.createStatement()) {
                assertNotNull(in);
                assertEquals(0, statement.executeUpdate(new String(in.readAllBytes(), StandardCharsets.UTF_8)), "A retry must not remap an already upgraded checklist");
            }
            assertEquals(8L, version(jdbc, active));
        }
    }

    private static long insert(JdbcClient jdbc, String definition, String status, String data, String name) {
        long id = jdbc.sql("INSERT INTO workflow.workflow_instances (definition_id,entity_type,entity_id,school_id,current_step,status) VALUES (:def,'ITEM_ORDER',:name,10,6,'IN_PROGRESS') RETURNING id")
                .param("def", definition).param("name", name).query(Long.class).single();
        jdbc.sql("INSERT INTO workflow.workflow_instance_steps (instance_id,school_id,definition_id,step_order,status,started_at,completed_at,data,version) VALUES (:id,10,:def,6,:status,now(),CASE WHEN :status='COMPLETED' THEN now() ELSE NULL END,CAST(:data AS jsonb),7)")
                .param("id", id).param("def", definition).param("status", status).param("data", data).update();
        return id;
    }
    private static String field(JdbcClient jdbc, long id, String key) {
        return jdbc.sql("SELECT (data -> :key)::text FROM workflow.workflow_instance_steps WHERE instance_id=:id")
                .param("id", id).param("key", key).query(String.class).single();
    }
    private static long version(JdbcClient jdbc, long id) {
        return jdbc.sql("SELECT version FROM workflow.workflow_instance_steps WHERE instance_id=:id").param("id", id).query(Long.class).single();
    }
    private static void migrate(PostgreSQLContainer<?> pg, String version) {
        var c = Flyway.configure().dataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword()).schemas("workflow").defaultSchema("workflow").locations("classpath:db/migration/workflow");
        if (version != null) c.target(version);
        c.load().migrate();
    }
}
