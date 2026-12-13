package com.custoking.ims.operationsservice.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class PrintingChecklistMigrationTest {
    record Changed(long id,String oldKey,String newKey,String mapped,String required,String original) { }

    @Test void ordinaryOwnerMapsOnlyEquivalentChecksAndProtectsTheMixedRevisionWindow() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker required");
        try(var pg=new PostgreSQLContainer<>("postgres:16")) {
            pg.start();
            var admin=JdbcClient.create(new DriverManagerDataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword()));
            admin.sql("CREATE ROLE workflow_owner LOGIN PASSWORD 'owner_test' NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB").update();
            admin.sql("GRANT CREATE ON DATABASE "+pg.getDatabaseName()+" TO workflow_owner").update();migrate(pg,"29");
            var ds=new SingleConnectionDataSource(pg.getJdbcUrl(),"workflow_owner","owner_test",true);
            try {
                var jdbc=JdbcClient.create(ds);
                assertFalse(jdbc.sql("SELECT rolsuper OR rolbypassrls FROM pg_roles WHERE rolname=current_user").query(Boolean.class).single());
                jdbc.sql("SET app.bypass_rls='on'").update();
                var changes=List.of(
                    changed(jdbc,"FLEX",3,"cdrChecks","flexCdrChecks","[]","[0,1,2]"),
                    changed(jdbc,"FLEX",6,"qcChecks","flexQcChecks","[0, 1, 2]","[0,1,2,3]"),
                    changed(jdbc,"FLEX",7,"followUpChecks","flexFollowUpChecks","[0, 1, 3]","[0,1,2,3]"),
                    changed(jdbc,"FLUTE_BOARDS",7,"followUpChecks","fluteBoardFollowUpChecks","[0, 1, 3]","[0,1,2,3]"),
                    changed(jdbc,"STANDEES",7,"followUpChecks","standeeFollowUpChecks","[0, 1, 3]","[0,1,2,3]"));
                long closed=insert(jdbc,"FLEX",6,"COMPLETED","COMPLETED","{\"qcChecks\":[0,1,2]}");
                long cancelled=insert(jdbc,"FLUTE_BOARDS",7,"CANCELLED","ACTIVE","{\"followUpChecks\":[0]}");
                long tie=insert(jdbc,"TIES",7,"IN_PROGRESS","ACTIVE","{\"followUpChecks\":[0,1,2,3]}");
                long belt=insert(jdbc,"BELTS",7,"IN_PROGRESS","ACTIVE","{\"followUpChecks\":[0,1,2,3],\"beltFollowUpChecks\":[0]}");
                long unusualQc=insert(jdbc,"FLEX",6,"IN_PROGRESS","ACTIVE","{\"qcChecks\":[0,\"1\",2,2,-1,99]}");
                long unusualFollow=insert(jdbc,"FLUTE_BOARDS",7,"IN_PROGRESS","ACTIVE","{\"followUpChecks\":[2,\"0\",null]}");
                String closedBefore=row(jdbc,closed),cancelledBefore=row(jdbc,cancelled),tieBefore=row(jdbc,tie),beltBefore=row(jdbc,belt);
                jdbc.sql("SET app.bypass_rls='off'").update();migrate(pg,null);jdbc.sql("SET app.bypass_rls='on'").update();
                for(var c:changes) {
                    assertEquals(c.mapped(),field(jdbc,c.id(),c.newKey()));
                    assertEquals(c.original(),jdbc.sql("SELECT (data-:key)::text FROM workflow.workflow_instance_steps WHERE instance_id=:id").param("key",c.newKey()).param("id",c.id()).query(String.class).single());
                    assertEquals(8L,jdbc.sql("SELECT version FROM workflow.workflow_instance_steps WHERE instance_id=:id").param("id",c.id()).query(Long.class).single());
                    refused(()->jdbc.sql("UPDATE workflow.workflow_instance_steps SET data=jsonb_set(data,ARRAY[:key],'[]'::jsonb) WHERE instance_id=:id").param("id",c.id()).param("key",c.oldKey()).update());
                    refused(()->complete(jdbc,c.id()));
                    jdbc.sql("UPDATE workflow.workflow_instance_steps SET data=jsonb_set(data,ARRAY[:key],CAST(:checks AS jsonb)) WHERE instance_id=:id").param("id",c.id()).param("key",c.newKey()).param("checks",c.required()).update();
                    complete(jdbc,c.id());
                }
                assertEquals(closedBefore,row(jdbc,closed));assertEquals(cancelledBefore,row(jdbc,cancelled));
                assertEquals(tieBefore,row(jdbc,tie));assertEquals(beltBefore,row(jdbc,belt));
                assertEquals("[0, 2]",field(jdbc,unusualQc,"flexQcChecks"),"Only distinct valid numeric indexes map");
                assertEquals("[]",field(jdbc,unusualFollow,"fluteBoardFollowUpChecks"),"Generic finishing and string indexes attest no cutting work");
                jdbc.sql("UPDATE workflow.workflow_instance_steps SET data=jsonb_set(data,'{followUpChecks}','[0]') WHERE instance_id=:id").param("id",tie).update();
                migrate(pg,null);
            } finally {ds.destroy();}
        }
    }

    private static Changed changed(JdbcClient jdbc,String category,int step,String oldKey,String newKey,String mapped,String required) {
        String ticks=step==7?"[0,1,2,3]":"[0,1,2]";
        long id=insert(jdbc,category,step,"IN_PROGRESS","ACTIVE","{\""+oldKey+"\":"+ticks+",\"keep\":\"original note\",\"cdrLink\":\"https://example.invalid/original.cdr\"}");
        return new Changed(id,oldKey,newKey,mapped,required,jdbc.sql("SELECT data::text FROM workflow.workflow_instance_steps WHERE instance_id=:id").param("id",id).query(String.class).single());
    }
    private static long insert(JdbcClient jdbc,String category,int step,String status,String state,String data) {
        String def=category.equals("FLEX")?"FLEX_ORDER_WORKFLOW":"GENERAL_ITEM_ORDER_WORKFLOW";
        long id=jdbc.sql("INSERT INTO workflow.workflow_instances(definition_id,entity_type,entity_id,school_id,current_step,status) VALUES (:def,'ITEM_ORDER',:name,10,:step,:status) RETURNING id")
                .param("def",def).param("name",java.util.UUID.randomUUID().toString()).param("step",step).param("status",status).query(Long.class).single();
        jdbc.sql("INSERT INTO workflow.workflow_notebook_trackers(instance_id,school_id,order_id,customised,ordered_count,placed_at,time_zone,definition_id,category_code,item_code,item_noun) VALUES (:id,10,:order,true,1,now(),'UTC',:def,:category,'ITM','item')")
                .param("id",id).param("order","printing-migration-"+id).param("def",def).param("category",category).update();
        jdbc.sql("INSERT INTO workflow.workflow_instance_steps(instance_id,school_id,definition_id,step_order,status,started_at,completed_at,data,version) VALUES (:id,10,:def,:step,:state,now(),CASE WHEN :state='COMPLETED' THEN now() ELSE NULL END,CAST(:data AS jsonb),7)")
                .param("id",id).param("def",def).param("step",step).param("state",state).param("data",data).update();return id;
    }
    private static void refused(Runnable command) {var ex=assertThrows(DataAccessException.class,command::run);assertEquals("55000",((java.sql.SQLException)ex.getMostSpecificCause()).getSQLState());}
    private static void complete(JdbcClient jdbc,long id) {jdbc.sql("UPDATE workflow.workflow_instance_steps SET status='COMPLETED',completed_at=now() WHERE instance_id=:id").param("id",id).update();}
    private static String row(JdbcClient jdbc,long id) {return jdbc.sql("SELECT to_jsonb(s)::text FROM workflow.workflow_instance_steps s WHERE instance_id=:id").param("id",id).query(String.class).single();}
    private static String field(JdbcClient jdbc,long id,String key) {return jdbc.sql("SELECT (data->:key)::text FROM workflow.workflow_instance_steps WHERE instance_id=:id").param("id",id).param("key",key).query((rs,n)->rs.getString(1)).list().getFirst();}
    private static void migrate(PostgreSQLContainer<?> pg,String target) {var cfg=Flyway.configure().dataSource(pg.getJdbcUrl(),"workflow_owner","owner_test").schemas("workflow").defaultSchema("workflow").locations("classpath:db/migration/workflow");if(target!=null)cfg.target(target);cfg.load().migrate();}
}
