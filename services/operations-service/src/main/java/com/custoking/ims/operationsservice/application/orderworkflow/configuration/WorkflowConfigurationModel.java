package com.custoking.ims.operationsservice.application.orderworkflow.configuration;

import com.custoking.ims.operationsservice.application.orderworkflow.template.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.time.OffsetDateTime;

/** Configuration identities are independent of display positions and compiled database definition IDs. */
public final class WorkflowConfigurationModel {
    private WorkflowConfigurationModel() { }

    public record Scope(String definitionId, String categoryCode, Boolean customised) {
        public Scope {
            if (definitionId == null || !WorkflowTemplates.DEFINITION_IDS.contains(definitionId) || categoryCode == null
                    || !categoryCode.matches("[A-Z][A-Z0-9_]{1,59}")) throw bad("Unknown workflow scope");
            String required = switch (categoryCode) {
                case "NOTEBOOKS" -> WorkflowTemplates.NOTEBOOK;
                case "FLIERS" -> WorkflowTemplates.FLIER;
                case "FLEX" -> WorkflowTemplates.FLEX;
                case "BILL_BOOKS", "BILLBOOKS" -> WorkflowTemplates.BILL_BOOK;
                case "CERTIFICATES","FLUTE_BOARDS","REPORT_CARDS","BROCHURES","BELTS","STANDEES","TIES" -> WorkflowTemplates.GENERAL_ITEM;
                default -> null;
            };
            if (required != null && !required.equals(definitionId)) throw bad("Category requires its domain workflow");
            if (WorkflowTemplates.NOTEBOOK.equals(definitionId) ? customised == null : customised != null)
                throw bad("Notebook scope requires a variant; other workflows use STANDARD");
        }
        public String variant() { return customised == null ? "STANDARD" : customised ? "CUSTOMISED" : "NON_CUSTOMISED"; }
        public String lockKey() { return "workflow-configuration|" + definitionId + "|" + categoryCode + "|" + variant(); }
    }

    public record Document(String name, String introMessage, List<Stage> stages) {
        public Document { stages = stages == null ? List.of() : List.copyOf(stages); }
    }
    public record Stage(String key, StepSpec spec, List<String> fieldOrder, List<String> checklistOrder,
                        Map<String,List<String>> checklistItemKeys, List<String> requiredFields, ApprovalRule approval) {
        public Stage {
            fieldOrder = copy(fieldOrder); checklistOrder = copy(checklistOrder); requiredFields = copy(requiredFields);
            var items = new LinkedHashMap<String,List<String>>();
            if (checklistItemKeys != null) checklistItemKeys.forEach((k,v) -> items.put(k,copy(v)));
            checklistItemKeys = Collections.unmodifiableMap(items);
            if(spec!=null)spec=displayOrder(spec,fieldOrder,checklistOrder);
        }
    }
    public record ApprovalRule(String approverRole, boolean commentRequired) { }
    public record Palette(Scope scope,List<Stage> stages,List<String> requiredStageKeys,List<String> approvalRoles,
                          int maxStages,int maxFields,int maxChecklistItems) { }
    public record StageOrigin(UUID revisionId,String stageKey,Integer step,String title,boolean archived) { }
    public enum Protection { FULL, MINIMUM }
    public record DraftView(UUID id, Scope scope, Protection protection, long draftVersion, Document document,
                            UUID assignedRevisionId, OffsetDateTime updatedAt, long updatedBy) { }
    public record RevisionView(UUID id, UUID workflowId, Scope scope, Protection protection, int revisionNumber,
                               String physicalDefinitionId, Compiled compiled, String contentHash,
                               OffsetDateTime publishedAt, long publishedBy, boolean builtin) { }
    public record RuntimeView(com.custoking.ims.operationsservice.application.orderworkflow.OrderWorkflowView view,
                              WorkflowTemplate template,UUID revisionId,UUID initialRevisionId,
                              Map<Integer,String> stageKeys,boolean configured) { }
    public record TimingRevision(UUID revisionId,String name,int revisionNumber,boolean builtin,boolean retainedNotebookPath,
                                 boolean assigned,long openOrders) { }
    public record TimingStage(String stageKey,int step,String code,String title,
                              com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla defaultSla,
                              boolean overridden,com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla override,
                              com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla effective) { }
    public record TimingProfile(Scope scope,TimingRevision revision,long profileVersion,Long schoolId,
                                WorkflowTemplate template,List<TimingStage> stages){
        public TimingProfile{stages=List.copyOf(stages);}
    }
    public record Compiled(Document document, WorkflowTemplate template, Map<Integer,String> stageKeys,
                           Map<String,String> ruleHashes) {
        public Compiled {
            if(document.stages().size()!=template.steps().size())throw new IllegalArgumentException("Compiled workflow stage mapping is inconsistent");
            var steps=new ArrayList<StepSpec>();
            for(int i=0;i<template.steps().size();i++){
                var stage=document.stages().get(i);steps.add(displayOrder(template.steps().get(i),stage.fieldOrder(),stage.checklistOrder()));
            }
            template=new WorkflowTemplate(template.definitionId(),template.title(),template.introMessage(),steps);
            stageKeys = Collections.unmodifiableMap(new LinkedHashMap<>(stageKeys));
            ruleHashes = Collections.unmodifiableMap(new LinkedHashMap<>(ruleHashes));
        }
    }
    private static StepSpec displayOrder(StepSpec s,List<String> fields,List<String> checklists){
        return new StepSpec(s.order(),s.code(),s.title(),s.description(),s.phase(),s.defaultSla(),s.customisedOnly(),s.icon(),s.tabs(),s.blocks(),
                ordered(s.fields(),fields),ordered(s.checklists(),checklists),s.gates(),s.signOff(),s.superadminCompletes());
    }
    private static <T>Map<String,T> ordered(Map<String,T> values,List<String> order){
        // Preserve malformed input for the compiler's focused 400 response; never silently discard an unknown key.
        if(order.size()!=values.size()||!new HashSet<>(order).equals(values.keySet()))return values;
        var result=new LinkedHashMap<String,T>();order.forEach(k->result.put(k,values.get(k)));return result;
    }
    private static <T> List<T> copy(List<T> values) { return values == null ? List.of() : List.copyOf(values); }
    public static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
}
