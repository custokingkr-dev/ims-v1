package com.custoking.ims.operationsservice.application.orderworkflow.configuration;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.template.*;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.Role;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class WorkflowConfigurationCompilerTest {
    final WorkflowConfigurationCompiler compiler = new WorkflowConfigurationCompiler();
    final Scope belt = new Scope(WorkflowTemplates.GENERAL_ITEM,"BELTS",null);
    final Scope notebook = new Scope(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",true);
    final Scope plain = new Scope(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",false);
    static Document stages(Document doc,List<Stage> stages){return new Document(doc.name(),doc.introMessage(),stages);}
    static Stage spec(Stage old,StepSpec spec){return new Stage(old.key(),spec,old.fieldOrder(),old.checklistOrder(),old.checklistItemKeys(),old.requiredFields(),old.approval());}
    static StepSpec change(StepSpec s,String title,Map<String,FieldSpec> fields,Map<String,ChecklistSpec> lists,List<GateSpec> gates){return new StepSpec(s.order(),s.code(),title,s.description(),s.phase(),s.defaultSla(),s.customisedOnly(),s.icon(),s.tabs(),s.blocks(),fields,lists,gates,s.signOff(),s.superadminCompletes());}
    static Stage byCode(Document doc,String code){return doc.stages().stream().filter(s->s.spec().code().equals(code)).findFirst().orElseThrow();}
    static int index(Document doc,Stage stage){return doc.stages().indexOf(stage);}
    static Document replace(Document doc,Stage old,Stage next){var all=new ArrayList<>(doc.stages());all.set(index(doc,old),next);return stages(doc,all);}
    static void bad(Runnable r){assertEquals(400,assertThrows(ResponseStatusException.class,r::run).getStatusCode().value());}
    static String reason(Runnable r){var refused=assertThrows(ResponseStatusException.class,r::run);assertEquals(400,refused.getStatusCode().value());return refused.getReason();}
    static final String QUOTATION="QUOTATION_BILLING";
    final Scope fliers=new Scope(WorkflowTemplates.FLIER,"FLIERS",null);
    /** The categories priced by a school quotation (design "Quotation & Billing"), both notebook variants included. */
    static final List<Scope> QUOTATION_SCOPES=List.of(new Scope(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",true),new Scope(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",false),
            new Scope(WorkflowTemplates.FLIER,"FLIERS",null),new Scope(WorkflowTemplates.FLEX,"FLEX",null),new Scope(WorkflowTemplates.BILL_BOOK,"BILLBOOKS",null),
            new Scope(WorkflowTemplates.BILL_BOOK,"BILL_BOOKS",null),new Scope(WorkflowTemplates.GENERAL_ITEM,"STANDEES",null),new Scope(WorkflowTemplates.GENERAL_ITEM,"CERTIFICATES",null));
    static final List<Scope> OTHER_SCOPES=List.of(new Scope(WorkflowTemplates.GENERAL_ITEM,"TIES",null),new Scope(WorkflowTemplates.GENERAL_ITEM,"BELTS",null),
            new Scope(WorkflowTemplates.GENERAL_ITEM,"FLUTE_BOARDS",null),new Scope(WorkflowTemplates.GENERAL_ITEM,"REPORT_CARDS",null),new Scope(WorkflowTemplates.GENERAL_ITEM,"BROCHURES",null),
            new Scope(WorkflowTemplates.GENERAL_ITEM,"NEW_ITEM",null),new Scope(WorkflowTemplates.FLIER,"OTHER_FLIERS",null),new Scope(WorkflowTemplates.NOTEBOOK,"DIARIES",true),new Scope(WorkflowTemplates.NOTEBOOK,"DIARIES",false));
    static String anchor(Scope scope){return Boolean.FALSE.equals(scope.customised())?"ORDER_DETAILS":"DESIGNING_ACTIVITY";}
    static List<String> codes(Document doc){return doc.stages().stream().map(s->s.spec().code()).toList();}
    static Document without(Document doc,String code){return stages(doc,doc.stages().stream().filter(s->!s.spec().code().equals(code)).toList());}
    static Document move(Document doc,String code,int at){var all=new ArrayList<>(doc.stages());var stage=byCode(doc,code);all.remove(stage);all.add(at,stage);return stages(doc,all);}
    static void checksumsMatch()throws Exception{
        var loader=WorkflowConfigurationCompilerTest.class.getClassLoader();String root="workflow-configuration/bootstrap-v1/";
        try(var input=loader.getResourceAsStream(root+"SHA256SUMS")){
            for(String line:new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList()){
                var parts=line.split("  ",2);try(var resource=loader.getResourceAsStream(root+parts[1])){
                    assertEquals(parts[0],java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(resource.readAllBytes())));
                }
            }
        }
    }

    @Test void allElevenBootstrapSnapshotsMatchTheirOriginalReleasePolicies(){
        var frozen=new WorkflowConfigurationPolicy();var shipped=new ClasspathWorkflowTemplates();
        for(String id:WorkflowTemplates.DEFINITION_IDS) {
            if(id.equals(WorkflowTemplates.NOTEBOOK))continue;
            var scope=new Scope(id,"DEFAULT",null);
            assertEquals(shipped.find(id,"DEFAULT",null,false).orElseThrow(),frozen.builtin(scope,false));
        }
        for(String category:List.of("BELTS","TIES","FLUTE_BOARDS","STANDEES")) {
            var scope=new Scope(WorkflowTemplates.GENERAL_ITEM,category,null);
            assertEquals(shipped.find(scope.definitionId(),category,null,false).orElseThrow(),frozen.builtin(scope,false));
        }
        assertEquals(shipped.find(notebook.definitionId(),"NOTEBOOKS",true,false).orElseThrow(),frozen.builtin(notebook,false));
        for(boolean legacy:List.of(false,true))assertEquals(shipped.find(plain.definitionId(),"NOTEBOOKS",false,legacy).orElseThrow(),frozen.builtin(plain,legacy));
    }
    @Test void minimumProfileKeepsBoundariesAndRequiresTheWholeDesignChainWhenEnabled(){
        var scope=new Scope(WorkflowTemplates.GENERAL_ITEM,"NEW_CATEGORY",null);
        var minimum=compiler.seed(scope,Protection.MINIMUM);assertEquals(2,compiler.compile(scope,minimum,Protection.MINIMUM).template().steps().size());
        var all=new ArrayList<>(minimum.stages());all.add(1,byCode(compiler.seed(scope),"DESIGNING_ACTIVITY"));
        bad(()->compiler.compile(scope,stages(minimum,all),Protection.MINIMUM));
        bad(()->compiler.seed(notebook,Protection.MINIMUM));bad(()->compiler.seed(belt,Protection.MINIMUM));
    }
    @Test void snapshotChecksumsArePortableAndNamesAndLabelsAreBounded()throws Exception{
        checksumsMatch();
        var doc=compiler.seed(belt);var custom=compiler.newStage("x".repeat(201),Phase.PRODUCTION);var all=new ArrayList<>(doc.stages());all.add(5,custom);bad(()->compiler.compile(belt,stages(doc,all)));
    }
    @Test void missingFamilyOrApprovalRoleAndUnknownRawGateReferencesAreBadRequests(){
        bad(()->new Scope(null,"NEW_CATEGORY",null));var doc=compiler.seed(belt);var custom=compiler.newStage("Review",Phase.PRODUCTION);
        var missingRole=new Stage(custom.key(),custom.spec(),List.of(),List.of(),Map.of(),List.of(),new ApprovalRule(null,false));
        var all=new ArrayList<>(doc.stages());all.add(5,missingRole);bad(()->compiler.compile(belt,stages(doc,all)));
        var unknown=spec(custom,change(custom.spec(),custom.spec().title(),Map.of(),Map.of(),List.of(GateSpec.fieldsPresent(List.of("missingField")))));
        var second=new ArrayList<>(doc.stages());second.add(5,unknown);bad(()->compiler.compile(belt,stages(doc,second)));
    }
    @Test void copyingABuiltinDoesNotInventExtraCardsForExistingSystemFields(){
        for(var seed:WorkflowConfigurationPolicy.bootstrapSeeds()){
            if(seed.legacy())continue;var doc=compiler.seed(seed.scope());var compiled=compiler.compile(seed.scope(),doc);
            for(int i=0;i<doc.stages().size();i++)assertEquals(doc.stages().get(i).spec().blocks(),compiled.template().steps().get(i).blocks(),seed.key()+" "+doc.stages().get(i).spec().code());
        }
    }
    @Test void newFieldsCannotImpersonateSystemCdrOrCompletionDateInputs(){
        var doc=compiler.seed(belt);var custom=compiler.newStage("Extra",Phase.PRODUCTION);
        for(String key:List.of("cdrLink","targetCompletion","revisedCompletion")){
            var field=new FieldSpec(key.equals("cdrLink")?FieldKind.URL:FieldKind.DATE,"Reserved",null,null,key.equals("cdrLink")?1000L:null,null,false);
            var stage=new Stage(custom.key(),change(custom.spec(),"Extra",Map.of(key,field),Map.of(),List.of()),List.of(key),List.of(),Map.of(),List.of(),null);
            var all=new ArrayList<>(doc.stages());all.add(1,stage);bad(()->compiler.compile(belt,stages(doc,all)));
        }
    }
    @Test void customStageIdsMustUseCanonicalUuidShape(){
        var doc=compiler.seed(belt);var custom=compiler.newStage("Extra",Phase.PRODUCTION);var old=custom.spec();String key="000000000-0000-0000-0000-000000000000";
        var spec=new StepSpec(1,"USER_"+key.replace("-",""),old.title(),old.description(),old.phase(),null,false,old.icon(),old.tabs(),old.blocks(),Map.of(),Map.of(),List.of(),null,false);
        var all=new ArrayList<>(doc.stages());all.add(1,new Stage(key,spec,List.of(),List.of(),Map.of(),List.of(),null));bad(()->compiler.compile(belt,stages(doc,all)));
    }

    @Test void builtinSeedsMatchEffectiveShippedPoliciesAndPlainNotebookHasFiveStages(){
        var definitions=new ClasspathWorkflowTemplates();
        for(var id:WorkflowTemplates.DEFINITION_IDS){
            var scope=new Scope(id,id.equals(WorkflowTemplates.NOTEBOOK)?"NOTEBOOKS":"TEST_CATEGORY",id.equals(WorkflowTemplates.NOTEBOOK)?true:null);
            var seed=compiler.seed(scope);var out=compiler.compile(scope,seed);
            int quotation=QUOTATION_SCOPES.contains(scope)?1:0;
            assertEquals(definitions.find(id,scope.categoryCode(),scope.customised(),false).orElseThrow().steps().size()+quotation,out.template().steps().size());
            assertEquals(seed.stages().size(),out.stageKeys().size());
        }
        var seed=without(compiler.seed(plain),QUOTATION);
        assertEquals(List.of("ORDER_DETAILS","PRODUCTION_PLANNING","PRODUCTION_FOLLOW_UP","VALIDATION_COUNT","DELIVERY_INVOICING"),seed.stages().stream().map(s->s.spec().code()).toList());
        assertEquals(5,compiler.compile(plain,seed).template().steps().size());
        assertEquals(List.of("BINDERS"),byCode(seed,"PRODUCTION_PLANNING").spec().gates().stream().filter(g->g.type()==GateType.VENDORS_SELECTED).findFirst().orElseThrow().categories());
    }
    @Test void addRemoveAndReorderOrdinaryStagesRetainsKeysAndContiguousCompiledPositions(){
        var original=compiler.seed(notebook);var all=new ArrayList<>(original.stages());
        var board=byCode(original,"BOARD_PROCUREMENT");var press=byCode(original,"PRINTING_PRESS");
        all.remove(board);all.remove(press);all.add(index(original,board),press);
        var custom=compiler.newStage("Packing audit",Phase.PRODUCTION);all.add(all.size()-1,custom);
        var out=compiler.compile(notebook,stages(original,all));
        assertEquals(java.util.stream.IntStream.rangeClosed(1,all.size()).boxed().toList(),out.template().steps().stream().map(StepSpec::order).toList());
        assertEquals(all.stream().map(Stage::key).toList(),new ArrayList<>(out.stageKeys().values()));
        assertFalse(out.template().steps().stream().anyMatch(s->s.code().equals("BOARD_PROCUREMENT")));
        assertEquals(13,original.stages().size(),"draft edits never mutate the seed");
    }
    @Test void protectedNotebookMilestonesCannotBeRemovedOrReclassified(){
        var doc=compiler.seed(notebook);
        for(String code:List.of("ORDER_DETAILS","DESIGNING_ACTIVITY","CDR_CONVERSION","HEAD_APPROVAL","PRODUCTION_PLANNING","PRE_PRINT_QUALITY_GATE","VALIDATION_COUNT","DELIVERY_INVOICING")){
            bad(()->compiler.compile(notebook,stages(doc,doc.stages().stream().filter(s->!s.spec().code().equals(code)).toList())));
        }
        bad(()->new Scope(WorkflowTemplates.GENERAL_ITEM,"NOTEBOOKS",null));
    }
    @Test void requiredMilestoneOrderAndEvidenceCannotBeWeakened(){
        var doc=compiler.seed(belt);var all=new ArrayList<>(doc.stages());Collections.swap(all,1,3);bad(()->compiler.compile(belt,stages(doc,all)));
        var delivery=byCode(doc,"DELIVERY_INVOICING");var fields=new LinkedHashMap<>(delivery.spec().fields());fields.remove("proofLink");
        bad(()->compiler.compile(belt,replace(doc,delivery,spec(delivery,change(delivery.spec(),delivery.spec().title(),fields,delivery.spec().checklists(),delivery.spec().gates())))));
        var validation=byCode(compiler.seed(notebook),"VALIDATION_COUNT");
        var nb=compiler.seed(notebook);bad(()->compiler.compile(notebook,replace(nb,byCode(nb,"VALIDATION_COUNT"),spec(validation,change(validation.spec(),validation.spec().title(),validation.spec().fields(),validation.spec().checklists(),validation.spec().gates().stream().filter(g->g.type()!=GateType.COUNTS_CONSISTENT).toList())))));
    }
    @Test void notebookPlainCannotReintroduceRetiredDesignOrFactoryStages(){
        var doc=compiler.seed(plain);var all=new ArrayList<>(doc.stages());all.add(1,byCode(compiler.seed(notebook),"DESIGNING_ACTIVITY"));bad(()->compiler.compile(plain,stages(doc,all)));
    }
    @Test void stableChecklistItemsCanMoveWithoutBeingReidentified(){
        var doc=compiler.seed(belt);var old=byCode(doc,"PRODUCTION_FOLLOW_UP");String key=old.checklistOrder().getFirst();
        var list=old.spec().checklists().get(key);var labels=new ArrayList<>(list.items());Collections.swap(labels,0,1);
        var ids=new ArrayList<>(old.checklistItemKeys().get(key));Collections.swap(ids,0,1);
        var lists=new LinkedHashMap<>(old.spec().checklists());lists.put(key,new ChecklistSpec(labels,list.signOffItem(),list.source()));
        var keys=new LinkedHashMap<>(old.checklistItemKeys());keys.put(key,ids);
        var moved=new Stage(old.key(),change(old.spec(),old.spec().title(),old.spec().fields(),lists,old.spec().gates()),old.fieldOrder(),old.checklistOrder(),keys,old.requiredFields(),null);
        var changed=compiler.compile(belt,replace(doc,old,moved));
        assertEquals(ids,changed.document().stages().get(index(doc,old)).checklistItemKeys().get(key));
        assertNotEquals(compiler.compile(belt,doc).ruleHashes().get(old.key()),changed.ruleHashes().get(old.key()),"changed checklist meaning is visible to migration planner");
    }
    @Test void duplicateMissingOrInventedIdentitiesAndReservedFieldsAreRejected(){
        var doc=compiler.seed(belt);var all=new ArrayList<>(doc.stages());all.set(1,all.getFirst());var duplicate=stages(doc,all);bad(()->compiler.compile(belt,duplicate));
        var custom=compiler.newStage("Custom",Phase.PRODUCTION);var f=new FieldSpec(FieldKind.TEXT,"Forged approval",null,null,100L,null,false);
        var fields=Map.of("signOff",f);var forged=new Stage(custom.key(),change(custom.spec(),custom.spec().title(),fields,Map.of(),List.of()),List.of("signOff"),List.of(),Map.of(),List.of(),null);
        all=new ArrayList<>(doc.stages());all.add(5,forged);var badDoc=stages(doc,all);bad(()->compiler.compile(belt,badDoc));
        var old=byCode(doc,"PRODUCTION_FOLLOW_UP");var broken=new Stage(old.key(),old.spec(),old.fieldOrder(),old.checklistOrder(),Map.of(),old.requiredFields(),null);bad(()->compiler.compile(belt,replace(doc,old,broken)));
    }
    @Test void configuredApprovalUsesOneRoleAndAnExplicitCommentRequirement(){
        for(String role:List.of("ASSIGNED_OPERATOR","OPERATOR_SUPERADMIN","SUPERADMIN")){
            var doc=compiler.seed(belt);var custom=compiler.newStage("Review packing",Phase.VERIFICATION);
            custom=new Stage(custom.key(),custom.spec(),custom.fieldOrder(),custom.checklistOrder(),custom.checklistItemKeys(),custom.requiredFields(),new ApprovalRule(role,true));
            var all=new ArrayList<>(doc.stages());all.add(all.size()-1,custom);var out=compiler.compile(belt,stages(doc,all));
            var result=out.template().steps().get(all.size()-2);
            assertTrue(result.hasGate(GateType.SIGNED_OFF));assertTrue(result.hasBlock(BlockType.SIGN_OFF));
            assertEquals(role,result.signOff().approverRole());assertTrue(result.signOff().commentRequired());
            assertEquals(role.equals("ASSIGNED_OPERATOR")?Role.OPERATOR:Role.SUPERADMIN,result.signOff().role());
        }
    }
    @Test void unknownApprovalRolesAndProtectedApprovalOverridesAreRejected(){
        var doc=compiler.seed(notebook);var qc=byCode(doc,"PRE_PRINT_QUALITY_GATE");
        var bad=new Stage(qc.key(),qc.spec(),qc.fieldOrder(),qc.checklistOrder(),qc.checklistItemKeys(),qc.requiredFields(),new ApprovalRule("SUPERADMIN",false));
        bad(()->compiler.compile(notebook,replace(doc,qc,bad)));
        var plainCustom=compiler.newStage("Review",Phase.PRODUCTION);var hacked=new Stage(plainCustom.key(),plainCustom.spec(),List.of(),List.of(),Map.of(),List.of(),new ApprovalRule("ADMIN",false));
        var all=new ArrayList<>(doc.stages());all.add(5,hacked);bad(()->compiler.compile(notebook,stages(doc,all)));
    }
    @Test void compiledDraftsRemainEditableAndOrdinaryProductionCanRequireApproval(){
        var doc=compiler.seed(belt);var production=byCode(doc,"PRODUCTION_FOLLOW_UP");
        var added=new Stage(production.key(),production.spec(),production.fieldOrder(),production.checklistOrder(),production.checklistItemKeys(),production.requiredFields(),new ApprovalRule("OPERATOR_SUPERADMIN",true));
        var first=compiler.compile(belt,replace(doc,production,added));
        assertEquals(first,compiler.compile(belt,first.document()));
        var extra=compiler.newStage("Extra approval",Phase.PRODUCTION);
        extra=new Stage(extra.key(),extra.spec(),extra.fieldOrder(),extra.checklistOrder(),extra.checklistItemKeys(),extra.requiredFields(),new ApprovalRule("ASSIGNED_OPERATOR",false));
        var all=new ArrayList<>(doc.stages());all.add(5,extra);var custom=compiler.compile(belt,stages(doc,all));
        assertEquals(custom,compiler.compile(belt,custom.document()));
    }
    @Test void limitsAndFieldReferencesAreValidated(){
        var doc=compiler.seed(belt);var all=new ArrayList<>(doc.stages());while(all.size()<31)all.add(all.size()-1,compiler.newStage("Extra",Phase.PRODUCTION));var tooLong=stages(doc,all);bad(()->compiler.compile(belt,tooLong));
        var custom=compiler.newStage("Fields",Phase.PRODUCTION);var fields=new LinkedHashMap<String,FieldSpec>();for(int n=0;n<51;n++)fields.put("field"+n,new FieldSpec(FieldKind.TEXT,"Field "+n,null,null,100L,null,false));
        var many=new Stage(custom.key(),change(custom.spec(),"Fields",fields,Map.of(),List.of()),new ArrayList<>(fields.keySet()),List.of(),Map.of(),List.of(),null);all=new ArrayList<>(doc.stages());all.add(5,many);var tooMany=stages(doc,all);bad(()->compiler.compile(belt,tooMany));
        var missing=new Stage(custom.key(),custom.spec(),List.of(),List.of(),Map.of(),List.of("unknownField"),null);all=new ArrayList<>(doc.stages());all.add(5,missing);var missingDoc=stages(doc,all);bad(()->compiler.compile(belt,missingDoc));
        bad(()->compiler.compile(belt,new Document("x".repeat(524289),doc.introMessage(),doc.stages())));
    }
    @Test void checklistCapIs100AndRetiredSchoolPdfCannotReturn(){
        var doc=compiler.seed(belt);var custom=compiler.newStage("Checks",Phase.PRODUCTION);
        var labels=java.util.stream.IntStream.range(0,100).mapToObj(i->"Check "+i).toList();var keys=java.util.stream.IntStream.range(0,100).mapToObj(i->"item"+i).toList();
        var checks=Map.of("customChecks",new ChecklistSpec(labels,null,"ours"));var spec=change(custom.spec(),"Checks",Map.of(),checks,List.of());
        var stage=new Stage(custom.key(),spec,List.of(),List.of("customChecks"),Map.of("customChecks",keys),List.of(),null);var all=new ArrayList<>(doc.stages());all.add(5,stage);var hundred=stages(doc,all);assertDoesNotThrow(()->compiler.compile(belt,hundred));
        var pdf=new Stage(custom.key(),change(custom.spec(),"Retired",Map.of("orderPdfLink",new FieldSpec(FieldKind.URL,"Old PDF",null,null,1000L,null,false)),Map.of(),List.of()),List.of("orderPdfLink"),List.of(),Map.of(),List.of(),null);
        all=new ArrayList<>(doc.stages());all.add(5,pdf);var forbidden=stages(doc,all);bad(()->compiler.compile(belt,forbidden));
    }
    @Test void knownPrintedCategoryFamiliesCannotBeChangedToEvadeTheirDomainControls(){
        for(String category:List.of("BELTS","TIES","FLUTE_BOARDS","STANDEES","CERTIFICATES","REPORT_CARDS","BROCHURES"))
            bad(()->new Scope(WorkflowTemplates.NOTEBOOK,category,false));
    }

    @Test void establishedGenericCategoriesCannotClaimTheNewUnmappedMinimumPolicy(){
        for(String category:List.of("BELTS","TIES","FLUTE_BOARDS","STANDEES","CERTIFICATES","REPORT_CARDS","BROCHURES"))
            bad(()->compiler.seed(new Scope(WorkflowTemplates.GENERAL_ITEM,category,null),Protection.MINIMUM));
    }

    static Stage controls(Stage old,List<BlockSpec> blocks,List<GateSpec> gates){
        var s=old.spec();return spec(old,new StepSpec(s.order(),s.code(),s.title(),s.description(),s.phase(),s.defaultSla(),s.customisedOnly(),s.icon(),s.tabs(),blocks,s.fields(),s.checklists(),gates,s.signOff(),s.superadminCompletes()));
    }
    @Test void specialisedControlsCannotBeIntroducedOnIntakeOrDuplicatedOnSystemStages(){
        var minimumScope=new Scope(WorkflowTemplates.GENERAL_ITEM,"NEW_CATEGORY",null);var minimum=compiler.seed(minimumScope,Protection.MINIMUM);var intake=minimum.stages().getFirst();
        var forged=new ArrayList<>(intake.spec().blocks());forged.add(BlockSpec.of(BlockType.DESIGN_FILES));
        bad(()->compiler.compile(minimumScope,replace(minimum,intake,controls(intake,forged,intake.spec().gates())),Protection.MINIMUM));
        var doc=compiler.seed(belt);var design=byCode(doc,"DESIGNING_ACTIVITY");var duplicate=new ArrayList<>(design.spec().blocks());duplicate.add(design.spec().blocks().stream().filter(block->block.type()==BlockType.DESIGN_FILES).findFirst().orElseThrow());
        bad(()->compiler.compile(belt,replace(doc,design,controls(design,duplicate,design.spec().gates()))));
        var gates=new ArrayList<>(design.spec().gates());gates.add(GateSpec.of(GateType.DESIGN_FILES_PRESENT));
        bad(()->compiler.compile(belt,replace(doc,design,controls(design,design.spec().blocks(),gates))));
    }

    static Stage movedChecklist(Stage old,String name,boolean commentsFollow){
        var original=old.spec().checklists().get(name);var labels=new ArrayList<>(original.items());Collections.swap(labels,0,1);
        var ids=new ArrayList<>(old.checklistItemKeys().get(name));Collections.swap(ids,0,1);var lists=new LinkedHashMap<>(old.spec().checklists());lists.put(name,new ChecklistSpec(labels,original.signOffItem(),original.source()));
        var keys=new LinkedHashMap<>(old.checklistItemKeys());keys.put(name,ids);
        var blocks=old.spec().blocks().stream().map(block->{if(commentsFollow&&block.type()==BlockType.CHECKLIST&&name.equals(block.checklist())&&block.fields()!=null){var fields=new ArrayList<>(block.fields());Collections.swap(fields,0,1);return new BlockSpec(block.type(),block.title(),fields,block.checklist(),block.save(),block.categories(),block.suggestedByItem());}return block;}).toList();
        var s=old.spec();var spec=new StepSpec(s.order(),s.code(),s.title(),s.description(),s.phase(),s.defaultSla(),s.customisedOnly(),s.icon(),s.tabs(),blocks,s.fields(),lists,s.gates(),s.signOff(),s.superadminCompletes());
        return new Stage(old.key(),spec,old.fieldOrder(),old.checklistOrder(),keys,old.requiredFields(),old.approval());
    }
    @Test void billBookCommentsCannotBeReassignedToAnotherChecklistIdentity(){
        var scope=new Scope(WorkflowTemplates.BILL_BOOK,"BILLBOOKS",null);var doc=compiler.seed(scope);var old=byCode(doc,"PRODUCTION_FOLLOW_UP");var name=old.checklistOrder().getFirst();
        bad(()->compiler.compile(scope,replace(doc,old,movedChecklist(old,name,false))));
        assertDoesNotThrow(()->compiler.compile(scope,replace(doc,old,movedChecklist(old,name,true))));
    }

    @Test void seedInsertsQuotationAfterDesign(){
        var doc=compiler.seed(fliers);
        assertEquals(List.of("ORDER_DETAILS","DESIGNING_ACTIVITY",QUOTATION,"CDR_CONVERSION","HEAD_APPROVAL","PRODUCTION_PLANNING",
                "PRE_PRINT_QUALITY_CHECK","PRODUCTION_FOLLOW_UP","FINAL_APPROVAL","DELIVERY_INVOICING"),codes(doc));
        var stage=byCode(doc,QUOTATION);var s=stage.spec();
        assertEquals("sys:QUOTATION_BILLING",stage.key());assertEquals("Quotation & Billing",s.title());
        assertEquals("Share a price quotation with the school, then generate the invoice once it's accepted.",s.description());
        assertEquals(Phase.INTAKE,s.phase());assertEquals(com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla.hours(24),s.defaultSla());
        assertFalse(s.customisedOnly());assertFalse(s.superadminCompletes());assertEquals("Receipt",s.icon());assertEquals(List.of(Tab.WORK,Tab.ACTIVITY),s.tabs());
        assertEquals(List.of(new BlockSpec(BlockType.QUOTATION,"Quotation & Billing",null,null,null,null,null)),s.blocks());
        assertEquals(Map.of(),s.fields());assertEquals(Map.of(),s.checklists());assertNull(s.signOff());
        assertEquals(List.of(GateSpec.of(GateType.QUOTATION_ACCEPTED)),s.gates());
        assertTrue(stage.fieldOrder().isEmpty()&&stage.checklistOrder().isEmpty()&&stage.requiredFields().isEmpty()&&stage.approval()==null);
        var compiled=compiler.compile(fliers,doc).template();assertEquals(10,compiled.steps().size());var step=compiled.steps().get(2);
        assertEquals(QUOTATION,step.code());assertEquals(s.blocks(),step.blocks());assertEquals(s.gates(),step.gates());assertEquals(s.defaultSla(),step.defaultSla());
        for(var scope:QUOTATION_SCOPES){
            var seeded=codes(compiler.seed(scope));
            assertEquals(seeded.indexOf(anchor(scope))+1,seeded.indexOf(QUOTATION),scope.toString());
            assertEquals(1,Collections.frequency(seeded,QUOTATION),scope.toString());
            assertDoesNotThrow(()->compiler.compile(scope,compiler.seed(scope)),scope.toString());
            // The minimum profile keeps only intake and delivery, so it must never be offered where the stage belongs.
            bad(()->compiler.seed(scope,Protection.MINIMUM));
        }
    }
    @Test void seedInsertsQuotationAfterIntakeForWholesaleNotebooks(){
        var doc=compiler.seed(plain);
        assertEquals(List.of("ORDER_DETAILS",QUOTATION,"PRODUCTION_PLANNING","PRODUCTION_FOLLOW_UP","VALIDATION_COUNT","DELIVERY_INVOICING"),codes(doc));
        assertEquals(6,compiler.compile(plain,doc).template().steps().size());
        var customised=codes(compiler.seed(notebook));assertEquals(13,customised.size());
        assertEquals(List.of("ORDER_DETAILS","DESIGNING_ACTIVITY",QUOTATION,"CDR_CONVERSION"),customised.subList(0,4));
    }
    @Test void seedUnchangedForTies(){
        var ties=new Scope(WorkflowTemplates.GENERAL_ITEM,"TIES",null);var doc=compiler.seed(ties);
        assertEquals(9,doc.stages().size());assertFalse(codes(doc).contains(QUOTATION));
        assertEquals(new WorkflowConfigurationPolicy().builtin(ties,false).steps().stream().map(StepSpec::code).toList(),codes(doc));
        for(var scope:OTHER_SCOPES)assertFalse(codes(compiler.seed(scope)).contains(QUOTATION),scope.toString());
    }
    @Test void refusesStageInIneligibleScope(){
        var quotation=byCode(compiler.seed(fliers),QUOTATION);
        for(var scope:OTHER_SCOPES){
            var doc=compiler.seed(scope);var all=new ArrayList<>(doc.stages());all.add(2,quotation);
            assertTrue(reason(()->compiler.compile(scope,stages(doc,all))).contains("Quotation & Billing"),scope.toString());
        }
        // Nor can a custom stage carry the quotation card and gate into such a workflow.
        var ties=new Scope(WorkflowTemplates.GENERAL_ITEM,"TIES",null);var doc=compiler.seed(ties);var custom=compiler.newStage("Quotation",Phase.INTAKE);
        var all=new ArrayList<>(doc.stages());all.add(2,controls(custom,quotation.spec().blocks(),quotation.spec().gates()));bad(()->compiler.compile(ties,stages(doc,all)));
    }
    @Test void refusesStageBeforeDesign(){
        var doc=compiler.seed(fliers);
        assertTrue(reason(()->compiler.compile(fliers,move(doc,QUOTATION,1))).contains("Designing Activity"));
        var customised=compiler.seed(notebook);bad(()->compiler.compile(notebook,move(customised,QUOTATION,1)));
        var wholesale=compiler.seed(plain);bad(()->compiler.compile(plain,move(wholesale,QUOTATION,0)));
        // Later positions and leaving the stage out are allowed: it is a palette stage, not a required milestone.
        assertDoesNotThrow(()->compiler.compile(fliers,move(doc,QUOTATION,4)));
        assertDoesNotThrow(()->compiler.compile(plain,move(wholesale,QUOTATION,3)));
        assertDoesNotThrow(()->compiler.compile(fliers,without(doc,QUOTATION)));
        // Without its anchor there is nothing for the stage to follow.
        var standees=new Scope(WorkflowTemplates.GENERAL_ITEM,"STANDEES",null);
        bad(()->compiler.compile(standees,without(compiler.seed(standees),"DESIGNING_ACTIVITY")));
    }
    @Test void refusesDuplicateStage(){
        var doc=compiler.seed(fliers);var quotation=byCode(doc,QUOTATION);
        var twice=new ArrayList<>(doc.stages());twice.add(4,quotation);bad(()->compiler.compile(fliers,stages(doc,twice)));
        var custom=compiler.newStage("Quotation",Phase.INTAKE);
        var sameCode=new ArrayList<>(doc.stages());sameCode.add(4,new Stage(custom.key(),quotation.spec(),List.of(),List.of(),Map.of(),List.of(),null));bad(()->compiler.compile(fliers,stages(doc,sameCode)));
        var sameControls=new ArrayList<>(doc.stages());sameControls.add(4,controls(custom,quotation.spec().blocks(),quotation.spec().gates()));bad(()->compiler.compile(fliers,stages(doc,sameControls)));
    }
    @Test void refusesChangedQuotationControls(){
        var doc=compiler.seed(fliers);var quotation=byCode(doc,QUOTATION);var s=quotation.spec();
        bad(()->compiler.compile(fliers,replace(doc,quotation,controls(quotation,s.blocks(),List.of()))));
        bad(()->compiler.compile(fliers,replace(doc,quotation,controls(quotation,List.of(),s.gates()))));
        var doubled=new ArrayList<>(s.gates());doubled.add(GateSpec.of(GateType.QUOTATION_ACCEPTED));
        bad(()->compiler.compile(fliers,replace(doc,quotation,controls(quotation,s.blocks(),doubled))));
        var superadmin=spec(quotation,new StepSpec(s.order(),s.code(),s.title(),s.description(),s.phase(),s.defaultSla(),s.customisedOnly(),s.icon(),s.tabs(),s.blocks(),s.fields(),s.checklists(),s.gates(),s.signOff(),true));
        bad(()->compiler.compile(fliers,replace(doc,quotation,superadmin)));
        // The gate cannot be moved onto, or copied to, another system stage either.
        var design=byCode(doc,"DESIGNING_ACTIVITY");var gates=new ArrayList<>(design.spec().gates());gates.add(GateSpec.of(GateType.QUOTATION_ACCEPTED));
        bad(()->compiler.compile(fliers,replace(without(doc,QUOTATION),design,controls(design,design.spec().blocks(),gates))));
    }
    @Test void bootstrapHashesUnchanged()throws Exception{
        checksumsMatch();
        // The content hashes the immutable built-in revisions were first stored with; startup refuses any other.
        var pinned=Map.ofEntries(Map.entry("notebook-customised","118116d45e51a108c205127177227b66b4f7efc727a219aa4e4c1621e6876da0"),
                Map.entry("notebook-plain","e70145c31bbbe8aacac6133bdca3ef0d7220c8aae97f3dddcd529666d55d1a68"),
                Map.entry("notebook-plain-legacy","19d125110932dd785421207af78ba67bb5204bfca5fb9977307bb5141da3a7e2"),
                Map.entry("FLIER_ORDER_WORKFLOW","2a72a30b6f9feb373b6851c6baa9123e6944a37a7249713f60ef823f2fbaaaca"),
                Map.entry("FLEX_ORDER_WORKFLOW","f037726771d310f8e90d85f0f1fe28a2c0cd20370bb05b65c63e2d8398411e98"),
                Map.entry("BILL_BOOK_ORDER_WORKFLOW","228e2a6da05719388fc9e897c0627d15512cf4d745295cfdcdbe88ae9851fa17"),
                Map.entry("GENERAL_ITEM_ORDER_WORKFLOW","e60636038afe7c213054aa1f1323aaf2dfe71c8611663b6eb76df1c002febe5e"),
                Map.entry("BELTS","67050096f0e76aa75ab4d02585259550e4be7fce4ca7eb5eb3d5c8c426077548"),
                Map.entry("FLUTE_BOARDS","e0e51cff166cf83e9d2d04d4bd8853ca01ab11208a0e3bddf1e631cfe24f4bcd"),
                Map.entry("STANDEES","71989ed0e83c7fa439f44fc822e945617b7806e72c1d576f11beb67586dc8d63"),
                Map.entry("TIES","ded492bf26612baa319adb7c7a214bdfbf60b3d408a97969e84d7050bba76f80"));
        var seeds=WorkflowConfigurationPolicy.bootstrapSeeds();
        assertEquals(pinned.keySet(),new HashSet<>(seeds.stream().map(WorkflowConfigurationPolicy.BootstrapSeed::key).toList()));
        for(var seed:seeds){
            var compiled=compiler.bootstrap(seed.scope(),seed.legacy());
            assertEquals(pinned.get(seed.key()),WorkflowConfigurationCompiler.contentHash(compiled),seed.key());
            assertFalse(compiled.template().steps().stream().anyMatch(step->step.code().equals(QUOTATION)),seed.key());
        }
    }

}
