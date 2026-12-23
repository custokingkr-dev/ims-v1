package com.custoking.ims.operationsservice.application.orderworkflow.template;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Category-specific presentation and gates over the shared definition, without changing stage or SLA identity. */
public final class EffectiveWorkflowTemplate {
    private static final Map<String, String> DETAIL_TITLES = Map.of(
            "BELTS", "Belt order details", "TIES", "Tie order details", "FLUTE_BOARDS", "Flute board order details",
            "STANDEES", "Standee order details");

    private EffectiveWorkflowTemplate() { }

    /** Presentation variants use the same persisted order facts as the owner; they confer no write authority. */
    public static WorkflowTemplate resolve(WorkflowTemplate base, String categoryCode, Boolean customised, boolean legacyNotebookPath) {
        return NotebookWorkflowTemplate.resolve(resolve(base, categoryCode), customised, legacyNotebookPath);
    }

    /** The base remains immutable; categories without an explicit policy keep exactly the installed template. */
    public static WorkflowTemplate resolve(WorkflowTemplate base, String categoryCode) {
        String title = categoryCode == null ? null : DETAIL_TITLES.get(categoryCode);
        if (!WorkflowTemplates.GENERAL_ITEM.equals(base.definitionId()) || title == null) return base;
        boolean schoolQc = "BELTS".equals(categoryCode) || "TIES".equals(categoryCode);
        List<StepSpec> steps = base.steps().stream().map(step -> switch (step.code()) {
            case "ORDER_DETAILS" -> intake(step, title);
            case "PRODUCTION_PLANNING" -> planning(step, title);
            case "PRE_PRINT_QUALITY_CHECK" -> schoolQc ? schoolGroup(step) : step;
            case "PRODUCTION_FOLLOW_UP" -> switch (categoryCode) {
                case "BELTS" -> followUp(step, "beltFollowUpChecks", List.of("BUCKLE DESIGN PRINTED", "NIWAR PRINTED",
                        "BUCKLE READY FOR STITCHING", "STITCHING COMPLETED", "PACKED"));
                case "FLUTE_BOARDS" -> finishing(step, "fluteBoardFollowUpChecks", "Cutting completed");
                case "STANDEES" -> finishing(step, "standeeFollowUpChecks", "Pasting completed");
                default -> step;
            };
            default -> step;
        }).toList();
        return new WorkflowTemplate(base.definitionId(), base.title(), base.introMessage(), steps);
    }

    private static StepSpec intake(StepSpec step, String title) {
        List<BlockSpec> blocks = new ArrayList<>();
        blocks.add(details(title));
        step.blocks().stream().filter(block -> block.type() != BlockType.ORDER_PDF_LINK
                && block.type() != BlockType.ITEM_QUANTITIES).forEach(blocks::add);
        Map<String, FieldSpec> fields = new LinkedHashMap<>(step.fields());
        fields.remove("orderPdfLink");
        List<GateSpec> gates = new ArrayList<>();
        for (GateSpec gate : step.gates()) {
            if (gate.type() == GateType.FIELDS_PRESENT && gate.fields() != null && gate.fields().contains("orderPdfLink")) {
                List<String> retained = gate.fields().stream().filter(field -> !field.equals("orderPdfLink")).toList();
                if (!retained.isEmpty()) gates.add(GateSpec.fieldsPresent(retained));
            } else {
                gates.add(gate);
            }
        }
        return withContent(step, blocks, fields, gates);
    }

    private static StepSpec planning(StepSpec step, String title) {
        List<BlockSpec> blocks = step.blocks().stream().filter(block -> block.type() != BlockType.ORDER_FOLDER)
                .map(block -> block.type() == BlockType.ITEM_QUANTITIES ? details(title) : block).toList();
        return withContent(step, blocks, step.fields(), step.gates());
    }

    private static StepSpec schoolGroup(StepSpec step) {
        if (step.hasBlock(BlockType.SCHOOL_GROUP)) return step;
        List<BlockSpec> blocks = new ArrayList<>();
        blocks.add(new BlockSpec(BlockType.SCHOOL_GROUP, "School Group Chat", null, null, null, null, null));
        blocks.addAll(step.blocks());
        return withContent(step, blocks, step.fields(), step.gates());
    }

    private static BlockSpec details(String title) {
        return new BlockSpec(BlockType.ITEM_QUANTITIES, title, null, null, null, null, null);
    }

    private static StepSpec finishing(StepSpec step, String key, String label) {
        var items = new ArrayList<>(step.checklists().get("followUpChecks").items());
        items.set(2, label);
        return followUp(step, key, items);
    }

    private static StepSpec followUp(StepSpec step, String key, List<String> items) {
        var blocks = step.blocks().stream().map(block -> "followUpChecks".equals(block.checklist())
                ? new BlockSpec(block.type(), block.title(), block.fields(), key, block.save(), block.categories(), block.suggestedByItem())
                : block).toList();
        var gates = step.gates().stream().map(gate -> gate.type() == GateType.ALL_CHECKED && "followUpChecks".equals(gate.checklist())
                ? GateSpec.allChecked(key, null) : gate).toList();
        var checks = new LinkedHashMap<>(step.checklists());
        checks.remove("followUpChecks");
        checks.put(key, new ChecklistSpec(items, null, "note"));
        return new StepSpec(step.order(), step.code(), step.title(), step.description(), step.phase(), step.defaultSla(),
                step.customisedOnly(), step.icon(), step.tabs(), blocks, step.fields(), checks, gates, step.signOff(), step.superadminCompletes());
    }

    private static StepSpec withContent(StepSpec step, List<BlockSpec> blocks, Map<String, FieldSpec> fields, List<GateSpec> gates) {
        return new StepSpec(step.order(), step.code(), step.title(), step.description(), step.phase(), step.defaultSla(),
                step.customisedOnly(), step.icon(), step.tabs(), blocks, fields, step.checklists(), gates, step.signOff(),
                step.superadminCompletes());
    }
}
