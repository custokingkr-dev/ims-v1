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
    private Set<String> reservedFields;
    public synchronized Set<String> reservedFieldKeys(){
        if(reservedFields==null){var keys=new HashSet<String>();for(var seed:bootstrapSeeds())builtin(seed.scope(),seed.legacy()).steps().forEach(s->keys.addAll(s.fields().keySet()));reservedFields=Set.copyOf(keys);}return reservedFields;
    }
    public record BootstrapSeed(String key,Scope scope,boolean legacy) {
        public UUID id(){return UUID.nameUUIDFromBytes((BOOTSTRAP+"|"+key).getBytes(java.nio.charset.StandardCharsets.UTF_8));}
    }
    public static List<BootstrapSeed> bootstrapSeeds(){
        var seeds=new ArrayList<BootstrapSeed>();
        seeds.add(new BootstrapSeed("notebook-customised",new Scope(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",true),false));
        seeds.add(new BootstrapSeed("notebook-plain",new Scope(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",false),false));
        seeds.add(new BootstrapSeed("notebook-plain-legacy",new Scope(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",false),true));
        for(String family:WorkflowTemplates.DEFINITION_IDS)if(!family.equals(WorkflowTemplates.NOTEBOOK))seeds.add(new BootstrapSeed(family,new Scope(family,"DEFAULT",null),false));
        for(String category:new TreeSet<>(CATEGORY_VARIANTS))seeds.add(new BootstrapSeed(category,new Scope(WorkflowTemplates.GENERAL_ITEM,category,null),false));
        return List.copyOf(seeds);
    }
    public static BootstrapSeed bootstrapSeed(Scope scope,boolean legacy){
        String category=WorkflowTemplates.GENERAL_ITEM.equals(scope.definitionId()) && CATEGORY_VARIANTS.contains(scope.categoryCode())?scope.categoryCode():"DEFAULT";
        return bootstrapSeeds().stream().filter(s->s.scope().definitionId().equals(scope.definitionId())
                && Objects.equals(s.scope().customised(),scope.customised())
                && (WorkflowTemplates.NOTEBOOK.equals(scope.definitionId())?Boolean.TRUE.equals(scope.customised())||s.legacy()==legacy
                    : s.scope().categoryCode().equals(category)))
                .findFirst().orElseThrow(()->new IllegalStateException("Missing bootstrap policy"));
    }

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
    public boolean minimumAllowed(Scope scope) {
        return WorkflowTemplates.GENERAL_ITEM.equals(scope.definitionId()) && !Set.of("BELTS","TIES","FLUTE_BOARDS","STANDEES","CERTIFICATES","REPORT_CARDS","BROCHURES").contains(scope.categoryCode());
    }
    public List<String> required(Scope scope, Protection protection, List<Stage> stages) {
        if (protection == Protection.FULL) return required(scope);
        if (!minimumAllowed(scope)) throw bad("This category requires its full domain controls");
        boolean design=stages.stream().anyMatch(s -> Set.of("DESIGNING_ACTIVITY","CDR_CONVERSION","HEAD_APPROVAL").contains(s.spec().code()));
        return design ? List.of("ORDER_DETAILS","DESIGNING_ACTIVITY","CDR_CONVERSION","HEAD_APPROVAL","DELIVERY_INVOICING")
                : List.of("ORDER_DETAILS","DELIVERY_INVOICING");
    }
    public void checkSequence(Scope scope, List<Stage> stages) {
        checkSequence(scope,stages,Protection.FULL);
    }
    public void checkSequence(Scope scope, List<Stage> stages, Protection protection) {
        var codes = stages.stream().map(s -> s.spec().code()).toList();
        int previous = -1;
        for (String required : required(scope,protection,stages)) {
            int position = codes.indexOf(required);
            if (position <= previous) throw bad("Required milestone missing or out of order: " + required);
            previous = position;
        }
        if (!"ORDER_DETAILS".equals(codes.getFirst()) || !"DELIVERY_INVOICING".equals(codes.getLast()))
            throw bad("Intake must be first and delivery must be last");
    }
}
