package com.custoking.ims.operationsservice.application.orderworkflow.configuration;

import com.custoking.ims.operationsservice.application.orderworkflow.rules.StepDataRules;
import com.custoking.ims.operationsservice.application.orderworkflow.template.*;
import com.custoking.ims.operationsservice.persistence.OrderWorkflowRepository.TrackerRow;
import java.util.*;

/** Exact stage-local approval context shared by runtime and reviewed migration. */
public final class WorkflowApprovalFingerprint {
    private WorkflowApprovalFingerprint() { }
    public static Map<String,Object> facts(TrackerRow t,UUID revision,String key,String rule,Map<String,Object> data,String cdr,List<Long> assets,StepSpec spec){
        var facts=new LinkedHashMap<String,Object>();facts.put("instanceId",t.instanceId());facts.put("schoolId",t.schoolId());facts.put("revisionId",revision.toString());facts.put("stageKey",key);facts.put("ruleHash",rule);
        facts.put("data",StepDataRules.visible(data));facts.put("orderedCount",t.orderedCount());
        if(spec.hasGate(GateType.VENDORS_SELECTED))facts.put("vendors",t.vendorSelections());
        if(spec.hasGate(GateType.DESIGN_FILES_PRESENT)){facts.put("designerId",t.designerId());facts.put("assetIds",assets);}
        if(spec.hasGate(GateType.HEAD_APPROVED)){facts.put("designState",t.designState());facts.put("approvedCdrLink",t.approvedCdrLink());facts.put("currentCdrLink",cdr);}
        return facts;
    }
    /** Completed decisions bind their captured evidence, while still checking the actual saved content and identity. */
    public static Map<String,Object> historical(TrackerRow t,UUID revision,String key,String rule,Map<String,Object> data){
        var captured=ConfiguredApprovalProof.evidence(data);if(captured.isEmpty())return Map.of();
        var expected=new LinkedHashMap<>(captured);expected.put("instanceId",t.instanceId());expected.put("schoolId",t.schoolId());expected.put("revisionId",revision.toString());expected.put("stageKey",key);expected.put("ruleHash",rule);expected.put("data",StepDataRules.visible(data));
        return WorkflowConfigurationCompiler.fingerprint(expected).equals(WorkflowConfigurationCompiler.fingerprint(captured))?expected:Map.of();
    }
    /** Rebinding follows a planner proof of compatible content; external facts remain the ones originally approved. */
    public static Map<String,Object> rebind(Map<String,Object> captured,UUID revision,String key,String rule,Map<String,Object> data){
        var facts=new LinkedHashMap<>(captured);facts.put("revisionId",revision.toString());facts.put("stageKey",key);facts.put("ruleHash",rule);facts.put("data",StepDataRules.visible(data));return facts;
    }
}
