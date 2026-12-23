package com.custoking.ims.operationsservice.persistence;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.template.WorkflowTemplates;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;

class WorkflowConfigurationIntegrationTest {
    static PostgreSQLContainer<?> pg; static DriverManagerDataSource ds;
    final WorkflowConfigurationCompiler compiler=new WorkflowConfigurationCompiler();
    final Scope scope=new Scope(WorkflowTemplates.GENERAL_ITEM,"CONFIG_TEST",null);
    @BeforeAll static void start(){
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker required");
        pg=new PostgreSQLContainer<>("postgres:16");pg.start();
        var admin=JdbcClient.create(new DriverManagerDataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword()));
        admin.sql("CREATE ROLE workflow_owner LOGIN PASSWORD 'owner_test' NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB").update();
        admin.sql("GRANT CREATE ON DATABASE "+pg.getDatabaseName()+" TO workflow_owner").update();
        Flyway.configure().dataSource(pg.getJdbcUrl(),"workflow_owner","owner_test").schemas("workflow").defaultSchema("workflow").locations("classpath:db/migration/workflow").load().migrate();
        ds=new DriverManagerDataSource(pg.getJdbcUrl(),"workflow_owner","owner_test");
        tx(j->{repo(j).bootstrap(new WorkflowConfigurationCompiler());return null;});
    }
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    static <T>T tx(Function<JdbcClient,T> action){return new TransactionTemplate(new DataSourceTransactionManager(ds)).execute(s->{var jdbc=JdbcClient.create(ds);jdbc.sql("SET LOCAL app.bypass_rls='on'").update();return action.apply(jdbc);});}
    static WorkflowConfigurationRepository repo(JdbcClient j){return new WorkflowConfigurationRepository(j,JsonMapper.builder().build(),"workflow");}
    Scope unique(){return new Scope(scope.definitionId(),"TEST_"+UUID.randomUUID().toString().replace("-","").toUpperCase(Locale.ROOT),null);}
    DraftView create(Scope s){return tx(j->repo(j).create(s,compiler.seed(s),Protection.FULL,7));}
    RevisionView publish(DraftView d,UUID expected){return tx(j->repo(j).publish(d.id(),d.draftVersion(),expected,7,compiler));}
    @Test void creationRetryReturnsOneDraftAndRejectsDifferentPayloadOrActor()throws Exception{
        var s=unique();var op=UUID.randomUUID();var start=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
        try{Callable<DraftView> create=()->{start.await();return tx(j->repo(j).createOnce(op,s,compiler.seed(s),Protection.FULL,7,"a".repeat(64)));};var a=pool.submit(create);var b=pool.submit(create);start.countDown();assertEquals(a.get(10,TimeUnit.SECONDS).id(),b.get(10,TimeUnit.SECONDS).id());}finally{pool.shutdownNow();}
        assertEquals(1,tx(j->repo(j).list(s)).size());assertEquals(op,tx(j->repo(j).creation(op,7,"a".repeat(64))).id());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->tx(j->repo(j).creation(op,7,"b".repeat(64)))).getStatusCode().value());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->tx(j->repo(j).creation(op,8,"a".repeat(64)))).getStatusCode().value());
    }
    @Test void draftsAreIsolatedAndSavesUseOptimisticVersions(){
        var s=unique();var draft=create(s);assertTrue(tx(j->repo(j).assigned(s,OffsetDateTime.now())).isEmpty());
        var renamed=new Document("Changed",draft.document().introMessage(),draft.document().stages());
        var saved=tx(j->repo(j).save(draft.id(),draft.draftVersion(),renamed,7));assertEquals(1,saved.draftVersion());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->tx(j->repo(j).save(draft.id(),0,renamed,7))).getStatusCode().value());
        assertEquals("Changed",tx(j->repo(j).get(draft.id(),false)).document().name());
    }
    @Test void publishStoresImmutablePrivateRuntimeAndAsOfAssignmentHistory(){
        var s=unique();var draft=create(s);var before=OffsetDateTime.now().minusMinutes(1);var first=publish(draft,null);
        assertTrue(first.physicalDefinitionId().startsWith("CFG_"));assertEquals(1,first.revisionNumber());
        assertTrue(tx(j->repo(j).assigned(s,before)).isEmpty());assertEquals(first.id(),tx(j->repo(j).assigned(s,first.publishedAt())).orElseThrow().id());
        tx(j->{assertEquals(0,j.sql("UPDATE workflow.workflow_config_revisions SET content_hash='forged' WHERE id=:id").param("id",first.id()).update());
            assertEquals(0,j.sql("DELETE FROM workflow.workflow_config_assignments WHERE revision_id=:id").param("id",first.id()).update());
            var generic=new WorkflowReadRepository(j,"workflow");assertTrue(generic.definitions(false).stream().noneMatch(d->d.id().equals(first.physicalDefinitionId())));assertTrue(generic.steps(first.physicalDefinitionId()).isEmpty());return null;});
        var current=tx(j->repo(j).get(draft.id(),false));var second=publish(current,first.id());assertEquals(2,second.revisionNumber());
        assertEquals(first.id(),tx(j->repo(j).assigned(s,first.publishedAt())).orElseThrow().id());assertEquals(second.id(),tx(j->repo(j).assigned(s,second.publishedAt())).orElseThrow().id());
        assertEquals(2,tx(j->repo(j).versions(draft.id())).size());
    }
    @Test void failedCompilationAndStaleAssignmentCannotPublishAnything(){
        var s=unique();var a=create(s);var b=create(s);var published=publish(a,null);
        assertEquals(409,assertThrows(ResponseStatusException.class,()->publish(b,null)).getStatusCode().value());
        var invalid=new Document("Incomplete",b.document().introMessage(),List.of(b.document().stages().getFirst()));
        var saved=tx(j->repo(j).save(b.id(),b.draftVersion(),invalid,7));
        assertEquals(400,assertThrows(ResponseStatusException.class,()->publish(saved,published.id())).getStatusCode().value());
        assertEquals(published.id(),tx(j->repo(j).assigned(s,OffsetDateTime.now())).orElseThrow().id());assertTrue(tx(j->repo(j).versions(b.id())).isEmpty());
    }
    @Test void concurrentPublishHasOneWinnerAndDoesNotResetScope()throws Exception{
        var s=unique();var a=create(s);var b=create(s);var start=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
        try{var futures=List.of(a,b).stream().map(d->pool.submit(()->{start.await();try{publish(d,null);return 200;}catch(ResponseStatusException e){return e.getStatusCode().value();}})).toList();start.countDown();var results=new ArrayList<Integer>();for(var f:futures)results.add(f.get(20,TimeUnit.SECONDS));Collections.sort(results);assertEquals(List.of(200,409),results);}finally{pool.shutdownNow();}
    }
    @Test void immutableLedgersAndDraftsAreForcedRlsAndHiddenFromUnawareOwners(){
        var draft=create(unique());var revision=publish(draft,null);
        new TransactionTemplate(new DataSourceTransactionManager(ds)).executeWithoutResult(s->{var j=JdbcClient.create(ds);j.sql("SET LOCAL app.bypass_rls='off'").update();assertEquals(0,j.sql("SELECT count(*) FROM workflow.workflow_config_drafts").query(Integer.class).single());assertEquals(0,j.sql("SELECT count(*) FROM workflow.workflow_config_revisions").query(Integer.class).single());
            assertTrue(j.sql("SELECT bool_and(relrowsecurity AND relforcerowsecurity) FROM pg_class WHERE relnamespace='workflow'::regnamespace AND relkind IN ('r','p') AND relname LIKE 'workflow_config_%'").query(Boolean.class).single());});
        tx(j->{repo(j).aware();assertEquals(revision.id(),repo(j).revision(revision.id()).id());return null;});
    }
    @Test void oldGenericOwnerCannotSeeCompiledMetadataOrStartACompiledWorkflow(){
        var revision=publish(create(unique()),null);
        tx(j->{assertEquals(0,j.sql("SELECT count(*) FROM workflow.workflow_definitions WHERE id=:id").param("id",revision.physicalDefinitionId()).query(Integer.class).single());
            assertEquals(0,j.sql("SELECT count(*) FROM workflow.workflow_steps WHERE definition_id=:id").param("id",revision.physicalDefinitionId()).query(Integer.class).single());return null;});
        assertThrows(org.springframework.dao.DataAccessException.class,()->tx(j->j.sql("INSERT INTO workflow.workflow_instances(definition_id,entity_type,entity_id,school_id) VALUES(:definition,'OTHER','old-client',7)").param("definition",revision.physicalDefinitionId()).update()));
    }
    @Test void allBuiltinRevisionsAreSeededOnceAndNeverRefreshedFromMutableTemplates(){
        tx(j->{repo(j).bootstrap(compiler);repo(j).bootstrap(compiler);assertEquals(11,j.sql("SELECT count(*) FROM workflow.workflow_config_revisions WHERE builtin").query(Integer.class).single());return null;});
    }
    @Test void jsonbRoundTripPreservesExplicitFieldAndChecklistDisplayOrder(){
        var revision=publish(create(unique()),null);var loaded=tx(j->repo(j).revision(revision.id()));
        for(int i=0;i<loaded.compiled().document().stages().size();i++){
            var stage=loaded.compiled().document().stages().get(i);var spec=loaded.compiled().template().steps().get(i);
            assertEquals(stage.fieldOrder(),new ArrayList<>(spec.fields().keySet()),stage.spec().code());
            assertEquals(stage.fieldOrder(),new ArrayList<>(stage.spec().fields().keySet()),stage.spec().code());
            assertEquals(stage.checklistOrder(),new ArrayList<>(spec.checklists().keySet()),stage.spec().code());
        }
    }
    @Test void publicationRejectsForgedIntakeDesignAuthorityWithoutInstallingAnyRevision(){
        var s=unique();var doc=compiler.seed(s,Protection.MINIMUM);var first=doc.stages().getFirst();var old=first.spec();
        var blocks=new ArrayList<>(old.blocks());blocks.add(com.custoking.ims.operationsservice.application.orderworkflow.template.BlockSpec.of(com.custoking.ims.operationsservice.application.orderworkflow.template.BlockType.DESIGN_FILES));
        var hacked=new com.custoking.ims.operationsservice.application.orderworkflow.template.StepSpec(old.order(),old.code(),old.title(),old.description(),old.phase(),old.defaultSla(),old.customisedOnly(),old.icon(),old.tabs(),blocks,old.fields(),old.checklists(),old.gates(),old.signOff(),old.superadminCompletes());
        var stages=new ArrayList<>(doc.stages());stages.set(0,new Stage(first.key(),hacked,first.fieldOrder(),first.checklistOrder(),first.checklistItemKeys(),first.requiredFields(),first.approval()));
        var draft=tx(j->repo(j).create(s,new Document(doc.name(),doc.introMessage(),stages),Protection.MINIMUM,7));
        assertEquals(400,assertThrows(ResponseStatusException.class,()->publish(draft,null)).getStatusCode().value());
        assertTrue(Boolean.TRUE.equals(tx(j->repo(j).assigned(s,null).isEmpty())));
        assertEquals(0,tx(j->repo(j).get(draft.id(),false)).draftVersion());
        assertEquals(0L,tx(j->j.sql("SELECT count(*) FROM workflow.workflow_config_revisions WHERE workflow_id=:id").param("id",draft.id()).query(Long.class).single()).longValue());
    }

}
