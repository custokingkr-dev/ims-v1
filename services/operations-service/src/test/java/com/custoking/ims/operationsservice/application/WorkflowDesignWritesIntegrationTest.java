package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.*;
import com.custoking.ims.operationsservice.infrastructure.*;
import com.custoking.ims.operationsservice.persistence.*;
import com.custoking.ims.operationsservice.security.TenantContext;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.custoking.ims.operationsservice.application.OrderWorkflowServiceIntegrationTest.*;

/** Real PostgreSQL receipts, forced RLS and concurrent order locks; no peer call spans a connection. */
class WorkflowDesignWritesIntegrationTest {
    static JdbcClient jdbc;static OrderWorkflowRepository orders;static WorkflowRuntimeResolver runtime;static CatalogOrderGateway fixtureCatalog;
    WorkflowDesignWriteRepository receipts;WorkflowDesignWrites writes;CatalogOrderGateway peer;
    @BeforeAll static void start()throws Exception{
        OrderWorkflowServiceIntegrationTest.setUp();fixtureCatalog=catalog;jdbc=JdbcClient.create(dataSource);orders=new OrderWorkflowRepository(jdbc,MAPPER,"workflow");
        var configs=new WorkflowConfigurationRepository(jdbc,MAPPER,"workflow");transactions.executeWithoutResult(x->configs.bootstrap(new WorkflowConfigurationCompiler()));
        runtime=new WorkflowRuntimeResolver(configs,orders);
    }
    @AfterAll static void stop(){OrderWorkflowServiceIntegrationTest.tearDown();}
    @BeforeEach void prepare(){
        new OrderWorkflowServiceIntegrationTest().reset();
        catalog=fixtureCatalog;
        owner.sql("UPDATE workflow.workflow_design_writes SET state='ABORTED',generation=0 WHERE state='PENDING'").update();
        receipts=new WorkflowDesignWriteRepository(jdbc,"workflow");peer=mock(CatalogOrderGateway.class);
        service=serviceWith(orders,new StaffNames(ids->Map.of(),CLOCK));service.configureRuntime(runtime);service.configureDesignWrites(receipts);
        writes=new WorkflowDesignWrites(orders,receipts,service,peer,runtime,transactions.getTransactionManager());
    }
    @AfterEach void clear(){TenantContext.clear();WorkflowRevisionContext.clear();}
    UUID revision(String order){return transactions.execute(x->{orders.applyBypassScope();var t=orders.findByOrder(order,true).orElseThrow();return orders.runtimeLink(t.instanceId(),true).revisionId();});}
    UUID reserve(String order){UUID id=UUID.randomUUID();assertTrue(writes.reserve(order,id,OP_A,"OPERATIONS",revision(order)).allowed());return id;}
    void expired(){owner.sql("UPDATE workflow.workflow_design_writes SET resolve_after=now()-interval '1 second',claim_until=NULL WHERE state='PENDING'").update();}
    @Test void approvedArtworkRequiresExactOperatorSuperadminReopen(){
        String order=create(FE,true,10,OP_A);advance(order,4);
        assertFalse(service.designFileAccess(order,SUPER,"OPERATOR_SUPERADMIN",revision(order)).allowed());
        asSuper();assertEquals(403,assertThrows(ResponseStatusException.class,()->service.reopenStep(order,2,"New school design",version(order,2))).getStatusCode().value());
        asSetup();service.reopenStep(order,2,"New school design",version(order,2));
        assertTrue(service.designFileAccess(order,OP_A,"OPERATIONS",revision(order)).allowed());
        assertEquals("NOT_SENT",service.view(order).design().state());
    }
    @Test void nonCustomNotebookUsesOnlyActiveIntakeWithoutAddingADesignStage(){
        String order=create(NB,false,10,OP_A);asSetup();
        assertTrue(service.view(order).can().canManageDesignFiles());
        UUID id=reserve(order);writes.finish(order,id,"ABORTED",0);advance(order,1);
        assertFalse(service.designFileAccess(order,OP_A,"OPERATIONS",revision(order)).allowed());
        asSetup();service.reopenStep(order,1,"Correct intake artwork",version(order,1));
        assertTrue(service.designFileAccess(order,OP_A,"OPERATIONS",revision(order)).allowed());
        assertEquals(List.of(1,5,10,11,12),service.view(order).steps().stream().map(s->s.step()).toList());
    }
    @Test void pendingReceiptBlocksAdvanceApprovalReopenAndLegacySqlEvenAfterExpiry(){
        String order=create(FE,true,10,OP_A);advance(order,1);asSetup();satisfy(order,2);long version=version(order,2);reserve(order);expired();
        assertEquals(409,assertThrows(ResponseStatusException.class,()->service.completeStep(order,2,version)).getStatusCode().value());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->service.reopenStep(order,1,"Cannot bypass pending",version(order,1))).getStatusCode().value());
        assertThrows(org.springframework.dao.DataAccessException.class,()->transactions.executeWithoutResult(x->{orders.applyBypassScope();jdbc.sql("UPDATE workflow.workflow_instance_steps SET version=version+1 WHERE instance_id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id)").param("id",order).update();}));
    }
    @Test void concurrentGrantsHaveOneWinnerAndRetriesDoNotDuplicateReceipts()throws Exception{
        String order=create(FE,true,10,OP_A);UUID revision=revision(order),a=UUID.randomUUID(),b=UUID.randomUUID();
        var start=new CountDownLatch(1);try(var threads=Executors.newFixedThreadPool(2)){
            var one=threads.submit(()->{start.await();return writes.reserve(order,a,OP_A,"OPERATIONS",revision).allowed();});
            var two=threads.submit(()->{start.await();return writes.reserve(order,b,OP_A,"OPERATIONS",revision).allowed();});start.countDown();
            boolean first=one.get(10,TimeUnit.SECONDS),second=two.get(10,TimeUnit.SECONDS);assertNotEquals(first,second);
            UUID won=first?a:b;assertTrue(writes.reserve(order,won,OP_A,"OPERATIONS",revision).allowed());
            assertEquals(1,owner.sql("SELECT count(*) FROM workflow.workflow_design_writes WHERE order_id=:id").param("id",order).query(Integer.class).single());
        }
    }
    @Test void designAdvanceAndGrantHaveOneSerializedWinner()throws Exception{
        String order=create(FE,true,10,OP_A);advance(order,1);asSetup();satisfy(order,2);long version=version(order,2);UUID revision=revision(order),request=UUID.randomUUID();
        var start=new CountDownLatch(1);try(var threads=Executors.newFixedThreadPool(2)){
            var grant=threads.submit(()->{start.await();return writes.reserve(order,request,OP_A,"OPERATIONS",revision).allowed();});
            var advance=threads.submit(()->{start.await();asSetup();try{service.completeStep(order,2,version);return true;}catch(ResponseStatusException conflict){assertEquals(409,conflict.getStatusCode().value());return false;}finally{TenantContext.clear();}});
            start.countDown();assertNotEquals(grant.get(10,TimeUnit.SECONDS),advance.get(10,TimeUnit.SECONDS),"A frozen write and advancement cannot both win");
        }
    }
    @Test void committedReplacementAfterAssetPrefetchCannotAdvanceUsingItsPredecessor()throws Exception{
        String order=create(FE,true,10,OP_A);advance(order,1);asSetup();satisfy(order,2);long version=version(order,2);
        var read=new CountDownLatch(1);var release=new CountDownLatch(1);var blocking=mock(CatalogOrderGateway.class);
        when(blocking.draftImages(order)).thenAnswer(call->{assertFalse(TransactionSynchronizationManager.isActualTransactionActive());read.countDown();assertTrue(release.await(10,TimeUnit.SECONDS));return List.of(new CatalogOrderGateway.DraftImage(501,"image/png","predecessor.png"));});
        catalog=blocking;service=serviceWith(orders,new StaffNames(ids->Map.of(),CLOCK));service.configureRuntime(runtime);service.configureDesignWrites(receipts);
        try(var threads=Executors.newSingleThreadExecutor()){
            var completion=threads.submit(()->{asSetup();try{return codeOf(()->service.completeStep(order,2,version));}finally{TenantContext.clear();}});
            try{assertTrue(read.await(10,TimeUnit.SECONDS));UUID request=reserve(order);writes.finish(order,request,"COMMITTED",1);}finally{release.countDown();}
            assertEquals(OrderWorkflowService.VERSION_CONFLICT,completion.get(10,TimeUnit.SECONDS));
        }finally{catalog=fixtureCatalog;release.countDown();}
        asSetup();assertEquals(2,service.view(order).progress().currentStep());
    }
    @Test void committedReceiptInvalidatesOldStepVersionsWhileChecksumNoopDoesNot(){
        String order=create(FE,true,10,OP_A);advance(order,1);asSetup();satisfy(order,2);long before=version(order,2);
        UUID noOp=reserve(order);writes.finish(order,noOp,"COMMITTED",0);assertEquals(before,version(order,2));
        UUID changed=reserve(order);writes.finish(order,changed,"COMMITTED",1);assertTrue(version(order,2)>before);
        assertEquals(OrderWorkflowService.VERSION_CONFLICT,codeOf(()->service.completeStep(order,2,before)));
        long after=version(order,2);writes.finish(order,changed,"COMMITTED",1);assertEquals(after,version(order,2));
        assertEquals(409,assertThrows(ResponseStatusException.class,()->writes.finish(order,changed,"ABORTED",1)).getStatusCode().value());
    }
    @Test void placementGenerationBaselineMakesTheFirstChecksumNoopLeaveEvidenceUntouched(){
        String order="BASE-"+ORDERS.incrementAndGet();
        var command=new OrderWorkflowService.CreateWorkflow(order,10,true,100,PLACED,"Asia/Kolkata",77L,OP_A,"Fixture",FE,"FLIERS","FE","flier",null,List.of(),5L);
        asNobody();service.create(command);asSetup();long before=version(order,1);
        UUID id=reserve(order);writes.finish(order,id,"COMMITTED",5);assertEquals(before,version(order,1));
        service.create(new OrderWorkflowService.CreateWorkflow(order,10,true,100,PLACED,"Asia/Kolkata",77L,OP_A,"Fixture",FE,"FLIERS","FE","flier",null,List.of(),999L));
        assertEquals(5,owner.sql("SELECT design_generation FROM workflow.workflow_instances WHERE id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id)").param("id",order).query(Long.class).single());
    }
    @Test void expiredGrantCanOnlyReleaseThroughAtomicCatalogueReceiptResolution(){
        String order=create(FE,true,10,OP_A);UUID id=reserve(order);expired();
        when(peer.resolveDesignWrite(order,id)).thenAnswer(call->{assertFalse(TransactionSynchronizationManager.isActualTransactionActive());assertEquals(0,pool.getHikariPoolMXBean().getActiveConnections());return new CatalogOrderGateway.DesignWriteResolution("COMMITTED",7);});
        assertEquals(1,writes.reconcile(10));assertEquals("COMMITTED",owner.sql("SELECT state FROM workflow.workflow_design_writes WHERE request_id=:id").param("id",id).query(String.class).single());
        assertEquals(7,owner.sql("SELECT design_generation FROM workflow.workflow_instances WHERE id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id)").param("id",order).query(Long.class).single());
    }
    @Test void unavailableReceiptNeverTimeoutUnlocksAndAbortAllowsFreshGrant(){
        String order=create(FE,true,10,OP_A);UUID id=reserve(order);expired();when(peer.resolveDesignWrite(order,id)).thenThrow(new IllegalStateException("offline"));
        assertEquals(0,writes.reconcile(10));assertFalse(writes.reserve(order,UUID.randomUUID(),OP_A,"OPERATIONS",revision(order)).allowed());
        expired();doReturn(new CatalogOrderGateway.DesignWriteResolution("ABORTED",0)).when(peer).resolveDesignWrite(order,id);assertEquals(1,writes.reconcile(10));reserve(order);
    }
    @Test void scopeRolesAndWorkflowRevisionFailClosed(){
        String order=create(FE,true,10,OP_A);
        assertFalse(writes.reserve(order,UUID.randomUUID(),OP_B,"OPERATIONS",revision(order)).allowed());
        assertFalse(writes.reserve(order,UUID.randomUUID(),SUPER,"SUPERADMIN",revision(order)).allowed());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->writes.reserve(order,UUID.randomUUID(),OP_A,"OPERATIONS",UUID.randomUUID())).getStatusCode().value());
        advance(order,1);UUID compatible=UUID.randomUUID();assertTrue(writes.reserve(order,compatible,SUPER,"SUPERADMIN",revision(order)).allowed());writes.finish(order,compatible,"ABORTED",0);
    }
}
