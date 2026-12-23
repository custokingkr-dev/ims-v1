package com.custoking.ims.operationsservice.application.orderworkflow.timing;

import com.custoking.ims.operationsservice.application.orderworkflow.template.WorkflowTemplates;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** A category's timing identity; a missing category is the existing shared-definition compatibility scope. */
public record WorkflowTimingScope(String definitionId,String categoryCode,Boolean customised) {
    public WorkflowTimingScope {
        definitionId=definitionId==null?"":definitionId.strip();
        if(!WorkflowTemplates.DEFINITION_IDS.contains(definitionId))throw bad("Unknown workflow template");
        if(categoryCode!=null){categoryCode=categoryCode.strip();if(!categoryCode.matches("[A-Z][A-Z0-9_]{1,59}"))throw bad("A catalogue category code is required");}
        if(categoryCode==null&&customised!=null)throw bad("Choose a category before its notebook variant");
        if(categoryCode!=null&&WorkflowTemplates.NOTEBOOK.equals(definitionId)&&customised==null)throw bad("Choose customised or non-customised notebooks");
        if(!WorkflowTemplates.NOTEBOOK.equals(definitionId)&&customised!=null)throw bad("Only notebook workflows have a customisation variant");
    }
    public static WorkflowTimingScope of(String definition,String category,Boolean customised){return new WorkflowTimingScope(definition,category,customised);}
    public static WorkflowTimingScope forOrder(String definition,String category,boolean customised){
        if(category==null||category.isBlank())return of(definition,null,null);
        return of(definition,category,WorkflowTemplates.NOTEBOOK.equals(definition)?customised:null);
    }
    public boolean scoped(){return categoryCode!=null;}
    public String variant(){return customised==null?"STANDARD":customised?"CUSTOMISED":"NON_CUSTOMISED";}
    public String lockKey(){return definitionId+"|"+categoryCode+"|"+variant();}
    private static ResponseStatusException bad(String message){return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
}
