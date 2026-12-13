package com.custoking.ims.operationsservice.persistence;

import com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla;
import com.custoking.ims.operationsservice.application.orderworkflow.timing.WorkflowTimingScope;
import com.custoking.ims.operationsservice.application.orderworkflow.template.WorkflowTemplates;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import java.util.concurrent.*;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;

class WorkflowTimingProfilesIntegrationTest {
    static PostgreSQLContainer<?> pg;
    static DriverManagerDataSource ds;
    static final String GENERAL=WorkflowTemplates.GENERAL_ITEM;
    static final WorkflowTimingScope BELT=WorkflowTimingScope.of(GENERAL,"BELTS",null),TIE=WorkflowTimingScope.of(GENERAL,"TIES",null);

    @BeforeAll static void start() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker required");
        pg=new PostgreSQLContainer<>("postgres:16");pg.start();
        var admin=JdbcClient.create(new DriverManagerDataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword()));
        admin.sql("CREATE ROLE workflow_owner LOGIN PASSWORD 'owner_test' NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB").update();
        admin.sql("GRANT CREATE ON DATABASE "+pg.getDatabaseName()+" TO workflow_owner").update();
        Flyway.configure().dataSource(pg.getJdbcUrl(),"workflow_owner","owner_test").schemas("workflow").defaultSchema("workflow").locations("classpath:db/migration/workflow").load().migrate();
        ds=new DriverManagerDataSource(pg.getJdbcUrl(),"workflow_owner","owner_test");
    }
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    @BeforeEach void seed(){tx(jdbc->{
        jdbc.sql("TRUNCATE workflow.workflow_category_school_sla,workflow.workflow_category_step_sla").update();jdbc.sql("DELETE FROM workflow.workflow_school_step_sla").update();
        jdbc.sql("UPDATE workflow.workflow_steps SET default_sla_value=2,default_sla_unit='HOURS' WHERE step_order IN (1,2,5)").update();
        jdbc.sql("INSERT INTO workflow.workflow_school_step_sla(school_id,definition_id,step_order,sla_value,sla_unit) VALUES (7,:def,1,6,'HOURS'),(8,:def,1,4,'HOURS')").param("def",GENERAL).update();return null;});}
    static <T>T tx(Function<JdbcClient,T> action){return new TransactionTemplate(new DataSourceTransactionManager(ds)).execute(status->{var jdbc=JdbcClient.create(ds);jdbc.sql("SET LOCAL app.bypass_rls='on'").update();return action.apply(jdbc);});}
    static void assertNumericEquals(long expected,Number actual){assertEquals(expected,actual.longValue());}
    static WorkflowTimingRepository repo(JdbcClient jdbc){return new WorkflowTimingRepository(jdbc,"workflow");}
    static WorkflowTimingRepository.Slot first(WorkflowTimingScope scope,long school){return tx(jdbc->repo(jdbc).slots(scope,school).stream().filter(s->s.step()==1).findFirst().orElseThrow());}

    @Test void firstScopedWriteSnapshotsSharedValuesWithoutChangingAnotherCategory(){
        assertEquals(2,first(BELT,7).defaultSla().orElseThrow().value());assertEquals(6,first(BELT,7).effective().orElseThrow().value());
        tx(jdbc->{repo(jdbc).setDefault(BELT,1,Sla.hours(3),11);return null;});
        assertEquals(3,first(BELT,7).defaultSla().orElseThrow().value());assertEquals(6,first(BELT,7).effective().orElseThrow().value());
        assertEquals(2,first(TIE,7).defaultSla().orElseThrow().value());
        tx(jdbc->{jdbc.sql("UPDATE workflow.workflow_steps SET default_sla_value=22 WHERE definition_id=:def AND step_order=1").param("def",GENERAL).update();jdbc.sql("UPDATE workflow.workflow_school_step_sla SET sla_value=9 WHERE school_id=7 AND definition_id=:def AND step_order=1").param("def",GENERAL).update();return null;});
        assertEquals(3,first(BELT,7).defaultSla().orElseThrow().value());assertEquals(6,first(BELT,7).effective().orElseThrow().value());
        assertEquals(22,first(TIE,7).defaultSla().orElseThrow().value());assertEquals(9,first(TIE,7).effective().orElseThrow().value());
    }
    @Test void schoolChangesAndUseDefaultAreCategoryAndSchoolSpecific(){
        tx(jdbc->{repo(jdbc).setSchool(BELT,7,1,Sla.hours(11),11);return null;});
        assertEquals(11,first(BELT,7).effective().orElseThrow().value());assertEquals(6,first(TIE,7).effective().orElseThrow().value());assertEquals(4,first(BELT,8).effective().orElseThrow().value());
        tx(jdbc->{repo(jdbc).clearSchool(BELT,7,1,11);return null;});assertFalse(first(BELT,7).overridden());assertEquals(2,first(BELT,7).effective().orElseThrow().value());
        tx(jdbc->{repo(jdbc).clearSchool(TIE,7,1,11);return null;});assertFalse(first(TIE,7).overridden());assertEquals(2,first(TIE,7).effective().orElseThrow().value());assertEquals(4,first(TIE,8).effective().orElseThrow().value());
    }
    @Test void customisedAndNonCustomisedNotebookDefaultsNeverShareWrites(){
        var customised=WorkflowTimingScope.of(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",true);var plain=WorkflowTimingScope.of(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",false);
        tx(jdbc->{repo(jdbc).setDefault(customised,5,Sla.hours(20),11);repo(jdbc).setDefault(plain,5,Sla.hours(8),11);return null;});
        assertNumericEquals(20,tx(jdbc->repo(jdbc).slots(customised,7L).stream().filter(s->s.step()==5).findFirst().orElseThrow().effective().orElseThrow().value()));
        assertNumericEquals(8,tx(jdbc->repo(jdbc).slots(plain,7L).stream().filter(s->s.step()==5).findFirst().orElseThrow().effective().orElseThrow().value()));
        assertNumericEquals(2,tx(jdbc->jdbc.sql("SELECT default_sla_value FROM workflow.workflow_steps WHERE definition_id='NOTEBOOK_ORDER_TRACKER' AND step_order=5").query(Integer.class).single()));
    }
    @Test void explicitNoTimerRemainsAnOverrideAndCanReturnToDefault(){
        tx(jdbc->{repo(jdbc).setSchool(BELT,7,1,null,11);return null;});assertTrue(first(BELT,7).overridden());assertTrue(first(BELT,7).effective().isEmpty());
        tx(jdbc->{repo(jdbc).clearSchool(BELT,7,1,11);return null;});assertFalse(first(BELT,7).overridden());assertEquals(2,first(BELT,7).effective().orElseThrow().value());
    }
    @Test void concurrentFirstWritesNeverResetAnEditedProfile()throws Exception{
        var start=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
        try{
            var a=pool.submit(()->{start.await();return tx(jdbc->{repo(jdbc).setDefault(BELT,1,Sla.hours(10),11);return 1;});});
            var b=pool.submit(()->{start.await();return tx(jdbc->{repo(jdbc).setDefault(BELT,2,Sla.hours(12),12);return 1;});});
            start.countDown();a.get(20,TimeUnit.SECONDS);b.get(20,TimeUnit.SECONDS);
            assertEquals(10,first(BELT,7).defaultSla().orElseThrow().value());assertNumericEquals(12,tx(jdbc->repo(jdbc).slots(BELT,7L).stream().filter(s->s.step()==2).findFirst().orElseThrow().defaultSla().orElseThrow().value()));
            assertEquals(6,first(BELT,7).effective().orElseThrow().value());assertNumericEquals(9,tx(jdbc->jdbc.sql("SELECT count(*) FROM workflow.workflow_category_step_sla").query(Integer.class).single()));
            assertNumericEquals(2,tx(jdbc->jdbc.sql("SELECT count(*) FROM workflow.workflow_category_school_sla").query(Integer.class).single()));
        }finally{pool.shutdownNow();}
    }
    @Test void aFailedChangeRollsBackProfileDefaultsAndSchoolCopiesTogether(){
        assertThrows(IllegalStateException.class,()->tx(jdbc->{repo(jdbc).setDefault(BELT,1,Sla.hours(7),11);throw new IllegalStateException("rollback fixture");}));
        assertNumericEquals(0,tx(jdbc->jdbc.sql("SELECT count(*) FROM workflow.workflow_category_step_sla").query(Integer.class).single()));assertNumericEquals(0,tx(jdbc->jdbc.sql("SELECT count(*) FROM workflow.workflow_category_school_sla").query(Integer.class).single()));
        assertEquals(6,first(BELT,7).effective().orElseThrow().value());
    }
    @Test void ordinaryOwnerForcedRlsExposesOnlyPermittedSchoolOverrides(){
        tx(jdbc->{assertFalse(jdbc.sql("SELECT rolsuper OR rolbypassrls FROM pg_roles WHERE rolname=current_user").query(Boolean.class).single());repo(jdbc).setDefault(BELT,1,Sla.hours(3),11);assertEquals(2,jdbc.sql("SELECT count(*) FROM pg_class WHERE relnamespace='workflow'::regnamespace AND relname IN ('workflow_category_step_sla','workflow_category_school_sla') AND relforcerowsecurity AND relrowsecurity").query(Integer.class).single());return null;});
        new TransactionTemplate(new DataSourceTransactionManager(ds)).executeWithoutResult(status->{var jdbc=JdbcClient.create(ds);jdbc.sql("SET LOCAL app.bypass_rls='off'").update();jdbc.sql("SET LOCAL app.current_school_id='7'").update();assertEquals(1,jdbc.sql("SELECT count(*) FROM workflow.workflow_category_school_sla").query(Integer.class).single());assertEquals(7,jdbc.sql("SELECT school_id FROM workflow.workflow_category_school_sla").query(Long.class).single());assertEquals(0,jdbc.sql("UPDATE workflow.workflow_category_step_sla SET sla_value=44").update());});
    }
}
