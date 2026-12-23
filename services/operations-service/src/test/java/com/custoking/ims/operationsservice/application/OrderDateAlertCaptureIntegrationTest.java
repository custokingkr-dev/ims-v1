package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.whatsapp.OrderDateAlertEvent;
import com.custoking.ims.operationsservice.persistence.OrderDateAlertRepository;
import com.custoking.ims.operationsservice.application.orderworkflow.template.WorkflowTemplates;
import com.custoking.ims.operationsservice.infrastructure.CatalogOrderGateway;
import com.custoking.ims.operationsservice.infrastructure.OperatorDirectoryClient;
import com.custoking.ims.operationsservice.infrastructure.PlatformDateAlertClient;
import com.custoking.ims.operationsservice.security.TenantContext;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.time.OffsetDateTime;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

@SpringBootTest
@Testcontainers(disabledWithoutDocker=true)
@org.springframework.test.annotation.DirtiesContext(classMode=org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class OrderDateAlertCaptureIntegrationTest {
    @Container static PostgreSQLContainer<?> pg=new PostgreSQLContainer<>("postgres:16").withUsername("owner").withPassword("owner");
    @DynamicPropertySource static void database(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",pg::getJdbcUrl);r.add("spring.datasource.username",pg::getUsername);r.add("spring.datasource.password",pg::getPassword);
        r.add("flyway.url",pg::getJdbcUrl);r.add("flyway.user",pg::getUsername);r.add("flyway.password",pg::getPassword);
    }
    @MockitoBean CatalogOrderGateway catalog;
    @MockitoBean OperatorDirectoryClient directory;
    @Autowired OrderWorkflowService service;
    @Autowired JdbcClient jdbc;
    @Autowired OrderDateAlertRepository dateAlerts;
    @Autowired TransactionTemplate transactions;
    @Autowired OrderDateAlertPolicy policy;
    @Autowired OrderDateAlertRelay alertRelay;
    @Autowired OrderDateAlertQueries alertQueries;
    @MockitoBean PlatformDateAlertClient platformAlerts;
    final AtomicInteger contextCalls=new AtomicInteger();
    String order;

    @BeforeEach void placedPlanningOrder() {
        contextCalls.set(0);
        jdbc.sql("UPDATE workflow.order_date_alerts SET status='RELAYED' WHERE status='PENDING'").update();
        when(directory.eligible(anyLong(),anyLong(),anyString())).thenReturn(true);
        when(directory.fullNames(anyCollection())).thenReturn(Map.of());
        when(directory.whatsappRecipients(anyLong(),anyString(),any())).thenReturn(List.of(
                new OperatorDirectoryClient.WhatsappContact(42,"Operator","OPERATIONS","+919876543211",true,1,null),
                new OperatorDirectoryClient.WhatsappContact(99,"OSA","OPERATOR_SUPERADMIN","+919876543212",true,2,null)));
        when(catalog.draftImages(anyString())).thenReturn(List.of());
        when(catalog.whatsappContext(anyString())).thenAnswer(call->{
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive(),"catalog fallback must be fetched outside a transaction");
            contextCalls.incrementAndGet();
            return new CatalogOrderGateway.WhatsappContext(call.getArgument(0),1,"Synthetic School","+919876543210","2026-12-15","ORDER_DETAILS");
        });
        TenantContext.clear();
        String suffix=UUID.randomUUID().toString().replace("-","").toUpperCase(Locale.ROOT);
        order="WA-"+suffix;
        service.create(new OrderWorkflowService.CreateWorkflow(order,1,false,1000,OffsetDateTime.now(),"Asia/Kolkata",7L,42L,
                "Synthetic School",WorkflowTemplates.GENERAL_ITEM,"TIES","TE","tie","TE-"+suffix,List.of()));
        advanceTo(5);
        TenantContext.set(new TenantContext(99L,"staff@example.test","OPERATOR_SUPERADMIN",null,null,
                Set.of("notebook-tracker:read","notebook-tracker:act","order:read","order:update"),Set.of()));
    }
    @AfterEach void cleanup() { TenantContext.clear(); }

    @Test void firstPlanningDateIsSavedWithoutChangingTheOrderTargetOrQueuingAnAlert() {
        save(5,Map.of("targetCompletion","2026-12-18"));
        assertEquals("2026-12-18",data(5).get("targetCompletion"));
        assertTrue(events().isEmpty());assertEquals(0,contextCalls.get());
    }

    @Test void repeatingAnIdenticalSaveOrStaleRetryCannotQueueAnotherMessage() {
        long oldVersion=version(5);
        save(5,Map.of("targetCompletion","2026-12-18"));
        save(5,Map.of("targetCompletion","2026-12-18"));
        assertThrows(RuntimeException.class,()->service.saveStepData(order,5,Map.of("targetCompletion","2026-12-19"),oldVersion));
        assertTrue(events().isEmpty());
        assertEquals(0,contextCalls.get(),"planning writes must not perform catalog lookups");
    }

    @Test void distinctPlanningSavesPreserveTheLatestDetailsWithoutQueuingAlerts() {
        save(5,Map.of("targetCompletion","2026-12-18"));
        save(5,Map.of("targetCompletion","2026-12-19"));
        assertEquals("2026-12-19",data(5).get("targetCompletion"));assertTrue(events().isEmpty());
    }

    @Test void planningAndRevisionSavesNeverFetchPrivateSchoolContext() {
        advanceTo(7);
        when(catalog.whatsappContext(anyString())).thenAnswer(call->{
            fail("Saved stage dates do not affect the completion tile or require a catalogue lookup");return null;
        });
        var estimate=service.view(order).slaCompletionDate();
        save(5,Map.of("targetCompletion","2026-12-18"));save(7,Map.of("revisedCompletion","2026-12-20"));
        assertEquals(estimate,service.view(order).slaCompletionDate());assertTrue(events().isEmpty());
    }

    @Test void aFirstTargetEqualToTheDisplayedRequiredDateDoesNotAlert() {
        save(5,Map.of("targetCompletion","2026-12-15"));assertTrue(events().isEmpty());
    }

    @Test void unavailableSchoolContextDoesNotBlockPlanningDetailsThatDoNotChangeTheTile() {
        when(catalog.whatsappContext(anyString())).thenThrow(new IllegalStateException("synthetic unavailable"));
        save(5,Map.of("targetCompletion","2026-12-18"));
        assertEquals("2026-12-18",data(5).get("targetCompletion"));assertTrue(events().isEmpty());
    }

    @Test void changingAHiddenPlanningDateDoesNotNotify() {
        advanceTo(7);
        seedDate(5,"targetCompletion","2026-12-18");seedDate(7,"revisedCompletion","2026-12-20");
        save(5,Map.of("targetCompletion","2026-12-25"));
        assertTrue(events().isEmpty());assertEquals(0,contextCalls.get());
    }

    @Test void revisingSavedFollowUpDetailsDoesNotQueueADisplayedDateAlert() {
        advanceTo(7);seedDate(7,"revisedCompletion","2026-12-20");
        save(7,Map.of("revisedCompletion","2026-12-22"));
        assertEquals("2026-12-22",data(7).get("revisedCompletion"));assertTrue(events().isEmpty());
        assertEquals(0,contextCalls.get());
    }

    @Test void clearingARevisionDoesNotQueueAnAlertForTheSavedPlanningTarget() {
        advanceTo(7);seedDate(5,"targetCompletion","2026-12-18");seedDate(7,"revisedCompletion","2026-12-20");
        Map<String,Object> clear=new HashMap<>();clear.put("revisedCompletion",null);save(7,clear);
        assertNull(data(7).get("revisedCompletion"));assertTrue(events().isEmpty());
        assertEquals(0,contextCalls.get());
    }

    @Test void planningDetailsDoNotAttemptToInsertIntoTheHistoricalAlertQueue() {
        assertQueueExists();
        jdbc.sql("CREATE FUNCTION workflow.reject_alert_fixture() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'synthetic alert insert rollback'; END $$").update();
        jdbc.sql("CREATE TRIGGER reject_alert_fixture AFTER INSERT ON workflow.order_date_alerts FOR EACH ROW EXECUTE FUNCTION workflow.reject_alert_fixture()").update();
        try {
            save(5,Map.of("targetCompletion","2026-12-18"));
            assertTrue(events().isEmpty());
            assertEquals("2026-12-18",data(5).get("targetCompletion"));
        } finally {
            jdbc.sql("DROP TRIGGER reject_alert_fixture ON workflow.order_date_alerts").update();
            jdbc.sql("DROP FUNCTION workflow.reject_alert_fixture()").update();
        }
    }

    @Test void unauthorizedDateSaveCannotFetchPrivateContextOrCreateAnAlert() {
        TenantContext.set(new TenantContext(70L,"school@example.test","ADMIN",1L,null,Set.of("notebook-tracker:read","notebook-tracker:act"),Set.of()));
        assertThrows(RuntimeException.class,()->service.saveStepData(order,5,Map.of("targetCompletion","2026-12-18"),0));
        assertEquals(0,contextCalls.get());assertTrue(events().isEmpty());
    }

    @Test void schoolConsentDefaultsOffAndRequiresExplicitAttestationAndCurrentPhone() {
        var before=service.whatsappConsent(order);
        assertFalse(before.enabled());assertEquals(0,before.version());assertEquals("+919876543210",before.phone());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.setWhatsappConsent(order,
                new OrderWorkflowService.SchoolWhatsappConsentChange(true,before.phone(),0L,false)));
        var after=service.setWhatsappConsent(order,new OrderWorkflowService.SchoolWhatsappConsentChange(true,before.phone(),0L,true));
        assertTrue(after.enabled());assertEquals(1,after.version());assertNotNull(after.consentedAt());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.setWhatsappConsent(order,
                new OrderWorkflowService.SchoolWhatsappConsentChange(false,before.phone(),0L,false)));
        service.setContacts(order,new OrderWorkflowService.ContactsChange("School","+919876543219",null,null));
        assertFalse(service.whatsappConsent(order).enabled(),"Replacing the destination must invalidate consent");
    }

    @Test void aConsentCannotBeAppliedToAnArbitraryOrStalePhone() {
        var failure=assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.setWhatsappConsent(order,
                new OrderWorkflowService.SchoolWhatsappConsentChange(true,"+919876543299",0L,true)));
        assertEquals(409,failure.getStatusCode().value());assertFalse(service.whatsappConsent(order).enabled());
    }

    @Test void explicitlyDisablingInvalidatedFallbackConsentClearsTheStoredOptIn() {
        service.setWhatsappConsent(order,new OrderWorkflowService.SchoolWhatsappConsentChange(true,"+919876543210",0L,true));
        when(catalog.whatsappContext(anyString())).thenReturn(new CatalogOrderGateway.WhatsappContext(order,1,"Synthetic School","+919876543219","2026-12-15","ORDER_DETAILS"));
        var invalidated=service.whatsappConsent(order);assertFalse(invalidated.enabled());
        service.setWhatsappConsent(order,new OrderWorkflowService.SchoolWhatsappConsentChange(false,invalidated.phone(),invalidated.version(),false));
        assertFalse(jdbc.sql("SELECT enabled FROM workflow.order_school_whatsapp_consent WHERE instance_id=:id").param("id",instance()).query(Boolean.class).single());
    }

    @Test void anUnassignedOperatorCannotAttestSchoolConsent() {
        TenantContext.set(new TenantContext(60L,"operator@example.test","OPERATIONS",null,null,
                Set.of("notebook-tracker:read","notebook-tracker:act"),Set.of(1L)));
        assertThrows(RuntimeException.class,()->service.setWhatsappConsent(order,
                new OrderWorkflowService.SchoolWhatsappConsentChange(true,"+919876543210",0L,true)));
    }

    @Test void policyFixesIdentitiesAndSuppressesOldAssignmentsWithoutAddingNewPeople() {
        jdbc.sql("UPDATE workflow.workflow_instance_steps SET assignee_user_id=42 WHERE instance_id=:id AND step_order=5").param("id",instance()).update();
        seedHistoricalAlert("2026-12-15","2026-12-18");
        UUID event=eventId();
        var first=policy.resolve(order,event);
        assertEquals(Set.of("SCHOOL","OPERATOR:42","OPERATOR_SUPERADMIN:99"),
                new HashSet<>(first.recipients().stream().map(OrderDateAlertPolicy.Recipient::key).toList()));
        assertEquals("CONSENT_REQUIRED",first.recipients().getFirst().reason());
        jdbc.sql("UPDATE workflow.workflow_instance_steps SET assignee_user_id=43 WHERE instance_id=:id AND step_order=5").param("id",instance()).update();
        when(directory.whatsappRecipients(anyLong(),anyString(),any())).thenReturn(List.of(
                new OperatorDirectoryClient.WhatsappContact(43,"New Operator","OPERATIONS","+919876543213",true,1,null),
                new OperatorDirectoryClient.WhatsappContact(100,"New OSA","OPERATOR_SUPERADMIN","+919876543214",true,1,null)));
        var again=policy.resolve(order,event);
        assertEquals(first.recipients().stream().map(OrderDateAlertPolicy.Recipient::key).toList(),again.recipients().stream().map(OrderDateAlertPolicy.Recipient::key).toList());
        assertTrue(again.recipients().stream().filter(r->!r.key().equals("SCHOOL")).allMatch(r->"NO_LONGER_ELIGIBLE".equals(r.reason())));
        assertTrue(again.recipients().stream().filter(r->!r.key().equals("SCHOOL")).noneMatch(OrderDateAlertPolicy.Recipient::identityEligible));
    }

    @Test void logicalTelegramEligibilityDoesNotDependOnWhatsappPhoneOrConsent(){
        jdbc.sql("UPDATE workflow.workflow_instance_steps SET assignee_user_id=42 WHERE instance_id=:id AND step_order=5").param("id",instance()).update();
        when(directory.whatsappRecipients(anyLong(),anyString(),any())).thenReturn(List.of(
            new OperatorDirectoryClient.WhatsappContact(42,"Operator","OPERATIONS",null,false,0,null),
            new OperatorDirectoryClient.WhatsappContact(99,"OSA","OPERATOR_SUPERADMIN",null,false,0,null)));
        seedHistoricalAlert("2026-12-15","2026-12-18");var result=policy.resolve(order,eventId());
        assertEquals(3,result.recipients().size());assertTrue(result.recipients().stream().allMatch(OrderDateAlertPolicy.Recipient::identityEligible));
        assertTrue(result.recipients().stream().noneMatch(OrderDateAlertPolicy.Recipient::enabled));
    }

    @Test void cancelledOrMissingOrdersSuppressDeliveryAndEventIdsCannotCrossOrders() {
        seedHistoricalAlert("2026-12-15","2026-12-18");
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->policy.resolve("OTHER",eventId()));
        when(catalog.whatsappContext(anyString())).thenReturn(new CatalogOrderGateway.WhatsappContext(order,1,"Synthetic School",null,"2026-12-15","CANCELLED"));
        assertEquals("SUPPRESSED",policy.resolve(order,eventId()).disposition());
    }

    private UUID eventId() {return jdbc.sql("SELECT event_id FROM workflow.order_date_alerts WHERE order_id=:id ORDER BY event_sequence LIMIT 1").param("id",order).query(UUID.class).single();}

    @Test void aLostHandoffResponseRetriesTheSameEventBeforeLaterChanges() {
        seedHistoricalAlert("2026-12-15","2026-12-18");seedHistoricalAlert("2026-12-18","2026-12-19");
        var sent=new ArrayList<UUID>();var first=new java.util.concurrent.atomic.AtomicBoolean(true);
        org.mockito.Mockito.doAnswer(call->{
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            var event=call.getArgument(0,com.custoking.ims.operationsservice.application.whatsapp.OrderDateAlertEvent.class);sent.add(event.eventId());
            if(first.getAndSet(false)) throw new IllegalStateException("synthetic lost response");return null;
        }).when(platformAlerts).enqueue(any());
        assertEquals(0,alertRelay.drain(10));assertEquals(List.of(eventId()),sent);
        jdbc.sql("UPDATE workflow.order_date_alerts SET next_attempt_at=now() WHERE order_id=:id").param("id",order).update();
        assertEquals(2,alertRelay.drain(10));assertEquals(3,sent.size());assertEquals(sent.get(0),sent.get(1));assertNotEquals(sent.get(1),sent.get(2));
    }

    @Test void concurrentDrainsCannotHandoffTheSameEventTwice() throws Exception {
        seedHistoricalAlert("2026-12-15","2026-12-18");
        var entered=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
        org.mockito.Mockito.doAnswer(call->{entered.countDown();assertTrue(release.await(5,java.util.concurrent.TimeUnit.SECONDS));return null;}).when(platformAlerts).enqueue(any());
        try(var workers=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var one=workers.submit(()->alertRelay.drain(10));
            try {assertTrue(entered.await(5,java.util.concurrent.TimeUnit.SECONDS));assertEquals(0,alertRelay.drain(10));}
            finally {release.countDown();}
            assertEquals(1,one.get(5,java.util.concurrent.TimeUnit.SECONDS));
        }
        org.mockito.Mockito.verify(platformAlerts,org.mockito.Mockito.times(1)).enqueue(any());
    }

    @Test void expiredEventsNeverReachTheDeliveryPeer() {
        seedHistoricalAlert("2026-12-15","2026-12-18");
        jdbc.sql("UPDATE workflow.order_date_alerts SET occurred_at=now()-interval '25 hours' WHERE order_id=:id").param("id",order).update();
        assertEquals(0,alertRelay.drain(10));org.mockito.Mockito.verifyNoInteractions(platformAlerts);
        assertEquals("EXPIRED",jdbc.sql("SELECT status FROM workflow.order_date_alerts WHERE order_id=:id").param("id",order).query(String.class).single());
    }
    @Test void statusReadsBatchOnlyRelayedEventsAndPreserveRecordedMode() {
        seedHistoricalAlert("2026-12-15","2026-12-18");UUID id=eventId();
        assertEquals("PENDING",alertQueries.history(order).getFirst().handoffStatus());org.mockito.Mockito.verifyNoInteractions(platformAlerts);
        jdbc.sql("UPDATE workflow.order_date_alerts SET status='RELAYED' WHERE event_id=:id").param("id",id).update();
        when(platformAlerts.statuses(order,List.of(id))).thenAnswer(call->{
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return List.of(new PlatformDateAlertClient.EventStatus(id,order,"DRY_RUN","BLOCKED",List.of()));
        });
        var view=alertQueries.history(order).getFirst();assertEquals("DRY_RUN",view.delivery().recordedMode());assertEquals("BLOCKED",view.delivery().status());
    }
    @Test void statusOwnerFailureIsVisibleAndDoesNotEraseTheSavedDateFact() {
        seedHistoricalAlert("2026-12-15","2026-12-18");UUID id=eventId();jdbc.sql("UPDATE workflow.order_date_alerts SET status='RELAYED' WHERE event_id=:id").param("id",id).update();
        when(platformAlerts.statuses(order,List.of(id))).thenThrow(new IllegalStateException("synthetic unavailable"));
        var view=alertQueries.history(order).getFirst();assertEquals("2026-12-18",view.newDate());assertEquals("STATUS_UNAVAILABLE",view.handoffReason());assertNull(view.delivery());
    }
    @Test void telegramHistoryChecksOrderAccessAndReadsOnlyItsRelayedFactsOutsideSql(){
        seedHistoricalAlert("2026-12-15","2026-12-18");var id=eventId();assertEquals("PENDING",alertQueries.telegramHistory(order).getFirst().handoffStatus());org.mockito.Mockito.verifyNoInteractions(platformAlerts);
        jdbc.sql("UPDATE workflow.order_date_alerts SET status='RELAYED' WHERE event_id=:id").param("id",id).update();
        when(platformAlerts.telegramStatuses(order,List.of(id))).thenAnswer(call->{assertFalse(TransactionSynchronizationManager.isActualTransactionActive());return List.of(new PlatformDateAlertClient.TelegramEventStatus(id,order,"DRY_RUN","PREPARED",null,List.of()));});
        assertEquals("DRY_RUN",alertQueries.telegramHistory(order).getFirst().delivery().recordedMode());
        org.mockito.Mockito.clearInvocations(platformAlerts);TenantContext.set(new TenantContext(70L,"school@example.test","ADMIN",1L,null,Set.of("notebook-tracker:read","notebook-tracker:act"),Set.of()));
        assertThrows(RuntimeException.class,()->alertQueries.telegramHistory(order));org.mockito.Mockito.verifyNoInteractions(platformAlerts);
    }
    @Test void telegramStatusFailureKeepsTheOriginalDateFactVisible(){
        seedHistoricalAlert("2026-12-15","2026-12-18");var id=eventId();jdbc.sql("UPDATE workflow.order_date_alerts SET status='RELAYED' WHERE event_id=:id").param("id",id).update();
        when(platformAlerts.telegramStatuses(order,List.of(id))).thenThrow(new IllegalStateException("unavailable"));var view=alertQueries.telegramHistory(order).getFirst();
        assertEquals("2026-12-18",view.newDate());assertNull(view.delivery());assertEquals("STATUS_UNAVAILABLE",view.handoffReason());
    }
    @Test void unrelatedOrderRolesCannotReadStatusOrInvokeARetry() {
        seedHistoricalAlert("2026-12-15","2026-12-18");UUID id=eventId();
        TenantContext.set(new TenantContext(70L,"school@example.test","ADMIN",1L,null,Set.of("notebook-tracker:read","notebook-tracker:act"),Set.of()));
        assertThrows(RuntimeException.class,()->alertQueries.history(order));assertThrows(RuntimeException.class,()->alertQueries.retry(order,id));org.mockito.Mockito.verifyNoInteractions(platformAlerts);
    }
    @Test void aRetryRequiresTheCurrentWorkerAndItsOwnRelayedEvent() {
        seedHistoricalAlert("2026-12-15","2026-12-18");UUID id=eventId();jdbc.sql("UPDATE workflow.order_date_alerts SET status='RELAYED' WHERE event_id=:id").param("id",id).update();
        var status=new PlatformDateAlertClient.EventStatus(id,order,"LIVE","QUEUED",List.of());
        when(platformAlerts.retry(order,id)).thenAnswer(call->{assertFalse(TransactionSynchronizationManager.isActualTransactionActive());return new PlatformDateAlertClient.RetryResult(id,1,status);});
        assertEquals(1,alertQueries.retry(order,id).queued());
        assertEquals(1,jdbc.sql("SELECT count(*) FROM workflow.workflow_actions WHERE instance_id=:instance AND action='DATE_ALERT_RETRY_REQUESTED'")
                .param("instance",instance()).query(Integer.class).single());
        org.mockito.Mockito.reset(platformAlerts);
        assertThrows(RuntimeException.class,()->alertQueries.retry("OTHER",id));org.mockito.Mockito.verifyNoInteractions(platformAlerts);
        TenantContext.set(new TenantContext(60L,"operator@example.test","OPERATIONS",null,null,Set.of("notebook-tracker:read","notebook-tracker:act"),Set.of(1L)));
        assertThrows(RuntimeException.class,()->alertQueries.retry(order,id));org.mockito.Mockito.verifyNoInteractions(platformAlerts);
    }

    /** Existing durable facts continue through policy, relay, history and retries after the display rule changes. */
    private void seedHistoricalAlert(String before,String after) {
        transactions.executeWithoutResult(status->{
            long id=jdbc.sql("SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:order FOR UPDATE")
                    .param("order",order).query(Long.class).single();
            long eventVersion=events().size()+1L;
            dateAlerts.record(id,new OrderDateAlertEvent(UUID.randomUUID(),order,1,"TIES",5,"Production planning",eventVersion,before,after,99,Instant.now()));
        });
    }

    private void save(int step,Map<String,Object> value) { service.saveStepData(order,step,value,version(step)); }
    private long version(int step) { return service.view(order).steps().stream().filter(s->s.step()==step).findFirst().orElseThrow().version(); }
    private Map<String,Object> data(int step) { return service.view(order).steps().stream().filter(s->s.step()==step).findFirst().orElseThrow().data(); }
    private long instance() { return jdbc.sql("SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id").param("id",order).query(Long.class).single(); }
    private void advanceTo(int step) {
        jdbc.sql("UPDATE workflow.workflow_instance_steps SET status=CASE WHEN step_order<:step THEN 'COMPLETED' WHEN step_order=:step THEN 'ACTIVE' ELSE 'LOCKED' END, completed_at=CASE WHEN step_order<:step THEN now() ELSE NULL END,started_at=CASE WHEN step_order<=:step THEN now() ELSE NULL END WHERE instance_id=:id")
                .param("step",step).param("id",instance()).update();
    }
    private void seedDate(int step,String field,String value) {
        jdbc.sql("UPDATE workflow.workflow_instance_steps SET data=data || jsonb_build_object(CAST(:field AS text),CAST(:value AS text)) WHERE instance_id=:id AND step_order=:step")
                .param("field",field).param("value",value).param("id",instance()).param("step",step).update();
    }
    private void assertQueueExists() { assertTrue(jdbc.sql("SELECT to_regclass('workflow.order_date_alerts') IS NOT NULL").query(Boolean.class).single(),"A date save requires its durable alert outbox"); }
    private List<Map<String,Object>> events() {
        assertQueueExists();
        return jdbc.sql("SELECT old_date,new_date,actor_id,step_version FROM workflow.order_date_alerts WHERE order_id=:id ORDER BY event_sequence")
                .param("id",order).query().listOfRows();
    }
}
