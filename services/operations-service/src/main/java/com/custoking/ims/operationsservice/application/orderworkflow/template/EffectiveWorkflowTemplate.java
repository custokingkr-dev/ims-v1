package com.custoking.ims.operationsservice.application.orderworkflow.template;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Category-specific presentation and gates over the shared definition, without changing stage or SLA identity. */
public final class EffectiveWorkflowTemplate {
    private static final Map<String, String> DETAIL_TITLES = Map.of(
            "BELTS", "Belt order details", "TIES", "Tie order details", "FLUTE_BOARDS", "Flute board order details");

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

    private static StepSpec withContent(StepSpec step, List<BlockSpec> blocks, Map<String, FieldSpec> fields, List<GateSpec> gates) {
        return new StepSpec(step.order(), step.code(), step.title(), step.description(), step.phase(), step.defaultSla(),
                step.customisedOnly(), step.icon(), step.tabs(), blocks, fields, step.checklists(), gates, step.signOff(),
                step.superadminCompletes());
    }
}
