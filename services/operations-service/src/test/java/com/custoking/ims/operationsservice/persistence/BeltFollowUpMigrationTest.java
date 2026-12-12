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

class BeltFollowUpMigrationTest {
    @Test void openBeltsRequireNewEvidenceAndOtherCategoriesAndTerminalDataStayUnchanged() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker required");
        try(var pg=new PostgreSQLContainer<>("postgres:16")) {
            pg.start();migrate(pg,"28");
            var jdbc=JdbcClient.create(new DriverManagerDataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword()));
            long belt=insert(jdbc,"BELTS","IN_PROGRESS","ACTIVE");
            long tie=insert(jdbc,"TIES","IN_PROGRESS","ACTIVE");
            long closed=insert(jdbc,"BELTS","COMPLETED","COMPLETED");
            String tieBefore=data(jdbc,tie),closedBefore=data(jdbc,closed);
            migrate(pg,null);
            assertTrue(data(jdbc,belt).contains("\"beltFollowUpChecks\": []"));
            assertTrue(data(jdbc,belt).contains("\"followUpChecks\": [0, 1, 2, 3]"));
            assertTrue(data(jdbc,belt).contains("old production note"));
            assertEquals(tieBefore,data(jdbc,tie));assertEquals(closedBefore,data(jdbc,closed));
            refused(()->jdbc.sql("UPDATE workflow.workflow_instance_steps SET data=jsonb_set(data,'{followUpChecks}','[]') WHERE instance_id=:id").param("id",belt).update());
            refused(()->complete(jdbc,belt));
            jdbc.sql("UPDATE workflow.workflow_instance_steps SET data=jsonb_set(data,'{beltFollowUpChecks}','[0,1,2,3]') WHERE instance_id=:id").param("id",belt).update();
            refused(()->complete(jdbc,belt));
            jdbc.sql("UPDATE workflow.workflow_instance_steps SET data=jsonb_set(data,'{beltFollowUpChecks}','[0,1,2,3,4]') WHERE instance_id=:id").param("id",belt).update();
            complete(jdbc,belt);
            jdbc.sql("UPDATE workflow.workflow_instance_steps SET data=jsonb_set(data,'{followUpChecks}','[0]') WHERE instance_id=:id").param("id",tie).update();
            complete(jdbc,tie);
            migrate(pg,null);
        }
    }
    private static void refused(Runnable command){var failure=assertThrows(DataAccessException.class,command::run);assertEquals("55000",((java.sql.SQLException)failure.getMostSpecificCause()).getSQLState());}
    private static void complete(JdbcClient jdbc,long id){jdbc.sql("UPDATE workflow.workflow_instance_steps SET status='COMPLETED',completed_at=now() WHERE instance_id=:id").param("id",id).update();}
    private static long insert(JdbcClient jdbc,String category,String status,String state){
        String definition="GENERAL_ITEM_ORDER_WORKFLOW";
        long id=jdbc.sql("INSERT INTO workflow.workflow_instances(definition_id,entity_type,entity_id,school_id,current_step,status) VALUES (:def,'ITEM_ORDER',:name,10,7,:status) RETURNING id")
                .param("def",definition).param("name",java.util.UUID.randomUUID().toString()).param("status",status).query(Long.class).single();
        jdbc.sql("INSERT INTO workflow.workflow_notebook_trackers(instance_id,school_id,order_id,customised,ordered_count,placed_at,time_zone,definition_id,category_code,item_code,item_noun) VALUES (:id,10,:order,true,1,now(),'UTC',:def,:category,'ITM','item')")
                .param("id",id).param("order","belt-migration-"+id).param("def",definition).param("category",category).update();
        jdbc.sql("INSERT INTO workflow.workflow_instance_steps(instance_id,school_id,definition_id,step_order,status,started_at,completed_at,data,version) VALUES (:id,10,:def,7,:state,now(),CASE WHEN :state='COMPLETED' THEN now() ELSE NULL END,'{\"followUpChecks\":[0,1,2,3],\"keep\":\"old production note\"}',3)")
                .param("id",id).param("def",definition).param("state",state).update();return id;
    }
    private static String data(JdbcClient jdbc,long id){return jdbc.sql("SELECT data::text FROM workflow.workflow_instance_steps WHERE instance_id=:id").param("id",id).query(String.class).single();}
    private static void migrate(PostgreSQLContainer<?> pg,String target){var c=Flyway.configure().dataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword()).schemas("workflow").defaultSchema("workflow").locations("classpath:db/migration/workflow");if(target!=null)c.target(target);c.load().migrate();}
}
