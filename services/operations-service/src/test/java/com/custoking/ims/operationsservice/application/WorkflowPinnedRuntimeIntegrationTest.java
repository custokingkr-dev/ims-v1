package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.template.*;
import com.custoking.ims.operationsservice.persistence.*;
import com.custoking.ims.operationsservice.security.TenantContext;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.custoking.ims.operationsservice.application.OrderWorkflowServiceIntegrationTest.*;

/** Uses the real existing owner fixture without inheriting/repeating its test cases. */
class WorkflowPinnedRuntimeIntegrationTest {
    static WorkflowConfigurationRepository configs;static OrderWorkflowRepository orders;static WorkflowRuntimeResolver runtime;
    final WorkflowConfigurationCompiler compiler=new WorkflowConfigurationCompiler();
    @BeforeAll static void start()throws Exception{
        OrderWorkflowServiceIntegrationTest.setUp();
        var jdbc=JdbcClient.create(dataSource);configs=new WorkflowConfigurationRepository(jdbc,MAPPER,"workflow");orders=new OrderWorkflowRepository(jdbc,MAPPER,"workflow");
        transactions.executeWithoutResult(x->configs.bootstrap(new WorkflowConfigurationCompiler()));
        runtime=new WorkflowRuntimeResolver(configs,orders);
        service=serviceWith(orders,new StaffNames(ids->Map.of(),CLOCK));service.configureRuntime(runtime);statuses.configureRuntime(runtime);
    }
    @BeforeEach void prepare(){new OrderWorkflowServiceIntegrationTest().reset();now=Instant.now();}
    @AfterEach void clear(){WorkflowRevisionContext.clear();TenantContext.clear();}
    @AfterAll static void stop(){new OrderWorkflowServiceIntegrationTest().reset();OrderWorkflowServiceIntegrationTest.tearDown();DRAFT_IDS.clear();}
    Scope scope(){return new Scope(WorkflowTemplates.GENERAL_ITEM,"PIN_"+UUID.randomUUID().toString().replace("-","").toUpperCase(Locale.ROOT),null);}
    RevisionView publish(Scope s,String label,UUID assignment){
        asSetup();return transactions.execute(x->{var doc=compiler.seed(s);var stages=new ArrayList<>(doc.stages());stages.add(1,compiler.newStage(label,Phase.PRODUCTION));
            var draft=configs.create(s,new Document(doc.name(),doc.introMessage(),stages),Protection.FULL,SUPER);return configs.publish(draft.id(),0,assignment,SUPER,compiler);});
    }
    String place(Scope s,OffsetDateTime at){
        String id="PIN-"+ORDERS.incrementAndGet();asNobody();ELIGIBLE.add(OP_A+":7:"+s.categoryCode());
        service.create(command(id,s,at));return id;
    }
    OrderWorkflowService.CreateWorkflow command(String id,Scope s,OffsetDateTime at){return new OrderWorkflowService.CreateWorkflow(id,7,Boolean.TRUE.equals(s.customised()),1000,at,"Asia/Kolkata",77L,OP_A,"Fixture school",s.definitionId(),s.categoryCode(),"ZZZ","fixture",null,List.of());}
    static int status(Runnable action){return assertThrows(ResponseStatusException.class,action::run).getStatusCode().value();}

    @Test void existingAndDelayedOrdersKeepOriginalWhileNewPlacementsPinPublishedVersion(){
        var s=scope();var before=OffsetDateTime.now().minusMinutes(1);String existing=place(s,before);var revision=publish(s,"Packing review",null);
        String delayed=place(s,before);String fresh=place(s,revision.publishedAt().plusSeconds(1));asSetup();
        var old=service.runtime(existing);var late=service.runtime(delayed);var current=service.runtime(fresh);
        assertFalse(old.configured());assertEquals(old.revisionId(),late.revisionId());assertEquals(9,old.template().steps().size());
        assertTrue(current.configured());assertEquals(revision.id(),current.revisionId());assertEquals(10,current.template().steps().size());assertEquals("Packing review",current.template().steps().get(1).title());
        assertEquals(s.definitionId(),current.view().definitionId());assertEquals(current.template().steps().size(),current.stageKeys().size());
    }
    @Test void publishingAgainAndCreationRetriesNeverRepinExistingOrders(){
        var s=scope();var one=publish(s,"First revision",null);String id=place(s,one.publishedAt().plusSeconds(1));var two=publish(s,"Second revision",one.id());
        asNobody();assertFalse(service.create(command(id,s,two.publishedAt().plusSeconds(1))).created());
        asSetup();assertEquals(one.id(),service.runtime(id).revisionId());String next=place(s,two.publishedAt().plusSeconds(1));asSetup();assertEquals(two.id(),service.runtime(next).revisionId());
    }
    @Test void configuredCommandsRequireTheRevisionAndProjectCustomStageMetadata(){
        var s=scope();var revision=publish(s,"Packing review",null);String id=place(s,revision.publishedAt().plusSeconds(1));asSetup();
        assertEquals(428,status(()->service.saveStepData(id,1,Map.of("introChecks",List.of(0)),0)));
        WorkflowRevisionContext.set(UUID.randomUUID());assertEquals(409,status(()->service.saveStepData(id,1,Map.of("introChecks",List.of(0)),0)));
        WorkflowRevisionContext.set(revision.id());service.saveStepData(id,1,Map.of("introChecks",List.of(0)),0);service.completeStep(id,1,version(id,1));
        var snapshot=service.runtime(id);assertEquals("USER_",snapshot.template().steps().get(1).code().substring(0,5));
        assertEquals("Packing review",PUSHED_STEPS.getLast().stepTitle());assertEquals(2,PUSHED_STEPS.getLast().stepOrder());assertEquals(10,PUSHED_STEPS.getLast().totalSteps());
    }
    @Test void configuredOrdersStillRequireOperatorSchoolAndCategoryScopeAndHideFromOldOwners(){
        var s=scope();var revision=publish(s,"Scoped",null);String id=place(s,revision.publishedAt().plusSeconds(1));
        asScopedOperator(OP_B,"7:OTHER_CATEGORY");assertEquals(404,status(()->service.runtime(id)));
        asOperator(OP_A,7L);assertEquals(revision.id(),service.runtime(id).revisionId());
        asSetup();transactions.executeWithoutResult(x->{var jdbc=JdbcClient.create(dataSource);jdbc.sql("SET LOCAL app.workflow_configuration=''").update();assertEquals(0,jdbc.sql("SELECT count(*) FROM workflow.workflow_notebook_trackers WHERE order_id=:id").param("id",id).query(Integer.class).single());});
    }
    @Test void configuredStagesCanActivateWhenTheCategoryAlreadyHasATimingProfile(){
        var s=scope();asSetup();transactions.executeWithoutResult(x->orders.timings().setDefault(new com.custoking.ims.operationsservice.application.orderworkflow.timing.WorkflowTimingScope(s.definitionId(),s.categoryCode(),null),1,com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla.hours(7),SUPER));
        var revision=publish(s,"Packing",null);var id=place(s,revision.publishedAt().plusSeconds(1));asSetup();assertEquals("ACTIVE",step(service.runtime(id).view(),1).status());
    }
    @Test void concurrentConfiguredCreationReturnsOnePinnedInstance()throws Exception{
        var s=scope();var revision=publish(s,"Concurrent",null);var id="PIN-RACE-"+ORDERS.incrementAndGet();var placed=command(id,s,revision.publishedAt().plusSeconds(1));
        var start=new java.util.concurrent.CountDownLatch(1);var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try{var futures=java.util.stream.IntStream.range(0,2).mapToObj(i->pool.submit(()->{start.await();return service.create(placed);})).toList();start.countDown();var a=futures.get(0).get(10,java.util.concurrent.TimeUnit.SECONDS);var b=futures.get(1).get(10,java.util.concurrent.TimeUnit.SECONDS);assertEquals(a.instanceId(),b.instanceId());assertNotEquals(a.created(),b.created());asSetup();assertEquals(revision.id(),service.runtime(id).revisionId());}finally{pool.shutdownNow();}
    }
}
