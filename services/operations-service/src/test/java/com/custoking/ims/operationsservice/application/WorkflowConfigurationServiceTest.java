package com.custoking.ims.operationsservice.application;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.infrastructure.CatalogOrderGateway;
import com.custoking.ims.operationsservice.persistence.WorkflowConfigurationRepository;
import com.custoking.ims.operationsservice.security.TenantContext;
import org.junit.jupiter.api.*;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class WorkflowConfigurationServiceTest {
    final WorkflowConfigurationRepository repo=mock(WorkflowConfigurationRepository.class);
    final CatalogOrderGateway catalog=mock(CatalogOrderGateway.class);
    final Scope scope=new Scope("GENERAL_ITEM_ORDER_WORKFLOW","NEW_CATEGORY",null);
    final UUID id=UUID.randomUUID();
    final WorkflowConfigurationCompiler compiler=new WorkflowConfigurationCompiler();
    final TransactionTemplate tx=new TransactionTemplate(new AbstractPlatformTransactionManager(){
        protected Object doGetTransaction(){return new Object();}protected void doBegin(Object x,TransactionDefinition d){}protected void doCommit(DefaultTransactionStatus s){}protected void doRollback(DefaultTransactionStatus s){}
    });
    final WorkflowConfigurationService service=new WorkflowConfigurationService(repo,catalog,tx);
    @BeforeEach void actor(){TenantContext.set(new TenantContext(7L,"test@example.invalid","OPERATOR_SUPERADMIN",null,null,Set.of("workflow:setup")));when(repo.get(id,false)).thenReturn(new DraftView(id,scope,Protection.FULL,0,compiler.seed(scope),null,null,7));}
    @AfterEach void clear(){TenantContext.clear();}
    @Test void publishingRequiresMatchingProtocolAndDatabaseBeforeAnyWrite(){
        when(repo.databaseIdentity()).thenReturn("same-db");
        when(catalog.workflowConfiguration(scope.categoryCode())).thenReturn(new CatalogOrderGateway.WorkflowCapability(0,"same-db",scope.categoryCode(),null,null));
        assertEquals(503,assertThrows(ResponseStatusException.class,()->service.publish(id,0,null)).getStatusCode().value());
        when(catalog.workflowConfiguration(scope.categoryCode())).thenReturn(new CatalogOrderGateway.WorkflowCapability(1,"other-db",scope.categoryCode(),null,null));
        assertEquals(503,assertThrows(ResponseStatusException.class,()->service.publish(id,0,null)).getStatusCode().value());verify(repo,never()).publish(any(),anyLong(),any(),anyLong(),any());
    }
    @Test void peerCheckRunsOutsideTransactionAndSuccessUsesTheExpectedDraftAndAssignment(){
        when(repo.databaseIdentity()).thenReturn("same-db");when(catalog.workflowConfiguration(scope.categoryCode())).thenAnswer(x->{assertFalse(TransactionSynchronizationManager.isActualTransactionActive());return new CatalogOrderGateway.WorkflowCapability(1,"same-db",scope.categoryCode(),null,null);});
        service.publish(id,0,null);verify(repo).publish(eq(id),eq(0L),isNull(),eq(7L),any());
    }
    @Test void rootSuperadminAndOperatorCannotEditOrPublish(){
        for(String role:List.of("SUPERADMIN","OPERATOR")){
            TenantContext.set(new TenantContext(7L,"test@example.invalid",role,null,null,Set.of("workflow:setup")));
            assertEquals(403,assertThrows(com.custoking.ims.operationsservice.application.orderworkflow.rules.WorkflowRuleViolation.class,()->service.list(scope)).httpStatus());
        }verifyNoInteractions(catalog);verify(repo,never()).list(any());
    }
    @Test void anAlreadyApprovedMinimumRevisionCanBeCopiedForItsOwnActivatedCategory(){
        var revisionId=UUID.randomUUID();var compiled=compiler.compile(scope,compiler.seed(scope,Protection.MINIMUM),Protection.MINIMUM);
        when(repo.revision(revisionId)).thenReturn(new RevisionView(revisionId,id,scope,Protection.MINIMUM,1,"CFG_TEST",compiled,"a".repeat(64),null,7,false));
        when(catalog.workflowConfiguration(scope.categoryCode())).thenReturn(new CatalogOrderGateway.WorkflowCapability(1,"same-db",scope.categoryCode(),scope.definitionId(),"NEW"));
        service.create(scope,"Edit approved minimum",revisionId,false,UUID.randomUUID());
        verify(repo).createOnce(any(),eq(scope),any(),eq(Protection.MINIMUM),eq(7L),anyString());
    }
    @Test void aMinimumCopyCannotWeakenAnotherActivatedCategory(){
        var other=new Scope(scope.definitionId(),"OTHER_CATEGORY",null);var revisionId=UUID.randomUUID();var compiled=compiler.compile(other,compiler.seed(other,Protection.MINIMUM),Protection.MINIMUM);
        when(repo.revision(revisionId)).thenReturn(new RevisionView(revisionId,id,other,Protection.MINIMUM,1,"CFG_TEST",compiled,"a".repeat(64),null,7,false));
        when(catalog.workflowConfiguration(scope.categoryCode())).thenReturn(new CatalogOrderGateway.WorkflowCapability(1,"same-db",scope.categoryCode(),scope.definitionId(),"NEW"));
        assertEquals(400,assertThrows(ResponseStatusException.class,()->service.create(scope,"Weaken",revisionId,false,UUID.randomUUID())).getStatusCode().value());verify(repo,never()).createOnce(any(),any(),any(),any(),anyLong(),anyString());
    }
    @Test void copyIntoIneligibleCategoryDropsQuotationStage(){
        var certificates=new Scope("GENERAL_ITEM_ORDER_WORKFLOW","CERTIFICATES",null);var reportCards=new Scope("GENERAL_ITEM_ORDER_WORKFLOW","REPORT_CARDS",null);
        var source=copied(certificates,reportCards);
        var keys=source.document().stages().stream().map(Stage::key).filter(key->!key.equals("sys:QUOTATION_BILLING")).toList();
        assertTrue(source.document().stages().stream().anyMatch(stage->stage.key().equals("sys:QUOTATION_BILLING")),"the source revision has the stage");
        assertEquals(keys,draftDocument(reportCards).stages().stream().map(Stage::key).toList(),"only the quotation stage is left behind");
        var fliers=new Scope("FLIER_ORDER_WORKFLOW","FLIERS",null);var same=copied(fliers,fliers);
        assertEquals(same.document().stages().stream().map(Stage::key).toList(),draftDocument(fliers).stages().stream().map(Stage::key).toList(),"an eligible copy keeps it");
    }
    Compiled copied(Scope from,Scope into){
        var revisionId=UUID.randomUUID();var compiled=compiler.compile(from,compiler.seed(from));
        when(repo.revision(revisionId)).thenReturn(new RevisionView(revisionId,id,from,Protection.FULL,1,"CFG_TEST",compiled,"a".repeat(64),null,7,false));
        when(catalog.workflowConfiguration(into.categoryCode())).thenReturn(new CatalogOrderGateway.WorkflowCapability(1,"same-db",into.categoryCode(),into.definitionId(),"NEW"));
        service.create(into,"Copied",revisionId,false,UUID.randomUUID());return compiled;
    }
    Document draftDocument(Scope scope){
        var document=org.mockito.ArgumentCaptor.forClass(Document.class);
        verify(repo).createOnce(any(),eq(scope),document.capture(),eq(Protection.FULL),eq(7L),anyString());return document.getValue();
    }
    @Test void mappedCategoriesCannotRequestAMinimumProfile(){
        when(catalog.workflowConfiguration(scope.categoryCode())).thenReturn(new CatalogOrderGateway.WorkflowCapability(1,"same-db",scope.categoryCode(),scope.definitionId(),"NEW"));
        assertEquals(400,assertThrows(ResponseStatusException.class,()->service.create(scope,"New",null,true)).getStatusCode().value());verify(repo,never()).create(any(),any(),any(),anyLong());
    }
}
