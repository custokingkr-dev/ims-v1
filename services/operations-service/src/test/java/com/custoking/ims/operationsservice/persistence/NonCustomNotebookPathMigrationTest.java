package com.custoking.ims.operationsservice.persistence;

import com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NonCustomNotebookPathMigrationTest {
    @Test void openPathsRetireEvidenceAndAdvanceWithConfiguredClocksWithoutChangingTerminalHistory() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker not available");
        try (var pg = new PostgreSQLContainer<>("postgres:16")) {
            pg.start();migrate(pg, "26");
            var jdbc = JdbcClient.create(new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword()));
            long planning = insert(jdbc, "planning", 10, 5, false, "IN_PROGRESS", "Asia/Kolkata");
            long retired = insert(jdbc, "retired", 10, 7, false, "IN_PROGRESS", "Asia/Kolkata");
            long weekdays = insert(jdbc, "weekdays", 20, 8, false, "IN_PROGRESS", "America/New_York");
            long disabled = insert(jdbc, "no-clock", 30, 9, false, "IN_PROGRESS", "UTC");
            long follow = insert(jdbc, "follow", 10, 10, false, "IN_PROGRESS", "UTC");
            long completed = insert(jdbc, "completed", 10, 12, false, "COMPLETED", "UTC");
            long cancelled = insert(jdbc, "cancelled", 10, 7, false, "CANCELLED", "UTC");
            long customized = insert(jdbc, "customized", 10, 7, true, "IN_PROGRESS", "UTC");
            jdbc.sql("INSERT INTO workflow.workflow_school_step_sla(school_id,definition_id,step_order,sla_value,sla_unit,updated_by) VALUES (20,'NOTEBOOK_ORDER_TRACKER',10,1,'WORKING_DAYS',1),(30,'NOTEBOOK_ORDER_TRACKER',10,NULL,NULL,1)").update();
            String evidence = snapshot(jdbc, retired, "step_order BETWEEN 6 AND 9");
            String terminal = snapshot(jdbc, completed, "true"), cancelledBefore = snapshot(jdbc, cancelled, "true"), customizedBefore = snapshot(jdbc, customized, "true");
            var originalFollowStart = jdbc.sql("SELECT started_at FROM workflow.workflow_instance_steps WHERE instance_id=:id AND step_order=10").param("id", follow).query(OffsetDateTime.class).single();
            migrate(pg, null);
            assertEquals(10, current(jdbc, retired));
            assertEquals(10, current(jdbc, weekdays));assertEquals(10, current(jdbc, disabled));
            assertEquals(5, current(jdbc, planning));assertEquals(7, current(jdbc, customized));
            assertEquals(evidence, snapshot(jdbc, retired, "step_order BETWEEN 6 AND 9"), "Retirement preserves every original field");
            var immutable = assertThrows(org.springframework.dao.DataAccessException.class,
                    () -> jdbc.sql("UPDATE workflow.workflow_instance_steps SET data='{}'::jsonb WHERE instance_id=:id AND step_order=7").param("id", retired).update());
            assertEquals("55000", ((java.sql.SQLException) immutable.getMostSpecificCause()).getSQLState());
            assertEquals(terminal, snapshot(jdbc, completed, "true"));assertEquals(cancelledBefore, snapshot(jdbc, cancelled, "true"));assertEquals(customizedBefore, snapshot(jdbc, customized, "true"));
            for (long id : List.of(planning, retired, weekdays, disabled, follow)) {
                assertEquals(5L, jdbc.sql("SELECT count(*) FROM workflow.workflow_instance_steps WHERE instance_id=:id AND retired_at IS NULL").param("id", id).query(Long.class).single());
                assertEquals(1L, jdbc.sql("SELECT count(*) FROM workflow.workflow_instance_steps WHERE instance_id=:id AND retired_at IS NULL AND status='ACTIVE'").param("id", id).query(Long.class).single());
                assertEquals(8L, jdbc.sql("SELECT version FROM workflow.workflow_instances WHERE id=:id").param("id", id).query(Long.class).single());
                assertEquals(8L, jdbc.sql("SELECT tracker_version FROM workflow.workflow_tracker_status_outbox WHERE order_id=:order").param("order", "migration-"+id).query(Long.class).single());
            }
            assertClock(jdbc, retired, Sla.hours(72), "Asia/Kolkata");assertClock(jdbc, weekdays, Sla.workingDays(1), "America/New_York");
            assertNull(jdbc.sql("SELECT due_at FROM workflow.workflow_instance_steps WHERE instance_id=:id AND step_order=10").param("id", disabled).query((rs,n)->rs.getObject(1,OffsetDateTime.class)).list().getFirst());
            assertEquals(originalFollowStart, jdbc.sql("SELECT started_at FROM workflow.workflow_instance_steps WHERE instance_id=:id AND step_order=10").param("id", follow).query(OffsetDateTime.class).single(), "An already active follow-up keeps its clock");
            assertEquals("[0]", json(jdbc, planning, 5, "nonCustomPlanningChecks"));
            assertEquals("[0, 1, 2]", json(jdbc, planning, 5, "planningChecks"));
            assertEquals("[0, 6]", json(jdbc, follow, 10, "nonCustomProductionChecks"));
            assertEquals("[0, 1, 7]", json(jdbc, follow, 10, "productionChecks"));
            assertEquals(1L, jdbc.sql("SELECT count(*) FROM workflow.workflow_actions WHERE instance_id=:id AND action='NONCUSTOM_PATH_UPGRADED'").param("id", retired).query(Long.class).single());
            assertEquals(0L, jdbc.sql("SELECT count(*) FROM workflow.workflow_tracker_status_outbox WHERE order_id IN (:a,:b,:c)").param("a","migration-"+completed).param("b","migration-"+cancelled).param("c","migration-"+customized).query(Long.class).single());
        }
    }

    private static void assertClock(JdbcClient jdbc,long id,Sla sla,String zone) {
        var times=jdbc.sql("SELECT started_at,due_at FROM workflow.workflow_instance_steps WHERE instance_id=:id AND step_order=10").param("id",id)
                .query((rs,n)->new OffsetDateTime[]{rs.getObject(1,OffsetDateTime.class),rs.getObject(2,OffsetDateTime.class)}).single();
        assertEquals(sla.deadline(times[0].toInstant(),ZoneId.of(zone)),times[1].toInstant());
    }

    private static long insert(JdbcClient jdbc,String name,long school,int active,boolean custom,String status,String zone) {
        long id=jdbc.sql("INSERT INTO workflow.workflow_instances(definition_id,entity_type,entity_id,school_id,current_step,status,version) VALUES ('NOTEBOOK_ORDER_TRACKER','ITEM_ORDER',:name,:school,:active,:status,7) RETURNING id")
                .param("name",name).param("school",school).param("active",active).param("status",status).query(Long.class).single();
        jdbc.sql("INSERT INTO workflow.workflow_notebook_trackers(instance_id,school_id,order_id,customised,ordered_count,placed_at,time_zone) VALUES (:id,:school,:order,:custom,1,now(),:zone)")
                .param("id",id).param("school",school).param("order","migration-"+id).param("custom",custom).param("zone",zone).update();
        for(int step:custom?List.of(1,2,3,4,5,6,7,8,9,10,11,12):List.of(1,5,6,7,8,9,10,11,12)) {
            String state="COMPLETED".equals(status)||step<active?"COMPLETED":step==active?"ACTIVE":"LOCKED";
            jdbc.sql("INSERT INTO workflow.workflow_instance_steps(instance_id,school_id,definition_id,step_order,status,started_at,due_at,completed_at,assignee_user_id,data,version) VALUES (:id,:school,'NOTEBOOK_ORDER_TRACKER',:step,:state,CASE WHEN :state='LOCKED' THEN NULL ELSE now()-interval '1 hour' END,CASE WHEN :state='LOCKED' THEN NULL ELSE now()+interval '1 hour' END,CASE WHEN :state='COMPLETED' THEN now() ELSE NULL END,42,CAST(:data AS jsonb),3)")
                    .param("id",id).param("school",school).param("step",step).param("state",state).param("data",step==5?"{\"planningChecks\":[0,1,2]}":step==10?"{\"productionChecks\":[0,1,7]}":"{\"evidence\":\"keep original\"}").update();
        }
        return id;
    }
    private static int current(JdbcClient jdbc,long id){return jdbc.sql("SELECT current_step FROM workflow.workflow_instances WHERE id=:id").param("id",id).query(Integer.class).single();}
    private static String json(JdbcClient jdbc,long id,int step,String key){return jdbc.sql("SELECT (data->:key)::text FROM workflow.workflow_instance_steps WHERE instance_id=:id AND step_order=:step").param("id",id).param("step",step).param("key",key).query(String.class).single();}
    private static String snapshot(JdbcClient jdbc,long id,String predicate){return jdbc.sql("SELECT jsonb_agg(to_jsonb(s)-'retired_at'-'retired_reason' ORDER BY step_order)::text FROM workflow.workflow_instance_steps s WHERE instance_id=:id AND "+predicate).param("id",id).query(String.class).single();}
    private static void migrate(PostgreSQLContainer<?> pg,String target){var config=Flyway.configure().dataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword()).schemas("workflow").defaultSchema("workflow").locations("classpath:db/migration/workflow");if(target!=null)config.target(target);config.load().migrate();}
}
