package com.custoking.ims.operationsservice.application.orderworkflow.configuration;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.Stage;
import com.custoking.ims.operationsservice.application.orderworkflow.template.BlockType;
import java.util.*;
import static com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.bad;

/** Comment field identity belongs to the stable checklist item, never its displayed position. */
public final class WorkflowChecklistBindings {
    private WorkflowChecklistBindings() { }
    public record Binding(String itemKey,String label) { }
    public static Map<String,Binding> comments(Stage stage){
        var result=new LinkedHashMap<String,Binding>();
        for(var block:stage.spec().blocks()){
            if(block.type()!=BlockType.CHECKLIST||block.fields()==null)continue;
            var list=stage.spec().checklists().get(block.checklist());var ids=stage.checklistItemKeys().get(block.checklist());
            if(list==null||ids==null||block.fields().size()!=ids.size()||list.items().size()!=ids.size())throw bad("Each checklist item needs its own comment field and identity");
            for(int index=0;index<ids.size();index++){
                String field=block.fields().get(index);if(!stage.spec().fields().containsKey(field))throw bad("Checklist comment field does not exist");
                var binding=new Binding(ids.get(index),list.items().get(index));var previous=result.putIfAbsent(field,binding);
                if(previous!=null&&!previous.equals(binding))throw bad("A comment field cannot belong to different checklist items");
            }
        }
        return Collections.unmodifiableMap(result);
    }
}
