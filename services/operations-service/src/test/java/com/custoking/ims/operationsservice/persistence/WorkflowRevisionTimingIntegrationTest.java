package com.custoking.ims.operationsservice.persistence;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.template.*;
import com.custoking.ims.operationsservice.application.orderworkflow.timing.WorkflowTimingScope;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.custoking.ims.operationsservice.persistence.WorkflowConfigurationIntegrationTest.*;

class WorkflowRevisionTimingIntegrationTest {
    final WorkflowConfigurationCompiler compiler=new WorkflowConfigurationCompiler();
    @BeforeAll static void start(){WorkflowConfigurationIntegrationTest.start();tx(j->{repo(j).bootstrap(new WorkflowConfigurationCompiler());return null;});}
    @AfterAll static void stop(){WorkflowConfigurationIntegrationTest.stop();}
    Scope scope(){return new Scope(WorkflowTemplates.GENERAL_ITEM,"TIME_"+UUID.randomUUID().toString().replace("-","").toUpperCase(Locale.ROOT),null);}
    static WorkflowTimingScope oldScope(Scope s){return new WorkflowTimingScope(s.definitionId(),s.categoryCode(),s.customised());}
    static WorkflowTimingRepository old(JdbcClient j){return new WorkflowTimingRepository(j,"workflow");}
    RevisionView publish(Scope s,UUID current,Document copy){
        return tx(j->{var doc=copy==null?compiler.seed(s):copy;if(copy==null){var all=new ArrayList<>(doc.stages());var extra=compiler.newStage("New stage",Phase.PRODUCTION);extra=new Stage(extra.key(),extra.spec().withDefaultSla(Sla.hours(13)),List.of(),List.of(),Map.of(),List.of(),null);all.add(1,extra);doc=new Document(doc.name(),doc.introMessage(),all);}
            var d=repo(j).create(s,doc,Protection.FULL,7);return repo(j).publish(d.id(),0,current,7,compiler);});
    }
    @Test void publicationMapsDefaultsAndEverySchoolOverrideByStableIdentity(){
        var s=scope();tx(j->{old(j).setDefault(oldScope(s),1,Sla.hours(7),7);old(j).setDefault(oldScope(s),2,Sla.hours(11),7);old(j).setSchool(oldScope(s),7,2,Sla.hours(18),7);old(j).setSchool(oldScope(s),8,2,null,7);return null;});
        var revision=publish(s,null,null);
        tx(j->{var timing=repo(j).timings();var school7=timing.slots(s,revision,7L);var shifted=school7.stream().filter(v->v.step()==3).findFirst().orElseThrow();assertEquals(11,shifted.defaultSla().orElseThrow().value());assertEquals(18,shifted.effective().orElseThrow().value());assertTrue(shifted.overridden());assertEquals(13,school7.stream().filter(v->v.step()==2).findFirst().orElseThrow().effective().orElseThrow().value());
            var school8=timing.slots(s,revision,8L).stream().filter(v->v.step()==3).findFirst().orElseThrow();assertTrue(school8.overridden());assertTrue(school8.effective().isEmpty());return null;});
    }
    @Test void eachRevisionHasIndependentTimingsAndResetDistinguishesNoTimer(){
        var s=scope();var first=publish(s,null,null);String key=first.compiled().stageKeys().get(1);
        tx(j->{var timing=repo(j).timings();timing.setDefault(s,first,key,0,Sla.hours(20),7);timing.setSchool(s,first,7,key,1,null,7);var slot=timing.slots(s,first,7L).getFirst();assertTrue(slot.overridden());assertTrue(slot.effective().isEmpty());timing.clearSchool(s,first,7,key,2,7);assertFalse(timing.slots(s,first,7L).getFirst().overridden());assertEquals(20,timing.slots(s,first,7L).getFirst().effective().orElseThrow().value());return null;});
        assertEquals(409,assertThrows(ResponseStatusException.class,()->tx(j->{repo(j).timings().setDefault(s,first,key,0,Sla.hours(2),7);return null;})).getStatusCode().value());
        var second=publish(s,first.id(),first.compiled().document());
        tx(j->{var timing=repo(j).timings();assertEquals(20,timing.slots(s,second,7L).getFirst().effective().orElseThrow().value());timing.setDefault(s,second,key,0,Sla.hours(30),7);assertEquals(20,timing.slots(s,first,7L).getFirst().effective().orElseThrow().value());return null;});
    }
    @Test void copyingAnotherCategoryDoesNotCopyItsSchoolOverrides(){
        var a=scope();var source=publish(a,null,null);String key=source.compiled().stageKeys().get(1);
        tx(j->{repo(j).timings().setSchool(a,source,7,key,0,Sla.hours(80),7);return null;});
        var b=scope();tx(j->{old(j).setDefault(oldScope(b),1,Sla.hours(5),7);old(j).setSchool(oldScope(b),7,1,Sla.hours(9),7);return null;});
        var target=publish(b,null,source.compiled().document());
        tx(j->{assertEquals(9,repo(j).timings().slots(b,target,7L).getFirst().effective().orElseThrow().value());return null;});
        assertEquals(400,assertThrows(ResponseStatusException.class,()->tx(j->repo(j).timings().slots(a,target,7L))).getStatusCode().value());
    }
    @Test void selectedOriginalProfileIsVersionedAndOldScopedAndSharedWritersFailClosed(){
        var s=scope();tx(j->{old(j).setDefault(oldScope(s),1,Sla.hours(7),7);return null;});var original=tx(j->repo(j).revision(WorkflowConfigurationPolicy.bootstrapSeed(s,false).id()));
        tx(j->{repo(j).timings().ensure(s,original,7);return null;});
        assertThrows(org.springframework.dao.DataAccessException.class,()->tx(j->j.sql("UPDATE workflow.workflow_category_step_sla SET sla_value=9 WHERE definition_id=:definition AND category_code=:category").param("definition",s.definitionId()).param("category",s.categoryCode()).update()));
        assertThrows(org.springframework.dao.DataAccessException.class,()->tx(j->j.sql("UPDATE workflow.workflow_steps SET default_sla_value=9 WHERE definition_id=:definition AND step_order=1").param("definition",s.definitionId()).update()));
        assertEquals(409,assertThrows(ResponseStatusException.class,()->tx(j->{old(j).setDefault(oldScope(s),1,Sla.hours(9),7);return null;})).getStatusCode().value());
    }
    @Test void anInFlightOldSharedWriterCannotSlipPastOriginalInitialization()throws Exception{
        var s=new Scope(WorkflowTemplates.FLIER,"TIME_RACE",null);var original=tx(j->repo(j).revision(WorkflowConfigurationPolicy.bootstrapSeed(s,false).id()));
        var pool=Executors.newSingleThreadExecutor();var started=new CountDownLatch(1);var future=new java.util.concurrent.atomic.AtomicReference<Future<Integer>>();
        try{tx(j->{repo(j).timings().ensure(s,original,7);future.set(pool.submit(()->tx(oldJdbc->{started.countDown();return oldJdbc.sql("UPDATE workflow.workflow_steps SET default_sla_value=9 WHERE definition_id=:definition AND step_order=1").param("definition",s.definitionId()).update();})));
                try{assertTrue(started.await(5,TimeUnit.SECONDS));assertThrows(TimeoutException.class,()->future.get().get(150,TimeUnit.MILLISECONDS));}catch(InterruptedException e){throw new IllegalStateException(e);}return null;});
            var failed=assertThrows(ExecutionException.class,()->future.get().get(5,TimeUnit.SECONDS));assertInstanceOf(org.springframework.dao.DataAccessException.class,failed.getCause());
            tx(j->{assertNotEquals(9,repo(j).timings().slots(s,original,7L).getFirst().defaultSla().orElseThrow().value());return null;});
        }finally{pool.shutdownNow();}
    }
    @Test void notebookVariantsAndRetainedOriginalPathHaveIndependentProfiles(){
        var custom=new Scope(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",true);var plain=new Scope(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",false);
        var customRevision=tx(j->repo(j).revision(WorkflowConfigurationPolicy.bootstrapSeed(custom,false).id()));
        var plainRevision=tx(j->repo(j).revision(WorkflowConfigurationPolicy.bootstrapSeed(plain,false).id()));
        var retained=tx(j->repo(j).revision(WorkflowConfigurationPolicy.bootstrapSeed(plain,true).id()));
        tx(j->{var timing=repo(j).timings();timing.ensure(custom,customRevision,7);timing.ensure(plain,plainRevision,7);timing.ensure(plain,retained,7);
            timing.setDefault(plain,plainRevision,plainRevision.compiled().stageKeys().get(5),0,Sla.hours(37),7);
            assertEquals(List.of(1,5,10,11,12),timing.slots(plain,plainRevision,null).stream().map(WorkflowTimingRepository.Slot::step).toList());
            assertEquals(9,timing.slots(plain,retained,null).size());assertEquals(12,timing.slots(custom,customRevision,null).size());
            assertEquals(37,timing.slots(plain,plainRevision,null).stream().filter(s->s.step()==5).findFirst().orElseThrow().effective().orElseThrow().value());
            assertNotEquals(37,timing.slots(plain,retained,null).stream().filter(s->s.step()==5).findFirst().orElseThrow().effective().orElseThrow().value());
            assertNotEquals(37,timing.slots(custom,customRevision,null).stream().filter(s->s.step()==5).findFirst().orElseThrow().effective().orElseThrow().value());return null;});
    }
    @Test void schoolValuesHaveForcedTenantRlsAndOnlySetupCanChangeThem(){
        var s=scope();var revision=publish(s,null,null);var key=revision.compiled().stageKeys().get(1);
        tx(j->{repo(j).timings().setSchool(s,revision,7,key,0,Sla.hours(9),7);repo(j).timings().setSchool(s,revision,8,key,1,null,7);return null;});
        new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(ds)).executeWithoutResult(x->{
            var j=JdbcClient.create(ds);j.sql("SET LOCAL app.bypass_rls='off'").update();j.sql("SET LOCAL app.current_school_id='7'").update();j.sql("SET LOCAL app.workflow_revision_timings='v1'").update();
            assertEquals(List.of(7L),j.sql("SELECT school_id FROM workflow.workflow_revision_school_sla WHERE revision_id=:revision").param("revision",revision.id()).query(Long.class).list());
            assertEquals(0,j.sql("UPDATE workflow.workflow_revision_school_sla SET sla_value=42,sla_unit='HOURS' WHERE revision_id=:revision").param("revision",revision.id()).update());
            assertEquals(0,j.sql("UPDATE workflow.workflow_revision_step_sla SET sla_value=42,sla_unit='HOURS' WHERE revision_id=:revision").param("revision",revision.id()).update());
        });
    }
}
