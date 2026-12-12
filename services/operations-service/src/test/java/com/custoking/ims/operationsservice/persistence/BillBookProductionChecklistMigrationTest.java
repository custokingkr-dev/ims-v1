package com.custoking.ims.operationsservice.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.*;

class BillBookProductionChecklistMigrationTest {
    @Test void newMeaningsPreserveOldEvidenceRequireFreshApprovalAndRejectOldRevisionWrites() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker required");
        try(var pg=new PostgreSQLContainer<>("postgres:16")) {
            pg.start();migrate(pg,"27");
            var jdbc=JdbcClient.create(new DriverManagerDataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword()));
            long follow=insert(jdbc,"BILL_BOOK_ORDER_WORKFLOW",7,"IN_PROGRESS","ACTIVE","{\"followUpChecks\":[0,1,2,3],\"keep\":\"old note\"}");
            long approval=insert(jdbc,"BILL_BOOK_ORDER_WORKFLOW",8,"IN_PROGRESS","ACTIVE","{\"finalChecks\":[0],\"signOff\":{\"by\":100,\"at\":\"2026-12-12T10:00:00Z\"},\"finalValidationNotes\":\"keep approval notes\"}");
            long closed=insert(jdbc,"BILL_BOOK_ORDER_WORKFLOW",7,"COMPLETED","COMPLETED","{\"followUpChecks\":[0,1,2,3]}");
            long other=insert(jdbc,"FLIER_ORDER_WORKFLOW",7,"IN_PROGRESS","ACTIVE","{\"followUpChecks\":[0,1,2,3]}");
            String oldClosed=data(jdbc,closed),oldOther=data(jdbc,other);
            migrate(pg,null);
            assertEquals("[2]",field(jdbc,follow,"billBookFollowUpChecks"));
            assertEquals("[0, 1, 2, 3]",field(jdbc,follow,"followUpChecks"));
            assertEquals("[]",field(jdbc,approval,"billBookFinalChecks"));
            assertFalse(jdbc.sql("SELECT jsonb_exists(data,'signOff') FROM workflow.workflow_instance_steps WHERE instance_id=:id").param("id",approval).query(Boolean.class).single());
            assertNotNull(field(jdbc,approval,"legacyBillBookFinalSignOff"));
            assertTrue(data(jdbc,approval).contains("keep approval notes"));
            assertEquals(oldClosed,data(jdbc,closed));assertEquals(oldOther,data(jdbc,other));
            refused(()->jdbc.sql("UPDATE workflow.workflow_instance_steps SET data=jsonb_set(data,'{followUpChecks}','[]') WHERE instance_id=:id").param("id",follow).update());
            refused(()->complete(jdbc,follow));
            jdbc.sql("UPDATE workflow.workflow_instance_steps SET data=jsonb_set(data,'{billBookFollowUpChecks}','[0,1,2,3]') WHERE instance_id=:id").param("id",follow).update();
            complete(jdbc,follow);
            refused(()->complete(jdbc,approval));
            jdbc.sql("UPDATE workflow.workflow_instance_steps SET data=jsonb_set(data,'{billBookFinalChecks}','[0,1,2,3]') WHERE instance_id=:id").param("id",approval).update();
            refused(()->complete(jdbc,approval));
            jdbc.sql("UPDATE workflow.workflow_instance_steps SET data=jsonb_set(data,'{signOff}','{\"by\":101,\"at\":\"2026-12-13T00:00:00Z\"}') WHERE instance_id=:id").param("id",approval).update();
            complete(jdbc,approval);
        }
    }
    private static void refused(Runnable command){var failure=assertThrows(DataAccessException.class,command::run);assertEquals("55000",((java.sql.SQLException)failure.getMostSpecificCause()).getSQLState());}
    private static void complete(JdbcClient jdbc,long id){jdbc.sql("UPDATE workflow.workflow_instance_steps SET status='COMPLETED',completed_at=now() WHERE instance_id=:id").param("id",id).update();}
    private static long insert(JdbcClient jdbc,String definition,int step,String status,String state,String data){
        long id=jdbc.sql("INSERT INTO workflow.workflow_instances(definition_id,entity_type,entity_id,school_id,current_step,status) VALUES (:def,'ITEM_ORDER',:name,10,:step,:status) RETURNING id")
                .param("def",definition).param("name",java.util.UUID.randomUUID().toString()).param("step",step).param("status",status).query(Long.class).single();
        jdbc.sql("INSERT INTO workflow.workflow_notebook_trackers(instance_id,school_id,order_id,customised,ordered_count,placed_at,time_zone,definition_id,category_code,item_code,item_noun) VALUES (:id,10,:order,true,1,now(),'UTC',:def,:category,'BBK','bill book')")
                .param("id",id).param("order","bill-migration-"+id).param("def",definition).param("category",definition.startsWith("BILL")?"BILLBOOKS":"FLIERS").update();
        jdbc.sql("INSERT INTO workflow.workflow_instance_steps(instance_id,school_id,definition_id,step_order,status,started_at,completed_at,data,version) VALUES (:id,10,:def,:step,:state,now(),CASE WHEN :state='COMPLETED' THEN now() ELSE NULL END,CAST(:data AS jsonb),3)")
                .param("id",id).param("def",definition).param("step",step).param("state",state).param("data",data).update();return id;
    }
    private static String data(JdbcClient jdbc,long id){return jdbc.sql("SELECT data::text FROM workflow.workflow_instance_steps WHERE instance_id=:id").param("id",id).query(String.class).single();}
    private static String field(JdbcClient jdbc,long id,String key){return jdbc.sql("SELECT (data->:key)::text FROM workflow.workflow_instance_steps WHERE instance_id=:id").param("id",id).param("key",key).query((rs,n)->rs.getString(1)).list().getFirst();}
    private static void migrate(PostgreSQLContainer<?> pg,String target){var c=Flyway.configure().dataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword()).schemas("workflow").defaultSchema("workflow").locations("classpath:db/migration/workflow");if(target!=null)c.target(target);c.load().migrate();}
}
