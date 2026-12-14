package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.*;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla;
import com.custoking.ims.operationsservice.infrastructure.*;
import com.custoking.ims.operationsservice.persistence.*;
import com.custoking.ims.operationsservice.outbox.OutboxWriter;
import com.custoking.ims.operationsservice.security.TenantContext;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static com.custoking.ims.operationsservice.application.OrderWorkflowServiceIntegrationTest.*;

/** Actual PostgreSQL queue/occurrence transactions with bounded fixtures for Catalogue and Identity. */
class WorkflowAutomationDeadlinesIntegrationTest {
    static JdbcClient jdbc;static OrderWorkflowRepository orders;static WorkflowRuntimeResolver runtime;
    CatalogOrderGateway peer;OperatorDirectoryClient directory;OrderAutomationPolicy policy;WorkflowAutomationDeadlines worker;
    WorkflowAutomationDeadlineRepository queue;OutboxWriter outbox;
    final Map<String,String> required=new HashMap<>(),states=new HashMap<>();final Map<String,Long> schools=new HashMap<>();
    final Map<String,Long> sourceVersions=new HashMap<>();
    @BeforeAll static void start()throws Exception{
        OrderWorkflowServiceIntegrationTest.setUp();jdbc=JdbcClient.create(dataSource);orders=new OrderWorkflowRepository(jdbc,MAPPER,"workflow");
        var configs=new WorkflowConfigurationRepository(jdbc,MAPPER,"workflow");transactions.executeWithoutResult(x->configs.bootstrap(new WorkflowConfigurationCompiler()));runtime=new WorkflowRuntimeResolver(configs,orders);
        owner.sql("CREATE SCHEMA firefighting").update();owner.sql("GRANT USAGE ON SCHEMA firefighting TO app_rt").update();
        owner.sql("CREATE TABLE firefighting.outbox_events(id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,event_key text,event_type text,aggregate_type text,aggregate_id text,school_id bigint,payload jsonb,trace_parent text,trace_state text)").update();
    }
    @AfterAll static void stop(){OrderWorkflowServiceIntegrationTest.tearDown();}
    @BeforeEach void prepare(){
        new OrderWorkflowServiceIntegrationTest().reset();now=Instant.parse("2026-12-15T10:00:00Z");
        owner.sql("UPDATE workflow.workflow_instances SET status='COMPLETED' WHERE status='IN_PROGRESS'").update();
        owner.sql("UPDATE workflow.workflow_automation_deadlines SET refresh_at=now()+interval '100 years',claim_token=NULL,claim_until=NULL").update();
        owner.sql("DELETE FROM firefighting.outbox_events").update();
        peer=mock(CatalogOrderGateway.class);directory=mock(OperatorDirectoryClient.class);
        when(peer.whatsappContext(anyString())).thenAnswer(call->{
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());assertEquals(0,pool.getHikariPoolMXBean().getActiveConnections());
            String order=call.getArgument(0);return new CatalogOrderGateway.WhatsappContext(order,schools.get(order),"Fixture School",null,required.get(order),states.getOrDefault(order,"ORDER_DETAILS"));
        });
        when(directory.whatsappRecipients(anyLong(),anyString(),any())).thenAnswer(call->{assertFalse(TransactionSynchronizationManager.isActualTransactionActive());return List.of(
            new OperatorDirectoryClient.WhatsappContact(OP_A,"Operator","OPERATIONS",null,false,0,null),
            new OperatorDirectoryClient.WhatsappContact(42,"Admin","OPERATOR_SUPERADMIN",null,false,0,null));});
        service=serviceWith(orders,new StaffNames(ids->Map.of(),CLOCK));service.configureRuntime(runtime);
        policy=new OrderAutomationPolicy(orders,runtime,peer,directory,transactions,CLOCK);queue=new WorkflowAutomationDeadlineRepository(jdbc,"workflow");outbox=spy(new OutboxWriter(jdbc,MAPPER,"firefighting"));
        worker=new WorkflowAutomationDeadlines(queue,orders,policy,outbox,transactions.getTransactionManager(),CLOCK);
    }
    @AfterEach void clear(){TenantContext.clear();WorkflowRevisionContext.clear();}
    String place(String zone){
        String id="AUTO-"+ORDERS.incrementAndGet();schools.put(id,10L);asNobody();
        service.create(new OrderWorkflowService.CreateWorkflow(id,10,false,100,OffsetDateTime.parse("2026-12-14T00:00:00Z"),zone,77L,OP_A,"Fixture",GENERAL,"CERTIFICATES","CF","certificate",null,List.of()));return id;
    }
    void due(String order){owner.sql("UPDATE workflow.workflow_automation_deadlines SET refresh_at=now()-interval '1 second',claim_until=NULL WHERE order_id=:order").param("order",order).update();}
    void refresh(String order){worker.refresh(order,sourceVersions.merge(order,1L,Long::sum),now);}
    int events(){return owner.sql("SELECT count(*) FROM firefighting.outbox_events WHERE event_type='order.automation.v1'").query(Integer.class).single();}
    String payload(String key){return owner.sql("SELECT payload->>:key FROM firefighting.outbox_events ORDER BY id DESC LIMIT 1").param("key",key).query(String.class).single();}
    @Test void requiredDateWinsAndDateOnlyExpiresAtNextLocalMidnight(){
        String id=place("Asia/Kolkata");required.put(id,"2026-12-16");assertEquals(1,worker.drain(1));assertEquals(0,events());
        assertEquals("2026-12-16",owner.sql("SELECT completion_date::text FROM workflow.workflow_automation_deadlines WHERE order_id=:order").param("order",id).query(String.class).single());
        now=Instant.parse("2026-12-16T18:29:59Z");due(id);worker.drain(1);assertEquals(0,events());
        now=Instant.parse("2026-12-16T18:30:00Z");due(id);worker.drain(1);assertEquals(1,events());
        assertEquals("2026-12-16T18:30:00Z",payload("occurredAt"));assertEquals("2026-12-16",payload("completionDate"));
        due(id);worker.drain(1);assertEquals(1,events());
    }
    @Test void initialAlreadyOverdueOrdersHaveNoBacklogButLateDateEditCreatesCurrentOccurrence(){
        String id=place("UTC");required.put(id,"2026-12-10");worker.drain(1);assertEquals(0,events());
        required.put(id,"2026-12-11");refresh(id);worker.drain(1);assertEquals(1,events());assertEquals(now.toString(),payload("occurredAt"));
        required.put(id,"2026-12-25");refresh(id);worker.drain(1);
        required.put(id,"2026-12-11");refresh(id);worker.drain(1);assertEquals(1,events(),"Returning to the same effective expired date never replays it");
    }
    @Test void delayedSourceHintKeepsOriginalTimeAndOldOrDuplicateVersionsDoNotResetTheDeadline(){
        String id=place("UTC");required.put(id,"2026-12-16");worker.drain(1);
        var previousDue=owner.sql("SELECT due_at FROM workflow.workflow_automation_deadlines WHERE order_id=:id").param("id",id).query(OffsetDateTime.class).single();
        Instant changedAt=now.minus(Duration.ofMinutes(20));required.put(id,"2026-12-14");worker.refresh(id,7,changedAt);
        long revision=owner.sql("SELECT revision FROM workflow.workflow_automation_deadlines WHERE order_id=:id").param("id",id).query(Long.class).single();
        worker.refresh(id,7,now);worker.refresh(id,6,now);
        assertEquals(revision,owner.sql("SELECT revision FROM workflow.workflow_automation_deadlines WHERE order_id=:id").param("id",id).query(Long.class).single());
        assertEquals(previousDue,owner.sql("SELECT due_at FROM workflow.workflow_automation_deadlines WHERE order_id=:id").param("id",id).query(OffsetDateTime.class).single());
        assertEquals(changedAt,owner.sql("SELECT changed_at FROM workflow.workflow_automation_deadlines WHERE order_id=:id").param("id",id).query(OffsetDateTime.class).single().toInstant());
        worker.drain(1);assertEquals(1,events());assertEquals(changedAt.toString(),payload("occurredAt"));
    }
    @Test void sourceHintRetryAfterOutboxFailureCannotResetTheOriginalLatenessWindow(){
        String id=place("UTC");required.put(id,"2026-12-16");worker.drain(1);Instant changedAt=now.minus(Duration.ofMinutes(20));
        required.put(id,"2026-12-14");worker.refresh(id,9,changedAt);
        doThrow(new IllegalStateException("outbox unavailable")).when(outbox).append(anyString(),anyString(),anyString(),anyString(),anyLong(),anyMap());
        assertEquals(0,worker.drain(1));assertEquals(0,events());
        now=now.plus(Duration.ofHours(1));worker.refresh(id,9,now);
        doCallRealMethod().when(outbox).append(anyString(),anyString(),anyString(),anyString(),anyLong(),anyMap());due(id);worker.drain(1);
        assertEquals(1,events());assertEquals(changedAt.toString(),payload("occurredAt"));
    }
    @Test void bodylessHintsCannotAuthorizeAnInitialOverdueBacklogOrResetSourceTime(){
        String id=place("UTC");required.put(id,"2026-12-10");
        Instant captured=owner.sql("SELECT changed_at FROM workflow.workflow_automation_deadlines WHERE order_id=:id").param("id",id).query(OffsetDateTime.class).single().toInstant();
        worker.refresh(id);worker.refresh(id);worker.drain(1);assertEquals(0,events());
        assertEquals(captured,owner.sql("SELECT changed_at FROM workflow.workflow_automation_deadlines WHERE order_id=:id").param("id",id).query(OffsetDateTime.class).single().toInstant());
        required.put(id,"2026-12-11");Instant changedAt=now.minusSeconds(1200);worker.refresh(id,8,changedAt);worker.refresh(id);worker.drain(1);
        assertEquals(1,events());assertEquals(changedAt.toString(),payload("occurredAt"));
    }
    @Test void malformedOrPrematureSourceHintsFailClosed(){
        String id=place("UTC");
        assertEquals(400,assertThrows(ResponseStatusException.class,()->worker.refresh(id,-1,now)).getStatusCode().value());
        assertEquals(400,assertThrows(ResponseStatusException.class,()->worker.refresh(id,1,null)).getStatusCode().value());
        assertEquals(400,assertThrows(ResponseStatusException.class,()->worker.refresh(id,1,now.plus(Duration.ofDays(1)))).getStatusCode().value());
        assertEquals(404,assertThrows(ResponseStatusException.class,()->worker.refresh("WORKFLOW-NOT-YET-CREATED",1,now)).getStatusCode().value());
    }
    @Test void lateSourceEditBeforeInitialResolutionIsAnExplicitFutureChange(){
        String id=place("UTC");required.put(id,"2026-12-12");refresh(id);worker.drain(1);assertEquals(1,events());assertEquals(now.toString(),payload("occurredAt"));
    }
    @Test void fullApplicableSlaComesFromPlacementAndPlanningTargetDoesNotReplaceIt(){
        asSetup();service.setTimingDefault(GENERAL,"CERTIFICATES",null,1,Sla.hours(24));
        for(var stage:service.timingTemplate(GENERAL,"CERTIFICATES",null).steps())if(stage.order()!=1)service.setTimingDefault(GENERAL,"CERTIFICATES",null,stage.order(),null);
        String id=place("UTC");worker.drain(1);
        var estimate=policy.resolve(id,now,"ORDER_PLACED",10);assertEquals("2026-12-15",estimate.completionDate());assertEquals(0,events());
        now=Instant.parse("2026-12-16T00:00:00Z");due(id);worker.drain(1);assertEquals(1,events());
        asSetup();service.setTimingDefault(GENERAL,"CERTIFICATES",null,1,Sla.hours(72));worker.drain(1);
        assertEquals("2026-12-17",policy.resolve(id,now,"ORDER_PLACED",10).completionDate());assertEquals(1,events());
    }
    @Test void currentTerminalAndReplannedOrdersAreSuppressedAndUnknownDatesRetry(){
        String id=place("UTC");required.put(id,"2026-12-16");worker.drain(1);now=Instant.parse("2026-12-17T00:00:00Z");
        required.put(id,"2026-12-20");worker.refresh(id);worker.drain(1);assertEquals(0,events());
        required.put(id,"2026-12-16");states.put(id,"CANCELLED");worker.refresh(id);worker.drain(1);assertEquals(0,events());
        assertEquals("SUPPRESSED",policy.resolve(id,now,"ESTIMATED_COMPLETION_OVERDUE",10).status());
        states.put(id,"ORDER_DETAILS");required.put(id,"invalid-date");worker.refresh(id);assertEquals(0,worker.drain(1));assertEquals(0,events());
    }
    @Test void policyUsesCurrentLogicalIdentitiesWithoutWhatsappConsentAndEnforcesSchoolScope(){
        String id=place("UTC");required.put(id,"2026-12-20");
        var resolved=policy.resolve(id,now,"ORDER_PLACED",10);assertEquals(List.of("SCHOOL","OPERATOR:10","OPERATOR_SUPERADMIN:42"),resolved.recipients().stream().map(OrderAutomationPolicy.Recipient::key).toList());
        assertTrue(resolved.recipients().stream().allMatch(OrderAutomationPolicy.Recipient::identityEligible));
        assertEquals(404,assertThrows(ResponseStatusException.class,()->policy.resolve(id,now,"ORDER_PLACED",11)).getStatusCode().value());
        when(directory.whatsappRecipients(10,"CERTIFICATES",OP_A)).thenReturn(List.of());
        assertFalse(policy.resolve(id,now,"ORDER_PLACED",10).recipients().stream().filter(r->r.role().equals("OPERATOR")).findFirst().orElseThrow().identityEligible());
        states.put(id,"COMPLETED");assertEquals("SUPPRESSED",policy.resolve(id,now,"OPERATIONS_IMAGE_UPLOADED",10).status());assertEquals("COMPLETED",policy.resolve(id,now,"ORDER_COMPLETED",10).status());
    }
    @Test void supportedLegacyLifecycleEventsResolveWithoutAWorkflowAndUseOnlyKnownRecipients(){
        String id="LEGACY-"+ORDERS.incrementAndGet();
        var placed=new CatalogOrderGateway.WhatsappContext(id,10,"Legacy School",null,"2026-12-20","PLACED","UNIFORMS","UN-42","uniform",null,null,7L);
        doAnswer(call->{assertFalse(TransactionSynchronizationManager.isActualTransactionActive());assertEquals(0,pool.getHikariPoolMXBean().getActiveConnections());return placed;}).when(peer).whatsappContext(id);
        doReturn(List.of(new OperatorDirectoryClient.WhatsappContact(42,"Admin","OPERATOR_SUPERADMIN",null,false,0,null))).when(directory).whatsappRecipients(10,"UNIFORMS",null);
        var placement=policy.resolve(id,now,"ORDER_PLACED",10);
        assertEquals("PLACED",placement.status());assertEquals("UNIFORMS",placement.categoryCode());assertEquals("UN-42",placement.orderNumber());assertEquals("uniform",placement.itemLabel());assertNull(placement.timeZone());
        assertEquals(List.of("SCHOOL","OPERATOR_SUPERADMIN:42"),placement.recipients().stream().map(OrderAutomationPolicy.Recipient::key).toList());
        assertTrue(placement.recipients().stream().allMatch(OrderAutomationPolicy.Recipient::identityEligible));
        assertEquals(0,owner.sql("SELECT count(*) FROM workflow.workflow_notebook_trackers WHERE order_id=:id").param("id",id).query(Integer.class).single());
        var completed=new CatalogOrderGateway.WhatsappContext(id,10,"Legacy School",null,"2026-12-20","DELIVERED","UNIFORMS","UN-42","uniform",null,null,8L);
        doReturn(completed).when(peer).whatsappContext(id);
        assertEquals("DELIVERED",policy.resolve(id,now,"ORDER_COMPLETED",10).status());
        assertEquals("SUPPRESSED",policy.resolve(id,now,"ORDER_PLACED",10).status());
        assertEquals("SUPPRESSED",policy.resolve(id,now,"ESTIMATED_COMPLETION_OVERDUE",10).status());
    }
    @Test void legacyPolicyChecksCurrentAssignmentEligibilityAndAuthoritativeSchoolScope(){
        String id="LEGACY-"+ORDERS.incrementAndGet();
        var context=new CatalogOrderGateway.WhatsappContext(id,10,"Legacy School",null,null,"PLACED","UNIFORMS",null,"uniform",OP_A,null,7L);
        doReturn(context).when(peer).whatsappContext(id);
        var active=policy.resolve(id,now,"ORDER_PLACED",10);
        assertTrue(active.recipients().stream().filter(r->"OPERATOR:10".equals(r.key())).findFirst().orElseThrow().identityEligible());
        verify(directory).whatsappRecipients(10,"UNIFORMS",OP_A);
        doReturn(List.of()).when(directory).whatsappRecipients(10,"UNIFORMS",OP_A);
        assertFalse(policy.resolve(id,now,"ORDER_PLACED",10).recipients().stream().filter(r->"OPERATOR:10".equals(r.key())).findFirst().orElseThrow().identityEligible());
        assertEquals(404,assertThrows(ResponseStatusException.class,()->policy.resolve(id,now,"ORDER_PLACED",11)).getStatusCode().value());
        doReturn(new CatalogOrderGateway.WhatsappContext(id,10,"Legacy School",null,null,"CANCELLED","UNIFORMS",null,"uniform",OP_A,null,8L)).when(peer).whatsappContext(id);
        assertEquals("SUPPRESSED",policy.resolve(id,now,"ORDER_COMPLETED",10).status());
    }
    @Test void legacyPolicyRetriesWhenSourceChangesDuringRecipientResolution(){
        String id="LEGACY-"+ORDERS.incrementAndGet();
        var before=new CatalogOrderGateway.WhatsappContext(id,10,"Legacy School",null,null,"PLACED","UNIFORMS",null,"uniform",null,null,7L);
        var after=new CatalogOrderGateway.WhatsappContext(id,10,"Legacy School",null,null,"CANCELLED","UNIFORMS",null,"uniform",null,null,8L);
        doReturn(before,after).when(peer).whatsappContext(id);doReturn(List.of()).when(directory).whatsappRecipients(10,"UNIFORMS",null);
        assertEquals(503,assertThrows(ResponseStatusException.class,()->policy.resolve(id,now,"ORDER_PLACED",10)).getStatusCode().value());
    }
    @Test void outboxFailureRollsBackOccurrenceAndRetryKeepsOriginalMidnight(){
        String id=place("UTC");required.put(id,"2026-12-15");worker.drain(1);now=Instant.parse("2026-12-16T00:00:00Z");due(id);
        doThrow(new IllegalStateException("outbox unavailable")).when(outbox).append(anyString(),anyString(),anyString(),anyString(),anyLong(),anyMap());
        assertEquals(0,worker.drain(1));assertEquals(0,events());assertEquals(0,owner.sql("SELECT count(*) FROM workflow.workflow_automation_occurrences WHERE instance_id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id)").param("id",id).query(Integer.class).single());
        doCallRealMethod().when(outbox).append(anyString(),anyString(),anyString(),anyString(),anyLong(),anyMap());now=now.plusSeconds(90);due(id);worker.drain(1);assertEquals(1,events());assertEquals("2026-12-16T00:00:00Z",payload("occurredAt"));
    }
    @Test void completionDuringPeerResolutionCannotPublishStaleOverdueWork(){
        String id=place("UTC");required.put(id,"2026-12-15");worker.drain(1);now=Instant.parse("2026-12-16T00:00:00Z");due(id);
        when(peer.whatsappContext(id)).thenAnswer(call->{assertFalse(TransactionSynchronizationManager.isActualTransactionActive());owner.sql("UPDATE workflow.workflow_instances SET status='COMPLETED' WHERE id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id)").param("id",id).update();return new CatalogOrderGateway.WhatsappContext(id,10,"Fixture",null,"2026-12-15","ORDER_DETAILS");});
        assertEquals(0,worker.drain(1));assertEquals(0,events());
    }
}
