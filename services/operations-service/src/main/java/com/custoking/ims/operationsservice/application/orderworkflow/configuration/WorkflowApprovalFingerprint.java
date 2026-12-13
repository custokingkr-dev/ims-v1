package com.custoking.ims.operationsservice.application.orderworkflow.configuration;

import com.custoking.ims.operationsservice.application.orderworkflow.rules.StepDataRules;
import com.custoking.ims.operationsservice.persistence.OrderWorkflowRepository.TrackerRow;
import java.util.*;

/** Exact owner-local approval context shared by runtime and reviewed migration. */
public final class WorkflowApprovalFingerprint {
    private WorkflowApprovalFingerprint() { }
    public static Map<String,Object> facts(TrackerRow t,UUID revision,String key,String rule,Map<String,Object> data,String cdr,List<Long> assets,boolean hasAssets){
        var facts=new LinkedHashMap<String,Object>();facts.put("instanceId",t.instanceId());facts.put("schoolId",t.schoolId());facts.put("revisionId",revision);facts.put("stageKey",key);facts.put("ruleHash",rule);
        facts.put("data",StepDataRules.visible(data));facts.put("vendors",t.vendorSelections());facts.put("designerId",t.designerId());facts.put("designState",t.designState());facts.put("approvedCdrLink",t.approvedCdrLink());facts.put("currentCdrLink",cdr);facts.put("orderedCount",t.orderedCount());
        if(hasAssets)facts.put("assetIds",assets);return facts;
    }
}
