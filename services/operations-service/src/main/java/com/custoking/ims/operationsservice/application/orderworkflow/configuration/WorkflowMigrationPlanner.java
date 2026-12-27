package com.custoking.ims.operationsservice.application.orderworkflow.configuration;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.StepDataRules;
import com.custoking.ims.operationsservice.application.orderworkflow.template.*;
import com.custoking.ims.operationsservice.application.whatsapp.CompletionDate;
import com.custoking.ims.operationsservice.persistence.OrderWorkflowRepository.StepRow;
import java.util.*;

/** Pure planning shared by preview and apply. Input rows remain the immutable archival source. */
public final class WorkflowMigrationPlanner {
    public record Source(Scope scope,String status,UUID revisionId,Compiled compiled,List<StepRow> rows,
                         Set<String> callbackStageKeys,Set<String> validApprovalKeys){
        public Source{rows=List.copyOf(rows);callbackStageKeys=Set.copyOf(callbackStageKeys);validApprovalKeys=Set.copyOf(validApprovalKeys);}
    }
    public record Change(String stageKey,String kind,Integer fromStep,Integer toStep,String title) { }
    public record MappedStage(String stageKey,Integer fromStep,StepRow row,boolean approvalRetained,
                              boolean approvalInvalidated,List<String> unmetRequirements){
        public MappedStage{unmetRequirements=List.copyOf(unmetRequirements);}
    }
    public record Plan(UUID sourceRevisionId,UUID targetRevisionId,String activeStageKey,List<MappedStage> stages,
                       List<Change> changes,List<String> blockers){
        public Plan{stages=List.copyOf(stages);changes=List.copyOf(changes);blockers=List.copyOf(blockers);}
    }
    // QUOTATION_ACCEPTED and the QUOTATION card are deliberately absent here and from CAPABILITIES: the quotation lives in
    // school-core keyed by order and no migration touches it, so an Operator Superadmin may move an order still at Order
    // Details or Designing Activity onto a revision that adds the Quotation & Billing stage (design "Existing open
    // orders"). Orders already past the insertion point stay refused by the COMPLETED_PREFIX rule.
    private static final Set<GateType> EXTERNAL=Set.of(GateType.DESIGN_FILES_PRESENT,GateType.HEAD_APPROVED,GateType.VENDORS_SELECTED,GateType.COUNTS_CONSISTENT);
    private static final Set<BlockType> CAPABILITIES=Set.of(BlockType.DESIGN_FILES,BlockType.VENDOR_SELECTION,BlockType.SEND_BACK,BlockType.HEAD_APPROVAL,BlockType.CDR_FOR_APPROVAL);
    public Plan plan(Source source,Scope targetScope,UUID targetRevisionId,Compiled target){
        var blockers=new LinkedHashSet<String>();var changes=new ArrayList<Change>();var mapped=new ArrayList<MappedStage>();
        if(!"IN_PROGRESS".equals(source.status()))blockers.add("ORDER_CLOSED");
        if(!source.scope().equals(targetScope))blockers.add("SCOPE_MISMATCH");
        if(source.revisionId().equals(targetRevisionId))blockers.add("ALREADY_ON_TARGET");
        var before=stages(source.compiled(),source.scope());var after=stages(target,targetScope);var oldRows=new LinkedHashMap<String,StepRow>();
        for(var row:source.rows()){
            String key=source.compiled().stageKeys().get(row.stepOrder());if(key==null||oldRows.put(key,row)!=null)blockers.add("SOURCE_PATH_INVALID");
        }
        if(oldRows.size()!=before.size())blockers.add("SOURCE_PATH_INVALID");
        var active=source.rows().stream().filter(r->"ACTIVE".equals(r.status())).toList();
        if(active.size()!=1)blockers.add("SOURCE_ACTIVE_INVALID");
        String activeKey=active.size()==1?source.compiled().stageKeys().get(active.getFirst().stepOrder()):null;
        if(activeKey!=null&&!after.containsKey(activeKey))blockers.add("ACTIVE_REMOVED: "+activeKey);
        var completed=oldRows.entrySet().stream().filter(e->"COMPLETED".equals(e.getValue().status())).map(Map.Entry::getKey).toList();
        var targetKeys=new ArrayList<>(after.keySet());
        if(targetKeys.size()<=completed.size()||!targetKeys.subList(0,Math.min(completed.size(),targetKeys.size())).equals(completed)
                ||(activeKey!=null&&targetKeys.indexOf(activeKey)!=completed.size()))blockers.add("COMPLETED_PREFIX: migration would rewind or skip work");
        for(String key:completed)if(!after.containsKey(key)||!meaning(before.get(key)).equals(meaning(after.get(key))))blockers.add("COMPLETED_CHANGED: "+key);
        if(!external(before).equals(external(after)))blockers.add("EXTERNAL_CAPABILITY_CHANGED");
        for(String key:source.callbackStageKeys())if(!after.containsKey(key)||!before.containsKey(key)||!meaning(before.get(key)).equals(meaning(after.get(key))))blockers.add("CALLBACK_ORPHAN: "+key);
        for(var entry:after.entrySet()){
            String key=entry.getKey();var next=entry.getValue();var old=before.get(key);var row=oldRows.get(key);int position=next.spec().order();
            if(old==null||row==null){
                changes.add(new Change(key,"ADDED",null,position,next.spec().title()));
                mapped.add(new MappedStage(key,null,new StepRow(position,"LOCKED",null,null,null,null,null,null,Map.of(),null,null,0),false,false,requirements(next,Map.of())));continue;
            }
            if(row.stepOrder()!=position)changes.add(new Change(key,"REORDERED",row.stepOrder(),position,next.spec().title()));
            boolean same=meaning(old).equals(meaning(next));
            if(!same)changes.add(new Change(key,"EDITED",row.stepOrder(),position,next.spec().title()));
            Map<String,Object> data=mapData(old,next,row.data(),blockers);
            boolean signed=row.data().containsKey(StepDataRules.SIGN_OFF_KEY);
            boolean configured=old.spec().signOff()!=null&&old.spec().signOff().approverRole()!=null;
            boolean sameContent=approvalContent(old,row.data()).equals(approvalContent(next,data));
            boolean retain=signed&&same&&sameContent&&(!configured||source.validApprovalKeys().contains(key));
            if(signed&&!retain){
                if("COMPLETED".equals(row.status()))blockers.add("COMPLETED_APPROVAL_UNVERIFIED: "+key);
                data=StepDataRules.clearSignOff(next.spec(),data);changes.add(new Change(key,"APPROVAL_INVALIDATED",row.stepOrder(),position,next.spec().title()));
            }else if(retain){data.put(StepDataRules.SIGN_OFF_KEY,row.data().get(StepDataRules.SIGN_OFF_KEY));}
            if(!same||!sameContent)data.remove(StepDataRules.REVIEW_REQUEST_KEY);
            else if(row.data().containsKey(StepDataRules.REVIEW_REQUEST_KEY))data.put(StepDataRules.REVIEW_REQUEST_KEY,row.data().get(StepDataRules.REVIEW_REQUEST_KEY));
            var result=new StepRow(position,row.status(),row.assigneeUserId(),row.assignedAt(),row.startedAt(),row.dueAt(),row.completedAt(),row.completedBy(),Collections.unmodifiableMap(data),row.dataSavedAt(),row.dataSavedBy(),row.version());
            mapped.add(new MappedStage(key,row.stepOrder(),result,retain,signed&&!retain,requirements(next,data)));
        }
        before.forEach((key,old)->{if(!after.containsKey(key))changes.add(new Change(key,"REMOVED",old.spec().order(),null,old.spec().title()));});
        if(!Objects.equals(CompletionDate.resolve(data(source.rows()),null),CompletionDate.resolve(data(mapped.stream().map(MappedStage::row).toList()),null)))blockers.add("COMPLETION_DATE_CHANGED");
        return new Plan(source.revisionId(),targetRevisionId,activeKey,mapped,changes,new ArrayList<>(blockers));
    }
    private static Map<Integer,Map<String,Object>> data(List<StepRow> rows){var result=new TreeMap<Integer,Map<String,Object>>();rows.forEach(r->result.put(r.stepOrder(),r.data()));return result;}
    private static LinkedHashMap<String,Stage> stages(Compiled compiled,Scope scope){
        var result=new LinkedHashMap<String,Stage>();
        var path=new HashSet<Integer>();compiled.template().pathFor(!Boolean.FALSE.equals(scope.customised())).forEach(s->path.add(s.order()));
        for(int i=0;i<compiled.document().stages().size();i++){
            var s=compiled.document().stages().get(i);if(path.contains(s.spec().order()))result.put(s.key(),new Stage(s.key(),compiled.template().steps().get(i),s.fieldOrder(),s.checklistOrder(),s.checklistItemKeys(),s.requiredFields(),s.approval()));
        }return result;
    }
    /** Conservative meaning comparison, while gate AND order and checklist display positions have no authority. */
    public static String meaning(Stage stage){
        var spec=stage.spec();var values=new LinkedHashMap<String,Object>();
        values.put("code",spec.code());values.put("title",spec.title());values.put("description",spec.description());values.put("phase",spec.phase());
        values.put("fields",spec.fields());values.put("blocks",spec.blocks().stream().map(block->semanticBlock(stage,block)).toList());values.put("tabs",spec.tabs());values.put("approval",spec.signOff());values.put("authority",spec.superadminCompletes());
        var lists=new TreeMap<String,Object>();
        spec.checklists().forEach((name,list)->{var items=new TreeMap<String,String>();var keys=stage.checklistItemKeys().get(name);for(int i=0;i<keys.size();i++)items.put(keys.get(i),list.items().get(i));
            var value=new LinkedHashMap<String,Object>();value.put("items",items);value.put("signOffItem",list.signOffItem()==null?null:keys.get(list.signOffItem()));lists.put(name,value);});
        values.put("checklists",lists);values.put("gates",spec.gates().stream().map(g->gate(stage,g)).map(WorkflowConfigurationCompiler::fingerprint).sorted().toList());
        return WorkflowConfigurationCompiler.fingerprint(values);
    }
    private static Object gate(Stage stage,GateSpec g){
        var result=new LinkedHashMap<String,Object>();result.put("type",g.type());result.put("field",g.field());
        result.put("fields",g.fields()==null?null:g.type()==GateType.FIELDS_PRESENT?g.fields().stream().sorted().toList():g.fields());
        result.put("values",g.values()==null?null:g.values().stream().sorted().toList());result.put("categories",g.categories()==null?null:g.categories().stream().sorted().toList());result.put("checklist",g.checklist());
        if(g.type()==GateType.ALL_CHECKED)result.put("except",g.except()==null?List.of():g.except().stream().map(i->stage.checklistItemKeys().get(g.checklist()).get(i)).sorted().toList());
        return result;
    }
    private static Object semanticBlock(Stage stage,BlockSpec block){
        if(block.type()!=BlockType.CHECKLIST||block.fields()==null)return block;
        var bindings=new TreeMap<String,String>();var ids=stage.checklistItemKeys().get(block.checklist());
        for(int index=0;index<block.fields().size();index++)bindings.put(ids.get(index),block.fields().get(index));
        return List.of(new BlockSpec(block.type(),block.title(),null,block.checklist(),block.save(),block.categories(),block.suggestedByItem()),bindings);
    }
    private static Map<String,List<String>> external(Map<String,Stage> stages){
        var result=new TreeMap<String,List<String>>();stages.forEach((key,stage)->{
            var facts=new ArrayList<String>();stage.spec().gates().stream().filter(g->EXTERNAL.contains(g.type())).forEach(g->facts.add("gate:"+WorkflowConfigurationCompiler.fingerprint(g)));
            stage.spec().blocks().stream().filter(b->CAPABILITIES.contains(b.type())).forEach(b->facts.add("block:"+WorkflowConfigurationCompiler.fingerprint(b)));
            if(!facts.isEmpty()){Collections.sort(facts);result.put(key,List.copyOf(facts));}
        });return result;
    }
    private static LinkedHashMap<String,Object> mapData(Stage old,Stage next,Map<String,Object> saved,Set<String> blockers){
        var result=new LinkedHashMap<String,Object>();
        var oldComments=WorkflowChecklistBindings.comments(old);var nextComments=WorkflowChecklistBindings.comments(next);
        saved.forEach((key,value)->{
            if(old.spec().fields().containsKey(key)&&next.spec().fields().containsKey(key)){
                if(nextComments.containsKey(key)&&!Objects.equals(oldComments.get(key),nextComments.get(key))&&value!=null&&!value.toString().isBlank())
                    blockers.add("SAVED_CHECKLIST_COMMENT_INCOMPATIBLE: "+old.key()+"/"+key);
                else if(old.spec().fields().get(key).kind()!=next.spec().fields().get(key).kind())blockers.add("SAVED_FIELD_INCOMPATIBLE: "+old.key()+"/"+key);
                else if(old.spec().fields().get(key).kind()==FieldKind.CHOICE
                        &&!Objects.equals(choiceLabel(old.spec().fields().get(key),value),choiceLabel(next.spec().fields().get(key),value)))
                    blockers.add("SAVED_CHOICE_MEANING_CHANGED: "+old.key()+"/"+key);
                else try{StepDataRules.validate(next.spec(),Map.of(key,value));result.put(key,value);}catch(RuntimeException invalid){blockers.add("SAVED_FIELD_INCOMPATIBLE: "+old.key()+"/"+key);}
            }
        });
        old.spec().checklists().forEach((name,list)->{
            var replacement=next.spec().checklists().get(name);if(replacement==null||!saved.containsKey(name))return;
            var ticks=new TreeSet<Integer>();var originalKeys=old.checklistItemKeys().get(name);var nextKeys=next.checklistItemKeys().get(name);
            if(saved.get(name) instanceof List<?> checked)for(var raw:checked){
                if(!(raw instanceof Number n)||n.doubleValue()!=n.intValue()||n.intValue()<0||n.intValue()>=originalKeys.size()){blockers.add("CHECKLIST_DATA_INVALID: "+old.key()+"/"+name);continue;}
                int was=n.intValue(),now=nextKeys.indexOf(originalKeys.get(was));
                if(now>=0&&list.items().get(was).equals(replacement.items().get(now)))ticks.add(now);
            }else blockers.add("CHECKLIST_DATA_INVALID: "+old.key()+"/"+name);
            result.put(name,List.copyOf(ticks));
        });return result;
    }
    private static String choiceLabel(FieldSpec field,Object value){
        return field.choices()==null?null:field.choices().stream().filter(choice->Objects.equals(choice.getFirst(),value)).map(choice->choice.get(1)).findFirst().orElse(null);
    }
    /** Checklist indices can move without changing approved content; dropped legacy values cannot. */
    private static String approvalContent(Stage stage,Map<String,Object> data){
        var visible=new TreeMap<String,Object>(data);visible.remove(StepDataRules.SIGN_OFF_KEY);visible.remove(StepDataRules.REVIEW_REQUEST_KEY);
        stage.checklistItemKeys().forEach((name,keys)->{
            if(visible.get(name) instanceof List<?> ticks){
                var stable=new ArrayList<String>();
                for(var tick:ticks){
                    if(tick instanceof Number index&&index.doubleValue()==index.intValue()&&index.intValue()>=0&&index.intValue()<keys.size())stable.add(keys.get(index.intValue()));
                    else stable.add("INVALID:"+tick);
                }
                Collections.sort(stable);visible.put(name,stable);
            }
        });
        return WorkflowConfigurationCompiler.fingerprint(visible);
    }
    private static List<String> requirements(Stage stage,Map<String,Object> data){
        var missing=new ArrayList<String>();
        for(String key:stage.requiredFields())if(!data.containsKey(key)||data.get(key)==null||data.get(key) instanceof String text&&text.isBlank())missing.add(key);
        stage.spec().checklists().forEach((key,list)->{int count=data.get(key) instanceof List<?> checked?checked.size():0;if(count<list.size())missing.add(key);});
        if(stage.spec().hasSignOff()&&!data.containsKey(StepDataRules.SIGN_OFF_KEY))missing.add("SIGNED_OFF");return missing;
    }
}
