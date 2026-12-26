package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.template.*;
import com.custoking.ims.operationsservice.persistence.*;
import com.custoking.ims.operationsservice.security.TenantAwareDataSource;
import com.custoking.ims.operationsservice.security.TenantContext;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static com.custoking.ims.operationsservice.application.OrderWorkflowServiceIntegrationTest.*;

/**
 * The startup seeder against the real owner fixture of {@link OrderWorkflowServiceIntegrationTest}: runtime role, forced
 * row-level security, no tenant. The seeder publishes to fixed shipped scopes, so each test runs on its own copy
 * ({@code CREATE DATABASE ... TEMPLATE}) of one migrated database holding the built-in revisions, as after
 * {@link WorkflowBootstrapSeeder}.
 */
class ShippedWorkflowRevisionSeederIntegrationTest {
    static final Scope CUSTOMISED_NOTEBOOKS=new Scope(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",true);
    static final Scope PLAIN_NOTEBOOKS=new Scope(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",false);
    static final Scope FLIERS=new Scope(WorkflowTemplates.FLIER,"FLIERS",null);
    /** The eight eligible scopes of the plan's global constraints. */
    static final List<Scope> EXPECTED_SCOPES=List.of(CUSTOMISED_NOTEBOOKS,PLAIN_NOTEBOOKS,FLIERS,
            new Scope(WorkflowTemplates.FLEX,"FLEX",null),new Scope(WorkflowTemplates.BILL_BOOK,"BILLBOOKS",null),
            new Scope(WorkflowTemplates.BILL_BOOK,"BILL_BOOKS",null),new Scope(WorkflowTemplates.GENERAL_ITEM,"STANDEES",null),
            new Scope(WorkflowTemplates.GENERAL_ITEM,"CERTIFICATES",null));
    static final AtomicInteger COPIES=new AtomicInteger();
    static String template;
    final WorkflowConfigurationCompiler compiler=new WorkflowConfigurationCompiler();
    WorkflowConfigurationRepository configs;

    @BeforeAll static void start()throws Exception{
        OrderWorkflowServiceIntegrationTest.setUp();
        transactions.executeWithoutResult(x->new WorkflowConfigurationRepository(JdbcClient.create(dataSource),MAPPER,"workflow").bootstrap(new WorkflowConfigurationCompiler()));
        // A template database must have no open sessions.
        pool.close();template=PG.getDatabaseName();
    }
    @BeforeEach void freshDatabase()throws Exception{
        String name="shipped_"+COPIES.incrementAndGet();
        try(var c=java.sql.DriverManager.getConnection(url("postgres"),"owner","owner");var st=c.createStatement()){st.execute("CREATE DATABASE "+name+" TEMPLATE "+template);}
        pool=new HikariDataSource();pool.setJdbcUrl(url(name));pool.setUsername("app_rt");pool.setPassword("app_rt");pool.setMaximumPoolSize(3);
        dataSource=new TenantAwareDataSource(pool);owner=JdbcClient.create(new DriverManagerDataSource(url(name),"owner","owner"));
        var manager=new DataSourceTransactionManager(dataSource);transactions=new TransactionTemplate(manager);
        var jdbc=JdbcClient.create(dataSource);configs=new WorkflowConfigurationRepository(jdbc,MAPPER,"workflow");
        var orders=new OrderWorkflowRepository(jdbc,MAPPER,"workflow");var runtime=new WorkflowRuntimeResolver(configs,orders);
        statuses=new TrackerStatusOutbox(jdbc,catalog,TEMPLATES,manager,"workflow");statuses.configureRuntime(runtime);
        service=serviceWith(orders,new StaffNames(ids->Map.of(),CLOCK));service.configureRuntime(runtime);
        new OrderWorkflowServiceIntegrationTest().reset();now=Instant.now();
    }
    @AfterEach void closeDatabase(){TenantContext.clear();pool.close();}
    @AfterAll static void stop(){if(owner!=null)new OrderWorkflowServiceIntegrationTest().reset();OrderWorkflowServiceIntegrationTest.tearDown();DRAFT_IDS.clear();}
    static String url(String database){return "jdbc:postgresql://"+PG.getHost()+":"+PG.getMappedPort(5432)+"/"+database;}

    /** A starting instance: no caller, no tenant, no setup authority. */
    void seed(){asNobody();new ShippedWorkflowRevisionSeeder(configs,transactions).seed();}
    Optional<RevisionView> assigned(Scope s){return as(OrderWorkflowServiceIntegrationTest::asSetup,()->transactions.execute(x->configs.assigned(s,null)));}
    Map<Scope,UUID> assignments(){var all=new LinkedHashMap<Scope,UUID>();for(var s:EXPECTED_SCOPES)assigned(s).ifPresent(r->all.put(s,r.id()));return all;}
    long rows(String sql){return owner.sql(sql).query(Long.class).single();}
    long rows(String sql,Scope s){return owner.sql(sql).param("definition",s.definitionId()).param("category",s.categoryCode()).param("variant",s.variant()).query(Long.class).single();}
    static final String SCOPE=" WHERE definition_id=:definition AND category_code=:category AND notebook_variant=:variant";
    /** Every row a publication writes, read by the database owner, whom row-level security does not apply to. */
    Map<String,Long> ledger(){
        var counts=new LinkedHashMap<String,Long>();
        for(String table:List.of("workflow_config_drafts","workflow_creation_receipts","workflow_config_revisions","workflow_config_assignments",
                "workflow_config_audit","workflow_revision_timing_profiles","workflow_revision_step_sla"))counts.put(table,rows("SELECT count(*) FROM workflow."+table));
        counts.put("compiled definitions",rows("SELECT count(*) FROM workflow.workflow_definitions WHERE left(id,4)='CFG_'"));
        counts.put("compiled steps",rows("SELECT count(*) FROM workflow.workflow_steps WHERE left(definition_id,4)='CFG_'"));
        counts.put("draft versions",rows("SELECT coalesce(sum(draft_version),0) FROM workflow.workflow_config_drafts"));
        return counts;
    }
    String place(Scope s,OffsetDateTime at){
        String id="SHIP-"+ORDERS.incrementAndGet();asNobody();ELIGIBLE.add(OP_A+":7:"+s.categoryCode());
        service.create(new OrderWorkflowService.CreateWorkflow(id,7,Boolean.TRUE.equals(s.customised()),1000,at,"Asia/Kolkata",77L,OP_A,"Fixture school",
                s.definitionId(),s.categoryCode(),"ZZZ","fixture",null,List.of()));
        return id;
    }
    long instanceSteps(String order){
        return owner.sql("SELECT count(*) FROM workflow.workflow_instance_steps s JOIN workflow.workflow_notebook_trackers t ON t.instance_id=s.instance_id WHERE t.order_id=:id AND s.retired_at IS NULL")
                .param("id",order).query(Long.class).single();
    }
    /** The physical definition and revision an order was pinned to when it was created. */
    List<Object> pin(String order){
        return owner.sql("SELECT i.definition_id,i.workflow_revision_id,i.workflow_initial_revision_id,i.workflow_configured FROM workflow.workflow_instances i JOIN workflow.workflow_notebook_trackers t ON t.instance_id=i.id WHERE t.order_id=:id")
                .param("id",order).query((r,n)->List.<Object>of(r.getString(1),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getBoolean(4))).single();
    }
    static List<String> codes(List<StepSpec> steps){return steps.stream().map(StepSpec::code).toList();}

    @Test void publishesOneRevisionPerEligibleScope(){
        assertEquals(EXPECTED_SCOPES.size(),ShippedWorkflowRevisionSeeder.SCOPES.size());
        assertEquals(Set.copyOf(EXPECTED_SCOPES),Set.copyOf(ShippedWorkflowRevisionSeeder.SCOPES));
        seed();
        for(var s:EXPECTED_SCOPES){
            var revision=assigned(s).orElseThrow(()->new AssertionError("Nothing assigned to "+s));
            assertEquals(UUID.nameUUIDFromBytes(("shipped-quotation-stage-v1|"+s.lockKey()).getBytes(StandardCharsets.UTF_8)),revision.workflowId(),s.toString());
            assertEquals(ShippedWorkflowRevisionSeeder.draftId(s),revision.workflowId());
            assertEquals(0L,revision.publishedBy());assertEquals(1,revision.revisionNumber());assertFalse(revision.builtin());
            assertEquals(Protection.FULL,revision.protection());assertTrue(revision.physicalDefinitionId().startsWith("CFG_"));
            var steps=revision.compiled().template().steps();var codes=codes(steps);
            String anchor=Boolean.FALSE.equals(s.customised())?"ORDER_DETAILS":"DESIGNING_ACTIVITY";
            assertEquals(1,Collections.frequency(codes,"QUOTATION_BILLING"),s+" "+codes);
            assertEquals(codes.indexOf(anchor)+1,codes.indexOf("QUOTATION_BILLING"),s+" "+codes);
            assertEquals(codes(compiler.compile(s,compiler.seed(s),Protection.FULL).template().steps()),codes,"The shipped revision is the compiled seed");
            var stage=steps.get(codes.indexOf("QUOTATION_BILLING"));
            assertEquals(List.of(GateType.QUOTATION_ACCEPTED),stage.gates().stream().map(GateSpec::type).toList());
            assertEquals(List.of(BlockType.QUOTATION),stage.blocks().stream().map(BlockSpec::type).toList());
        }
        assertEquals(8L,rows("SELECT count(*) FROM workflow.workflow_config_assignments"));
        assertEquals(8L,rows("SELECT count(*) FROM workflow.workflow_config_revisions WHERE NOT builtin"));
        assertEquals(8L,rows("SELECT count(*) FROM workflow.workflow_config_revisions WHERE NOT builtin AND published_by=0"));
    }

    @Test void secondRunIsNoOp(){
        seed();var shipped=assignments();var before=ledger();
        assertEquals(8,shipped.size());
        var logs=capture(ShippedWorkflowRevisionSeeder.class);
        try{seed();seed();}finally{release(ShippedWorkflowRevisionSeeder.class,logs);}
        assertEquals(before,ledger());assertEquals(shipped,assignments());
        assertTrue(logs.list.stream().map(ILoggingEvent::getFormattedMessage).noneMatch(m->m.contains("not shipped")),"Its own revision is not an operator's");
    }

    @Test void skipsScopeWithOperatorAssignment(){
        // An Operator Superadmin already published their own fliers workflow, without the stage.
        var seed=compiler.seed(FLIERS);
        var theirs=new Document("Our fliers",seed.introMessage(),seed.stages().stream().filter(st->!st.key().equals("sys:QUOTATION_BILLING")).toList());
        asSetup();var operators=transactions.execute(x->{var draft=configs.create(FLIERS,theirs,Protection.FULL,SUPER);return configs.publish(draft.id(),0,null,SUPER,compiler);});
        TenantContext.clear();
        var logs=capture(ShippedWorkflowRevisionSeeder.class);
        try{seed();}finally{release(ShippedWorkflowRevisionSeeder.class,logs);}
        assertEquals(operators.id(),assigned(FLIERS).orElseThrow().id());
        assertEquals(1L,rows("SELECT count(*) FROM workflow.workflow_config_assignments"+SCOPE,FLIERS));
        assertEquals(0L,owner.sql("SELECT count(*) FROM workflow.workflow_config_drafts WHERE id=:id").param("id",ShippedWorkflowRevisionSeeder.draftId(FLIERS)).query(Long.class).single());
        for(var s:EXPECTED_SCOPES)if(!s.equals(FLIERS))assertEquals(ShippedWorkflowRevisionSeeder.draftId(s),assigned(s).orElseThrow().workflowId(),s.toString());
        assertEquals(List.of("Quotation stage not shipped for FLIER_ORDER_WORKFLOW/FLIERS/STANDARD: an operator-published workflow is assigned"),
                logs.list.stream().map(ILoggingEvent::getFormattedMessage).filter(m->m.contains("not shipped")).toList());
        assertEquals(List.of(Level.WARN),logs.list.stream().filter(e->e.getFormattedMessage().contains("not shipped")).map(ILoggingEvent::getLevel).toList(),
                "Production is not gated there");
        seed();
        assertEquals(operators.id(),assigned(FLIERS).orElseThrow().id(),"A later start leaves it alone too");
    }

    /** A create request chooses its own operation id, and the shipped one can be computed from the public source. */
    @Test void foreignDraftWithTheShippedIdIsSkipped(){
        var taken=ShippedWorkflowRevisionSeeder.draftId(FLIERS);
        asSetup();transactions.execute(x->configs.createOnce(taken,FLIERS,compiler.seed(FLIERS),Protection.FULL,SUPER,"a".repeat(64)));
        TenantContext.clear();
        var logs=capture(ShippedWorkflowRevisionSeeder.class);
        try{assertDoesNotThrow(this::seed,"A taken id does not fail startup");}finally{release(ShippedWorkflowRevisionSeeder.class,logs);}
        assertTrue(assigned(FLIERS).isEmpty(),"Nothing is shipped where the id is taken");
        assertEquals(0L,rows("SELECT count(*) FROM workflow.workflow_config_assignments"+SCOPE,FLIERS));
        assertEquals(List.of(SUPER,0L),owner.sql("SELECT r.actor_id,d.draft_version FROM workflow.workflow_creation_receipts r JOIN workflow.workflow_config_drafts d ON d.id=r.id WHERE r.id=:id")
                .param("id",taken).query((r,n)->List.of(r.getLong(1),r.getLong(2))).single(),"Their draft and receipt are untouched");
        for(var s:EXPECTED_SCOPES)if(!s.equals(FLIERS)){
            var revision=assigned(s).orElseThrow(()->new AssertionError("Nothing assigned to "+s));
            assertEquals(ShippedWorkflowRevisionSeeder.draftId(s),revision.workflowId(),s.toString());assertEquals(0L,revision.publishedBy(),s.toString());
        }
        assertEquals(7L,rows("SELECT count(*) FROM workflow.workflow_config_assignments"));
        var skipped=logs.list.stream().filter(e->e.getFormattedMessage().contains("not shipped")).toList();
        assertEquals(List.of("Quotation stage not shipped for FLIER_ORDER_WORKFLOW/FLIERS/STANDARD: workflow id "+taken+" belongs to another creation request, so the shipped stage was not installed there; an Operator Superadmin should publish a workflow for it"),
                skipped.stream().map(ILoggingEvent::getFormattedMessage).toList());
        assertEquals(List.of(Level.WARN),skipped.stream().map(ILoggingEvent::getLevel).toList());
        assertDoesNotThrow(this::seed,"A later start skips it too");
        assertTrue(assigned(FLIERS).isEmpty());assertEquals(7L,rows("SELECT count(*) FROM workflow.workflow_config_assignments"));
    }

    @Test void concurrentSeedingPublishesOnce()throws Exception{
        asNobody();var start=new CountDownLatch(1);var instances=Executors.newFixedThreadPool(2);
        try{
            var runs=List.of(new ShippedWorkflowRevisionSeeder(configs,transactions),new ShippedWorkflowRevisionSeeder(configs,transactions)).stream()
                    .map(seeder->instances.submit(()->{start.await();seeder.seed();return null;})).toList();
            start.countDown();
            for(var run:runs)run.get(60,TimeUnit.SECONDS);
        }finally{instances.shutdownNow();}
        for(var s:EXPECTED_SCOPES){
            assertEquals(1L,rows("SELECT count(*) FROM workflow.workflow_config_assignments"+SCOPE,s),s.toString());
            assertEquals(1L,rows("SELECT count(*) FROM workflow.workflow_config_revisions"+SCOPE+" AND NOT builtin",s),s.toString());
            assertEquals(ShippedWorkflowRevisionSeeder.draftId(s),assigned(s).orElseThrow().workflowId());
        }
        assertEquals(8L,rows("SELECT count(*) FROM workflow.workflow_config_drafts"));
        assertEquals(8L,rows("SELECT count(*) FROM workflow.workflow_creation_receipts"));
    }

    /** A previous revision that is still serving cannot read the stage's card and gate: a failed start must leave no assignment. */
    @Test void failureOnALaterScopeCommitsNothing(){
        var before=ledger();var last=ShippedWorkflowRevisionSeeder.SCOPES.getLast();
        // A data-dependent failure after every scope's rows were written, as in timing initialisation for the last scope.
        var failing=new WorkflowConfigurationRepository(JdbcClient.create(dataSource),MAPPER,"workflow"){
            @Override public RevisionView publish(UUID id,long expected,UUID assignment,long actor,WorkflowConfigurationCompiler compiler){
                var published=super.publish(id,expected,assignment,actor,compiler);
                if(published.scope().equals(last))throw new IllegalStateException("Simulated failure publishing "+last);
                return published;
            }
        };
        asNobody();var logs=capture(ShippedWorkflowRevisionSeeder.class);IllegalStateException failure;
        try{failure=assertThrows(IllegalStateException.class,()->new ShippedWorkflowRevisionSeeder(failing,transactions).seed());}
        finally{release(ShippedWorkflowRevisionSeeder.class,logs);}
        assertEquals("Simulated failure publishing "+last,failure.getMessage(),"The failure propagates and fails startup");
        assertTrue(logs.list.stream().map(ILoggingEvent::getFormattedMessage).noneMatch(m->m.startsWith("Quotation stage shipped")),"Nothing is reported shipped");
        assertEquals(before,ledger(),"Nothing is committed for any scope");
        assertEquals(Map.of(),assignments());
        seed();
        assertEquals(8,assignments().size(),"A clean start ships every scope");
        for(var s:EXPECTED_SCOPES)assertEquals(ShippedWorkflowRevisionSeeder.draftId(s),assigned(s).orElseThrow().workflowId(),s.toString());
    }

    @Test void newOrderUsesShippedRevision(){
        seed();var revision=assigned(FLIERS).orElseThrow();
        String order=place(FLIERS,revision.publishedAt().plusSeconds(1));
        assertEquals(10L,instanceSteps(order));
        asSetup();var runtime=service.runtime(order);
        assertTrue(runtime.configured());assertEquals(revision.id(),runtime.revisionId());
        assertEquals(List.of("ORDER_DETAILS","DESIGNING_ACTIVITY","QUOTATION_BILLING","CDR_CONVERSION"),codes(runtime.template().steps()).subList(0,4));
        // Wholesale notebooks have no design stage: the quotation follows Order Details.
        var plain=assigned(PLAIN_NOTEBOOKS).orElseThrow();String notebook=place(PLAIN_NOTEBOOKS,plain.publishedAt().plusSeconds(1));
        assertEquals(6L,instanceSteps(notebook));
        asSetup();assertEquals(List.of("ORDER_DETAILS","QUOTATION_BILLING"),codes(service.runtime(notebook).template().pathFor(false)).subList(0,2));
    }

    @Test void existingOrdersKeepTheirWorkflow(){
        String flier=place(FLIERS,PLACED);String notebook=place(CUSTOMISED_NOTEBOOKS,PLACED);
        var flierPin=pin(flier);var notebookPin=pin(notebook);
        assertEquals(9L,instanceSteps(flier));assertEquals(12L,instanceSteps(notebook));
        seed();
        assertEquals(flierPin,pin(flier));assertEquals(notebookPin,pin(notebook));
        assertEquals(9L,instanceSteps(flier));assertEquals(12L,instanceSteps(notebook));
        asSetup();var runtime=service.runtime(flier);
        assertFalse(runtime.configured());assertEquals(WorkflowConfigurationPolicy.bootstrapSeed(FLIERS,false).id(),runtime.revisionId());
        assertEquals(9,runtime.template().steps().size());assertFalse(codes(runtime.template().steps()).contains("QUOTATION_BILLING"));
        // A tracker created late for an order placed before the release also keeps the built-in workflow.
        String delayed=place(FLIERS,PLACED);
        assertEquals(9L,instanceSteps(delayed));asSetup();assertFalse(service.runtime(delayed).configured());
    }
}
