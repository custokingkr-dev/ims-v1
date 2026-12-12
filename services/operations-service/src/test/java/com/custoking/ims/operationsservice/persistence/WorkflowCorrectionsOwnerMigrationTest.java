package com.custoking.ims.operationsservice.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class WorkflowCorrectionsOwnerMigrationTest {
    @Test void ordinaryOwnerBackfillsAndFencesIncompatibleCreatorsRelaysAndReopens() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker required");
        try(var pg=new PostgreSQLContainer<>("postgres:16")) {
            pg.start();
            var admin=JdbcClient.create(new DriverManagerDataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword()));
            admin.sql("CREATE ROLE workflow_owner LOGIN PASSWORD 'owner_test' NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB").update();
            admin.sql("GRANT CREATE ON DATABASE "+pg.getDatabaseName()+" TO workflow_owner").update();
            migrate(pg,"26");
            var ds=new SingleConnectionDataSource(pg.getJdbcUrl(),"workflow_owner","owner_test",true);
            try {
                var jdbc=JdbcClient.create(ds);
                assertFalse(jdbc.sql("SELECT rolsuper OR rolbypassrls FROM pg_roles WHERE rolname=current_user").query(Boolean.class).single());
                jdbc.sql("SET app.bypass_rls='on'").update();
                long notebook=notebook(jdbc,"owner-notebook");
                long bill=other(jdbc,"owner-bill","BILL_BOOK_ORDER_WORKFLOW","BILLBOOKS",8,"{\"finalChecks\":[0],\"signOff\":{\"by\":7}}");
                long follow=other(jdbc,"owner-bill-follow","BILL_BOOK_ORDER_WORKFLOW","BILLBOOKS",7,"{\"followUpChecks\":[0,1,2,3]}");
                long belt=other(jdbc,"owner-belt","GENERAL_ITEM_ORDER_WORKFLOW","BELTS",7,"{\"followUpChecks\":[0,1,2,3]}");
                jdbc.sql("INSERT INTO workflow.workflow_tracker_status_outbox(order_id,school_id,status,tracker_version,attempts,next_attempt_at) VALUES ('owner-notebook',10,'PRE_PRINT_QUALITY_GATE',7,1,now()+interval '1 hour')").update();
                String before=rows(jdbc,notebook,"step_order BETWEEN 6 AND 9");
                jdbc.sql("SET app.bypass_rls='off'").update();
                migrate(pg,null);
                jdbc.sql("SET app.bypass_rls='on'").update();
                assertAll(
                    ()->assertEquals(5,jdbc.sql("SELECT count(*) FROM workflow.workflow_instance_steps WHERE instance_id=:id AND retired_at IS NULL").param("id",notebook).query(Integer.class).single()),
                    ()->assertEquals("[]",field(jdbc,bill,"billBookFinalChecks")),
                    ()->assertNotNull(field(jdbc,bill,"legacyBillBookFinalSignOff")),
                    ()->assertEquals("[2]",field(jdbc,follow,"billBookFollowUpChecks")),
                    ()->assertEquals("[]",field(jdbc,belt,"beltFollowUpChecks")));
                // A pre-migration in-flight claim cannot acknowledge the newer replacement row.
                assertEquals(8L,jdbc.sql("SELECT tracker_version FROM workflow.workflow_tracker_status_outbox WHERE order_id='owner-notebook'").query(Long.class).single());
                assertEquals(0,jdbc.sql("DELETE FROM workflow.workflow_tracker_status_outbox WHERE order_id='owner-notebook' AND tracker_version=7").update());
                // The old binary increments its attempt lease before calling the peer. That write must now fail.
                var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
                // The old create transaction tries to insert nine rows; its forbidden sixth stage rolls everything back.
                assertAll(
                    ()->refused(()->jdbc.sql("UPDATE workflow.workflow_tracker_status_outbox SET attempts=attempts+1,next_attempt_at=now()+interval '2 minutes' WHERE order_id='owner-notebook'").update()),
                    ()->refused(()->tx.executeWithoutResult(s->notebook(jdbc,"old-create-window"))),
                    ()->new OrderWorkflowRepository(jdbc,JsonMapper.builder().build(),"workflow").lockStepsAfter(notebook,5));
                assertEquals(0,jdbc.sql("SELECT attempts FROM workflow.workflow_tracker_status_outbox WHERE order_id='owner-notebook'").query(Integer.class).single());
                tx.executeWithoutResult(s->{jdbc.sql("SET LOCAL app.workflow_path_version='27'").update();assertEquals(1,jdbc.sql("UPDATE workflow.workflow_tracker_status_outbox SET attempts=attempts+1 WHERE order_id='owner-notebook'").update());});
                assertEquals(0,jdbc.sql("SELECT count(*) FROM workflow.workflow_notebook_trackers WHERE order_id='old-create-window'").query(Integer.class).single());
                refused(()->jdbc.sql("UPDATE workflow.workflow_instance_steps SET data=jsonb_set(data,'{planningChecks}','[0,1,2]') WHERE instance_id=:id AND step_order=5").param("id",notebook).update());
                refused(()->jdbc.sql("UPDATE workflow.workflow_instance_steps SET status='COMPLETED' WHERE instance_id=:id AND step_order=10").param("id",notebook).update());
                // Reopening the upgraded notebook must lock only its visible later stages.
                assertEquals(before,rows(jdbc,notebook,"step_order BETWEEN 6 AND 9"));
                assertEquals("LOCKED",jdbc.sql("SELECT status FROM workflow.workflow_instance_steps WHERE instance_id=:id AND step_order=10").param("id",notebook).query(String.class).single());
            } finally {ds.destroy();}
        }
    }
    private static void refused(Runnable action){var ex=assertThrows(DataAccessException.class,action::run);assertEquals("55000",((java.sql.SQLException)ex.getMostSpecificCause()).getSQLState());}
    private static long instance(JdbcClient jdbc,String order,String definition,String category,int active,boolean custom){
        long id=jdbc.sql("INSERT INTO workflow.workflow_instances(definition_id,entity_type,entity_id,school_id,current_step,status,version) VALUES (:def,'ITEM_ORDER',:order,10,:step,'IN_PROGRESS',7) RETURNING id")
                .param("def",definition).param("order",order).param("step",active).query(Long.class).single();
        jdbc.sql("INSERT INTO workflow.workflow_notebook_trackers(instance_id,school_id,order_id,customised,ordered_count,placed_at,time_zone,definition_id,category_code,item_code,item_noun) VALUES (:id,10,:order,:custom,1,now(),'UTC',:def,:category,'ITM','item')")
                .param("id",id).param("order",order).param("custom",custom).param("def",definition).param("category",category).update();return id;
    }
    private static long notebook(JdbcClient jdbc,String order){
        long id=instance(jdbc,order,"NOTEBOOK_ORDER_TRACKER","NOTEBOOKS",7,false);
        jdbc.sql("INSERT INTO workflow.workflow_instance_steps(instance_id,school_id,definition_id,step_order,status,started_at,completed_at,data) SELECT :id,10,'NOTEBOOK_ORDER_TRACKER',step_order,CASE WHEN step_order<7 THEN 'COMPLETED' WHEN step_order=7 THEN 'ACTIVE' ELSE 'LOCKED' END,CASE WHEN step_order<=7 THEN now() ELSE NULL END,CASE WHEN step_order<7 THEN now() ELSE NULL END,'{}'::jsonb FROM workflow.workflow_steps WHERE definition_id='NOTEBOOK_ORDER_TRACKER' AND step_order NOT BETWEEN 2 AND 4 ORDER BY step_order").param("id",id).update();return id;
    }
    private static long other(JdbcClient jdbc,String order,String definition,String category,int step,String data){
        long id=instance(jdbc,order,definition,category,step,true);
        jdbc.sql("INSERT INTO workflow.workflow_instance_steps(instance_id,school_id,definition_id,step_order,status,started_at,data) VALUES (:id,10,:def,:step,'ACTIVE',now(),CAST(:data AS jsonb))")
                .param("id",id).param("def",definition).param("step",step).param("data",data).update();return id;
    }
    private static String field(JdbcClient jdbc,long id,String key){return jdbc.sql("SELECT (data->:key)::text FROM workflow.workflow_instance_steps WHERE instance_id=:id").param("id",id).param("key",key).query((rs,n)->rs.getString(1)).list().getFirst();}
    private static String rows(JdbcClient jdbc,long id,String predicate){return jdbc.sql("SELECT jsonb_agg(to_jsonb(s)-'retired_at'-'retired_reason' ORDER BY step_order)::text FROM workflow.workflow_instance_steps s WHERE instance_id=:id AND "+predicate).param("id",id).query(String.class).single();}
    private static void migrate(PostgreSQLContainer<?> pg,String target){var cfg=Flyway.configure().dataSource(pg.getJdbcUrl(),"workflow_owner","owner_test").schemas("workflow").defaultSchema("workflow").locations("classpath:db/migration/workflow");if(target!=null)cfg.target(target);cfg.load().migrate();}
}
