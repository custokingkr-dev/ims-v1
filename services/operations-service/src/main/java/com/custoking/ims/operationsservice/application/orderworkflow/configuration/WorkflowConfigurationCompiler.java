package com.custoking.ims.operationsservice.application.orderworkflow.configuration;

import com.custoking.ims.operationsservice.application.orderworkflow.template.*;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.Role;
import tools.jackson.databind.json.JsonMapper;
import java.security.MessageDigest;
import java.util.*;
import static com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;

/** Compiles data only. The closed loader validates references; immutable policy prevents weaker domain controls. */
public final class WorkflowConfigurationCompiler {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> RESERVED = Set.of("signOff","reviewRequest","orderPdfLink","approval","approvalAudit");
    private static final Set<BlockType> ORDINARY_BLOCKS = Set.of(BlockType.FIELDS,BlockType.CHECKLIST,BlockType.SIGN_OFF);
    private static final String QUOTATION_KEY = "sys:" + WorkflowConfigurationPolicy.QUOTATION_STAGE;
    private final WorkflowConfigurationPolicy policy = new WorkflowConfigurationPolicy();

    public Document seed(Scope scope) {
        var template = policy.builtin(scope,false);
        return new Document(template.title(),template.introMessage(),policy.seedSteps(scope).stream().map(this::seedStage).toList());
    }
    public Document seed(Scope scope,Protection protection) {
        var full=seed(scope);
        if(protection==Protection.FULL)return full;
        if(!policy.minimumAllowed(scope))throw bad("This category requires its full domain controls");
        return new Document(full.name(),full.introMessage(),full.stages().stream().filter(s -> Set.of("ORDER_DETAILS","DELIVERY_INVOICING").contains(s.spec().code())).toList());
    }
    private Stage seedStage(StepSpec spec) {
        var items = new LinkedHashMap<String,List<String>>();
        spec.checklists().forEach((key,list) -> items.put(key,java.util.stream.IntStream.range(0,list.items().size())
                .mapToObj(i -> "sys:" + spec.code() + ":" + key + ":" + i).toList()));
        var required = spec.gates().stream().filter(g -> g.type() == GateType.FIELDS_PRESENT)
                .flatMap(g -> g.fields().stream()).distinct().toList();
        return new Stage("sys:" + spec.code(),spec,new ArrayList<>(spec.fields().keySet()),
                new ArrayList<>(spec.checklists().keySet()),items,required,null);
    }
    /** Historical full templates preserve sparse notebook positions; configured drafts compile contiguous positions. */
    public Compiled bootstrap(Scope scope,boolean legacy){
        var template=policy.builtin(scope,legacy);var stages=template.steps().stream().map(this::seedStage).toList();
        var keys=new LinkedHashMap<Integer,String>();var hashes=new LinkedHashMap<String,String>();
        stages.forEach(s->{keys.put(s.spec().order(),s.key());hashes.put(s.key(),ruleHash(s));});
        return new Compiled(new Document(template.title(),template.introMessage(),stages),template,keys,hashes);
    }
    public Stage newStage(String title, Phase phase) {
        String id = UUID.randomUUID().toString();
        return new Stage(id,new StepSpec(1,"USER_" + id.replace("-","").toUpperCase(Locale.ROOT),title,
                "Complete this stage.",phase,null,false,"ClipboardList",List.of(Tab.WORK,Tab.CHECKLIST,Tab.ACTIVITY),
                List.of(),Map.of(),Map.of(),List.of(),null,false),List.of(),List.of(),Map.of(),List.of(),null);
    }
    public Compiled compile(Scope scope, Document input) {
        return compile(scope,input,Protection.FULL);
    }
    public Compiled compile(Scope scope, Document input, Protection protection) {
        if (input == null || input.stages().isEmpty() || input.stages().size() > 30) throw bad("A workflow needs 1 to 30 stages");
        if (JSON.writeValueAsBytes(input).length > 512 * 1024) throw bad("Draft exceeds 512 KiB");
        if (input.name() == null || input.name().isBlank() || input.name().length() > 200) throw bad("Workflow name must have 1 to 200 characters");
        if(input.introMessage()==null || input.introMessage().length()>1000)throw bad("Introduction must have at most 1000 characters");
        // Seed steps carry the quotation stage in its eligible scopes, so there its card and gate are protected controls.
        var originals = new LinkedHashMap<String,Stage>();
        for (var s : policy.seedSteps(scope)) originals.put("sys:" + s.code(),seedStage(s));
        var keys = new HashSet<String>(); var codes = new HashSet<String>(); var identities = new HashSet<String>();
        var result = new ArrayList<Stage>();
        for (Stage stage : input.stages()) {
            if (stage.key() == null || !keys.add(stage.key()) || stage.spec() == null) throw bad("Missing or duplicate stage identity");
            var old = originals.get(stage.key()); var spec = stage.spec();
            // Seeds hold the quotation stage only where the category is priced by quotation; say so instead of "unknown".
            if (!WorkflowConfigurationPolicy.quotationStageAllowed(scope) && (QUOTATION_KEY.equals(stage.key())
                    || WorkflowConfigurationPolicy.QUOTATION_STAGE.equals(spec.code()))) throw bad("Quotation & Billing is not available for this category");
            if (!codes.add(spec.code())) throw bad("Duplicate stage code");
            if (old == null) {
                try { if(!UUID.fromString(stage.key()).toString().equalsIgnoreCase(stage.key()))throw new IllegalArgumentException(); }
                catch (IllegalArgumentException e) { throw bad("Unknown or noncanonical stage identity"); }
                if (!spec.code().equals("USER_" + stage.key().replace("-","").toUpperCase(Locale.ROOT))) throw bad("Custom stage code must match its identity");
                if (spec.superadminCompletes() || spec.customisedOnly() || !approvalMatches(stage)
                        || spec.blocks().stream().anyMatch(b -> !ORDINARY_BLOCKS.contains(b.type()))
                        || spec.gates().stream().anyMatch(g -> !Set.of(GateType.FIELDS_PRESENT,GateType.ALL_CHECKED,GateType.SIGNED_OFF).contains(g.type())))
                    throw bad("Custom stages cannot impersonate system controls");
            } else checkProtected(scope,old,stage);
            checkIdentities(stage,identities,old);
            var comments=WorkflowChecklistBindings.comments(stage);
            if(old!=null){
                var before=WorkflowChecklistBindings.comments(old);
                comments.forEach((field,binding)->{
                    if(old.spec().fields().containsKey(field)&&(before.get(field)==null||!before.get(field).itemKey().equals(binding.itemKey())))
                        throw bad("A system comment field must stay with its original checklist item");
                });
            }
            validateRaw(scope,stage.spec());
            var compiled = compileStage(stage,result.size()+1);
            result.add(new Stage(stage.key(),compiled,stage.fieldOrder(),stage.checklistOrder(),stage.checklistItemKeys(),stage.requiredFields(),stage.approval()));
        }
        policy.checkSequence(scope,result,protection);
        var template = new WorkflowTemplate(scope.definitionId(),input.name(),input.introMessage(),result.stream().map(Stage::spec).toList());
        try { template = WorkflowTemplateLoader.parse(runtimeJson(template),"configured-workflow"); }
        catch (InvalidTemplateException invalid) { throw bad(String.join("; ",invalid.problems())); }
        var positions = new LinkedHashMap<Integer,String>(); var hashes = new LinkedHashMap<String,String>();
        for (int i=0; i<result.size(); i++) {
            var stage = result.get(i); var normalized = template.steps().get(i);
            stage = new Stage(stage.key(),normalized,stage.fieldOrder(),stage.checklistOrder(),stage.checklistItemKeys(),stage.requiredFields(),stage.approval());
            result.set(i,stage);positions.put(i+1,stage.key());hashes.put(stage.key(),ruleHash(stage));
        }
        return new Compiled(new Document(input.name(),input.introMessage(),result),template,positions,hashes);
    }
    private void checkIdentities(Stage stage,Set<String> identities,Stage original) {
        var spec = stage.spec();
        if(spec.title().length()>200 || spec.description()==null || spec.description().length()>2000)throw bad("Stage name/description exceeds 200/2000 characters");
        for(var field:spec.fields().values())if(field.label().length()>200 || (field.placeholder()!=null && field.placeholder().length()>1000))throw bad("Field label/placeholder exceeds 200/1000 characters");
        if (spec.fields().size() > 50) throw bad("A stage permits at most 50 fields");
        exactOrder(stage.fieldOrder(),spec.fields().keySet(),"field");
        exactOrder(stage.checklistOrder(),spec.checklists().keySet(),"checklist");
        if (!stage.checklistItemKeys().keySet().equals(spec.checklists().keySet())) throw bad("Checklist identities are missing");
        if (stage.requiredFields().size() != new HashSet<>(stage.requiredFields()).size()
                || !spec.fields().keySet().containsAll(stage.requiredFields())) throw bad("Required fields must exist once");
        for (String key : spec.fields().keySet()) if (RESERVED.contains(key)) throw bad("Reserved field: " + key);
        for(String key:spec.fields().keySet())if(policy.reservedFieldKeys().contains(key)&&(original==null||!original.spec().fields().containsKey(key)))throw bad("System field cannot be added to another stage: "+key);
        int count = 0;
        for (var entry : spec.checklists().entrySet()) {
            if (RESERVED.contains(entry.getKey())) throw bad("Reserved checklist key");
            var list = entry.getValue(); var ids = stage.checklistItemKeys().get(entry.getKey());
            if(list.items().stream().anyMatch(item->item.length()>1000))throw bad("Checklist text exceeds 1000 characters");
            count += list.items().size();
            if (ids.size() != list.items().size()) throw bad("Every checklist item needs its stable identity");
            for (String id : ids) if (id == null || !id.matches("[A-Za-z0-9][A-Za-z0-9:_-]{0,149}") || !identities.add(id))
                throw bad("Missing or duplicate checklist item identity");
        }
        if (count > 100) throw bad("A stage permits at most 100 checklist items");
        if (spec.blocks().stream().anyMatch(b -> b.type() == BlockType.ORDER_PDF_LINK || b.type() == BlockType.ORDER_FOLDER))
            throw bad("School order PDF links are retired");
    }
    private static void exactOrder(List<String> order, Set<String> keys, String label) {
        if (order.size() != keys.size() || !new HashSet<>(order).equals(keys)) throw bad("Every " + label + " must appear once in display order");
    }
    private static void validateRaw(Scope scope,StepSpec s){
        var single=new StepSpec(1,s.code(),s.title(),s.description(),s.phase(),s.defaultSla(),false,s.icon(),s.tabs(),s.blocks(),s.fields(),s.checklists(),s.gates(),s.signOff(),s.superadminCompletes());
        try{WorkflowTemplateLoader.parse(runtimeJson(new WorkflowTemplate(scope.definitionId(),"Draft validation","{Name}",List.of(single))),"draft-stage");}
        catch(InvalidTemplateException invalid){throw bad(String.join("; ",invalid.problems()));}
    }
    private void checkProtected(Scope scope,Stage original, Stage changed) {
        var old = original.spec(); var next = changed.spec();
        // Manual cards/rules are derived from typed fields and checklists. Domain capabilities must stay
        // on their original stage exactly once, including when a minimum profile omits the design chain.
        var oldCards=old.blocks().stream().filter(block->block.type()!=BlockType.FIELDS&&block.type()!=BlockType.CHECKLIST).toList();
        var newCards=next.blocks().stream().filter(block->block.type()!=BlockType.FIELDS&&block.type()!=BlockType.CHECKLIST
                &&!(block.type()==BlockType.SIGN_OFF&&!old.hasSignOff()&&changed.approval()!=null)).toList();
        if(!controlsEqual(oldCards,newCards))throw bad("System cards cannot be added, duplicated or moved");
        var oldRules=old.gates().stream().filter(gate->gate.type()!=GateType.FIELDS_PRESENT&&gate.type()!=GateType.ALL_CHECKED).toList();
        var newRules=next.gates().stream().filter(gate->gate.type()!=GateType.FIELDS_PRESENT&&gate.type()!=GateType.ALL_CHECKED
                &&!(gate.type()==GateType.SIGNED_OFF&&!old.hasSignOff()&&changed.approval()!=null)).toList();
        if(!controlsEqual(oldRules,newRules))throw bad("System gates cannot be added, duplicated or moved");
        if(next.blocks().stream().filter(block->block.type()==BlockType.SIGN_OFF).count()>1)throw bad("A stage has one approval card");
        if (!old.code().equals(next.code()) || (policy.required(scope).contains(old.code()) && old.phase() != next.phase()) || old.superadminCompletes() != next.superadminCompletes())
            throw bad("System stage identity, phase and authority are protected");
        if (old.hasSignOff() || old.hasGate(GateType.HEAD_APPROVED)) {
            if (changed.approval() != null || !Objects.equals(old.signOff(),next.signOff())) throw bad("System approval authority is protected");
        } else if (!approvalMatches(changed)) throw bad("Configured approval does not match its declared rule");
        if (!changed.requiredFields().containsAll(original.requiredFields())) throw bad("Required system evidence is protected");
        for (var field : old.fields().entrySet()) {
            var nextField = next.fields().get(field.getKey()); var before = field.getValue();
            if (nextField == null || before.kind() != nextField.kind() || !Objects.equals(before.min(),nextField.min())
                    || !Objects.equals(before.max(),nextField.max()) || before.legacy() != nextField.legacy()
                    || !before.choiceValues().equals(nextField.choiceValues())) throw bad("System field is protected: " + field.getKey());
        }
        for (var block : old.blocks()) {
            if (block.type() != BlockType.FIELDS && block.type() != BlockType.CHECKLIST && !next.blocks().contains(block))
                throw bad("System card is protected: " + block.type());
        }
        for (var gate : old.gates()) {
            if (gate.type() != GateType.FIELDS_PRESENT && gate.type() != GateType.ALL_CHECKED && !next.gates().contains(gate))
                throw bad("System gate is protected: " + gate.type());
        }
        // The server-owned checked item follows its stable identity when manual items move around it.
        old.checklists().forEach((key,list) -> {
            if (list.signOffItem() != null) {
                var replacement = next.checklists().get(key); var ids = changed.checklistItemKeys().get(key);
                if (replacement == null || replacement.signOffItem() == null || ids == null
                        || replacement.signOffItem() < 0 || replacement.signOffItem() >= ids.size()
                        || !original.checklistItemKeys().get(key).get(list.signOffItem()).equals(ids.get(replacement.signOffItem())))
                    throw bad("Server-owned sign-off item is protected");
            }
        });
    }
    private static boolean controlsEqual(List<?> before,List<?> after){
        return before.stream().map(WorkflowConfigurationCompiler::fingerprint).sorted().toList()
                .equals(after.stream().map(WorkflowConfigurationCompiler::fingerprint).sorted().toList());
    }
    private StepSpec compileStage(Stage stage, int order) {
        var s = stage.spec(); var fields = new LinkedHashMap<String,FieldSpec>(); var checks = new LinkedHashMap<String,ChecklistSpec>();
        stage.fieldOrder().forEach(k -> fields.put(k,s.fields().get(k)));
        stage.checklistOrder().forEach(k -> checks.put(k,s.checklists().get(k)));
        var gates = new ArrayList<GateSpec>(); var blocks = new ArrayList<>(s.blocks());
        // Derived manual rules cannot be disabled by editing raw gate metadata.
        for (var gate : s.gates()) if (gate.type() != GateType.FIELDS_PRESENT && gate.type() != GateType.ALL_CHECKED
                && !(stage.approval() != null && gate.type() == GateType.SIGNED_OFF)) gates.add(gate);
        if (!stage.requiredFields().isEmpty()) gates.add(GateSpec.fieldsPresent(stage.requiredFields()));
        checks.forEach((key,list) -> gates.add(GateSpec.allChecked(key,list.signOffItem() == null ? null : List.of(list.signOffItem()))));
        var covered = new HashSet<String>();
        blocks.forEach(b -> { if (b.fields() != null) covered.addAll(b.fields()); });
        var additional = stage.fieldOrder().stream().filter(k -> !covered.contains(k) && !fields.get(k).legacy()).toList();
        if (!additional.isEmpty()) blocks.add(new BlockSpec(BlockType.FIELDS,"Details",additional,null,"Save details",null,null));
        for (String key : stage.checklistOrder()) if (blocks.stream().noneMatch(b -> key.equals(b.checklist())))
            blocks.add(new BlockSpec(BlockType.CHECKLIST,"Checklist",null,key,null,null,null));
        SignOffSpec signOff = s.signOff();
        if (stage.approval() != null) {
            var a = stage.approval();
            try { signOff = approvalSpec(a); }
            catch (IllegalArgumentException invalid) { throw bad(invalid.getMessage()); }
            if (gates.stream().noneMatch(g -> g.type() == GateType.SIGNED_OFF)) gates.add(GateSpec.of(GateType.SIGNED_OFF));
            if (blocks.stream().noneMatch(b -> b.type() == BlockType.SIGN_OFF)) blocks.add(BlockSpec.of(BlockType.SIGN_OFF));
        }
        return new StepSpec(order,s.code(),s.title(),s.description(),s.phase(),s.defaultSla(),false,s.icon(),s.tabs(),blocks,fields,checks,gates,signOff,s.superadminCompletes());
    }
    private static SignOffSpec approvalSpec(ApprovalRule a) {
        if(a.approverRole()==null || !Set.of("ASSIGNED_OPERATOR","OPERATOR_SUPERADMIN","SUPERADMIN").contains(a.approverRole()))throw new IllegalArgumentException("Unknown approverRole");
        return new SignOffSpec("Approve stage","ASSIGNED_OPERATOR".equals(a.approverRole()) ? Role.OPERATOR : Role.SUPERADMIN,
                "Stage approval is required",a.approverRole(),a.commentRequired());
    }
    private static boolean approvalMatches(Stage stage) {
        if (stage.spec().signOff() == null) return true;
        if (stage.approval() == null) return false;
        try { return stage.spec().signOff().equals(approvalSpec(stage.approval())); }
        catch (IllegalArgumentException invalid) { throw bad(invalid.getMessage()); }
    }
    /** Null record members must be omitted for the loader's closed gate/card schemas. */
    public static String runtimeJson(WorkflowTemplate template) { return JSON.writeValueAsString(prune(JSON.convertValue(template,Object.class),false)); }
    public static String contentHash(Compiled compiled) {
        return fingerprint(compiled);
    }
    public static String fingerprint(Object value){
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(prune(JSON.convertValue(value,Object.class),true)))); }
        catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    public static String ruleHash(Stage stage) {
        var rule = new LinkedHashMap<String,Object>();
        var s = stage.spec();
        rule.put("code",s.code());rule.put("title",s.title());rule.put("phase",s.phase());rule.put("fields",s.fields());
        rule.put("checklists",s.checklists());rule.put("items",stage.checklistItemKeys());rule.put("gates",s.gates());
        rule.put("blocks",s.blocks());rule.put("approval",s.signOff());rule.put("authority",s.superadminCompletes());
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(prune(JSON.convertValue(rule,Object.class),true)))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    private static Object prune(Object value, boolean canonical) {
        if (value instanceof Map<?,?> map) {
            Map<String,Object> clean = canonical ? new TreeMap<>() : new LinkedHashMap<>();
            map.forEach((k,v) -> { if (v != null) clean.put(k.toString(),prune(v,canonical)); });return clean;
        }
        if (value instanceof List<?> list) return list.stream().map(v -> prune(v,canonical)).toList();
        return value;
    }
}
