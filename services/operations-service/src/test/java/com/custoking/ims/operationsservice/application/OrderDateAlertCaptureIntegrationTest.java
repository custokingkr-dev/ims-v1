package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.orderworkflow.rules.WorkflowRuleViolation;
import com.custoking.ims.operationsservice.application.orderworkflow.template.WorkflowTemplates;
import com.custoking.ims.operationsservice.infrastructure.CatalogOrderGateway;
import com.custoking.ims.operationsservice.infrastructure.OperatorDirectoryClient;
import com.custoking.ims.operationsservice.security.TenantContext;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.time.OffsetDateTime;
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
    final AtomicInteger contextCalls=new AtomicInteger();
    String order;

    @BeforeEach void placedPlanningOrder() {
        contextCalls.set(0);
        when(directory.eligible(anyLong(),anyLong(),anyString())).thenReturn(true);
        when(directory.fullNames(anyCollection())).thenReturn(Map.of());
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

    @Test void firstPlanningDateQueuesTheActualDisplayedChangeAfterTheDateSave() {
        save(5,Map.of("targetCompletion","2026-12-18"));
        var events=events();assertEquals(1,events.size());
        assertEquals("2026-12-15",events.getFirst().get("old_date"));
        assertEquals("2026-12-18",events.getFirst().get("new_date"));
        assertEquals(99L,((Number)events.getFirst().get("actor_id")).longValue());
        assertEquals(1,contextCalls.get());
    }

    @Test void repeatingAnIdenticalSaveOrStaleRetryCannotQueueAnotherMessage() {
        long oldVersion=version(5);
        save(5,Map.of("targetCompletion","2026-12-18"));
        save(5,Map.of("targetCompletion","2026-12-18"));
        assertThrows(RuntimeException.class,()->service.saveStepData(order,5,Map.of("targetCompletion","2026-12-19"),oldVersion));
        assertEquals(1,events().size());
        assertEquals(1,contextCalls.get(),"no-op/stale writes must not perform catalog lookups");
    }

    @Test void distinctSavesOnTheSameStagePreserveEveryDateChange() {
        save(5,Map.of("targetCompletion","2026-12-18"));
        save(5,Map.of("targetCompletion","2026-12-19"));
        var events=events();assertEquals(2,events.size());
        assertEquals("2026-12-18",events.get(1).get("old_date"));
        assertEquals("2026-12-19",events.get(1).get("new_date"));
    }

    @Test void anotherStageChangingDuringTheCatalogReadRequiresAReread() {
        advanceTo(7);
        var changed=new java.util.concurrent.atomic.AtomicBoolean();
        when(catalog.whatsappContext(anyString())).thenAnswer(call->{
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            if(changed.compareAndSet(false,true)) save(7,Map.of("revisedCompletion","2026-12-20"));
            return new CatalogOrderGateway.WhatsappContext(order,1,"Synthetic School",null,"2026-12-15","ORDER_DETAILS");
        });
        assertThrows(WorkflowRuleViolation.class,()->save(5,Map.of("targetCompletion","2026-12-18")));
        assertNull(data(5).get("targetCompletion"));
        assertEquals("2026-12-20",events().getFirst().get("new_date"));
        assertEquals(1,events().size());
    }

    @Test void aFirstTargetEqualToTheDisplayedRequiredDateDoesNotAlert() {
        save(5,Map.of("targetCompletion","2026-12-15"));assertTrue(events().isEmpty());
    }

    @Test void anUnavailableNecessaryFallbackLeavesTheDateAndQueueUnchanged() {
        when(catalog.whatsappContext(anyString())).thenThrow(new IllegalStateException("synthetic unavailable"));
        var failure=assertThrows(org.springframework.web.server.ResponseStatusException.class,
                ()->save(5,Map.of("targetCompletion","2026-12-18")));
        assertEquals(503,failure.getStatusCode().value());
        assertNull(data(5).get("targetCompletion"));assertTrue(events().isEmpty());
    }

    @Test void changingAHiddenPlanningDateDoesNotNotify() {
        advanceTo(7);
        seedDate(5,"targetCompletion","2026-12-18");seedDate(7,"revisedCompletion","2026-12-20");
        save(5,Map.of("targetCompletion","2026-12-25"));
        assertTrue(events().isEmpty());assertEquals(0,contextCalls.get());
    }

    @Test void revisingAnAlreadyDisplayedRevisionDoesNotNeedTheCatalogFallback() {
        advanceTo(7);seedDate(7,"revisedCompletion","2026-12-20");
        save(7,Map.of("revisedCompletion","2026-12-22"));
        var events=events();assertEquals(1,events.size());
        assertEquals("2026-12-20",events.getFirst().get("old_date"));assertEquals("2026-12-22",events.getFirst().get("new_date"));
        assertEquals(0,contextCalls.get());
    }

    @Test void clearingARevisionFallsBackToTheSavedPlanningTarget() {
        advanceTo(7);seedDate(5,"targetCompletion","2026-12-18");seedDate(7,"revisedCompletion","2026-12-20");
        Map<String,Object> clear=new HashMap<>();clear.put("revisedCompletion",null);save(7,clear);
        var events=events();assertEquals(1,events.size());
        assertEquals("2026-12-20",events.getFirst().get("old_date"));assertEquals("2026-12-18",events.getFirst().get("new_date"));
        assertEquals(0,contextCalls.get());
    }

    @Test void anAlertInsertFailureRollsBackTheDateChangeToo() {
        assertQueueExists();
        jdbc.sql("CREATE FUNCTION workflow.reject_alert_fixture() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'synthetic alert insert rollback'; END $$").update();
        jdbc.sql("CREATE TRIGGER reject_alert_fixture AFTER INSERT ON workflow.order_date_alerts FOR EACH ROW EXECUTE FUNCTION workflow.reject_alert_fixture()").update();
        try {
            assertThrows(RuntimeException.class,()->save(5,Map.of("targetCompletion","2026-12-18")));
            assertTrue(events().isEmpty());
            assertNull(data(5).get("targetCompletion"));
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
