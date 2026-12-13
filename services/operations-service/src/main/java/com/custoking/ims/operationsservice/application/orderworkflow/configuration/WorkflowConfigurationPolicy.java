package com.custoking.ims.operationsservice.application.orderworkflow.configuration;

import com.custoking.ims.operationsservice.application.orderworkflow.template.*;
import java.io.IOException;
import java.util.*;
import static com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;

/** Versioned policy input, deliberately separate from mutable shipped templates. */
public final class WorkflowConfigurationPolicy {
    public static final String BOOTSTRAP = "bootstrap-v1";
    private static final Set<String> CATEGORY_VARIANTS = Set.of("BELTS","TIES","FLUTE_BOARDS","STANDEES");
    private static final List<String> NOTEBOOK_REQUIRED = List.of("ORDER_DETAILS","DESIGNING_ACTIVITY","CDR_CONVERSION",
            "HEAD_APPROVAL","PRODUCTION_PLANNING","PRE_PRINT_QUALITY_GATE","VALIDATION_COUNT","DELIVERY_INVOICING");
    private static final List<String> PLAIN_REQUIRED = List.of("ORDER_DETAILS","PRODUCTION_PLANNING","VALIDATION_COUNT","DELIVERY_INVOICING");
    private static final List<String> ITEM_REQUIRED = List.of("ORDER_DETAILS","DESIGNING_ACTIVITY","CDR_CONVERSION",
            "HEAD_APPROVAL","PRODUCTION_PLANNING","FINAL_APPROVAL","DELIVERY_INVOICING");
    private final Map<String,WorkflowTemplate> snapshots = new HashMap<>();

    public synchronized WorkflowTemplate builtin(Scope scope, boolean legacyNotebookPath) {
        String name = scope.definitionId();
        if (WorkflowTemplates.NOTEBOOK.equals(name)) name = Boolean.TRUE.equals(scope.customised()) ? "notebook-customised"
                : legacyNotebookPath ? "notebook-plain-legacy" : "notebook-plain";
        else if (WorkflowTemplates.GENERAL_ITEM.equals(name) && CATEGORY_VARIANTS.contains(scope.categoryCode())) name = scope.categoryCode();
        String resource = "workflow-configuration/" + BOOTSTRAP + "/" + name + ".json";
        return snapshots.computeIfAbsent(resource, path -> {
            try (var input = WorkflowConfigurationPolicy.class.getClassLoader().getResourceAsStream(path)) {
                if (input == null) throw new IllegalStateException("Missing immutable workflow snapshot " + path);
                return WorkflowTemplateLoader.parse(input, BOOTSTRAP);
            } catch (IOException e) { throw new IllegalStateException("Cannot read " + path,e); }
        });
    }
    public List<StepSpec> seedSteps(Scope scope) {
        return builtin(scope,false).pathFor(!Boolean.FALSE.equals(scope.customised()));
    }
    public List<String> required(Scope scope) {
        return WorkflowTemplates.NOTEBOOK.equals(scope.definitionId())
                ? Boolean.TRUE.equals(scope.customised()) ? NOTEBOOK_REQUIRED : PLAIN_REQUIRED : ITEM_REQUIRED;
    }
    public void checkSequence(Scope scope, List<Stage> stages) {
        var codes = stages.stream().map(s -> s.spec().code()).toList();
        int previous = -1;
        for (String required : required(scope)) {
            int position = codes.indexOf(required);
            if (position <= previous) throw bad("Required milestone missing or out of order: " + required);
            previous = position;
        }
        if (!"ORDER_DETAILS".equals(codes.getFirst()) || !"DELIVERY_INVOICING".equals(codes.getLast()))
            throw bad("Intake must be first and delivery must be last");
    }
}
