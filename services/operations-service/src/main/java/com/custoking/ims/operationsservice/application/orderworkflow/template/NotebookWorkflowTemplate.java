package com.custoking.ims.operationsservice.application.orderworkflow.template;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Non-custom notebook content and the retained path of closed historical orders. Never mutates a shared template. */
final class NotebookWorkflowTemplate {
    static final String PLANNING_CHECKS = "nonCustomPlanningChecks";
    static final String PRODUCTION_CHECKS = "nonCustomProductionChecks";

    private NotebookWorkflowTemplate() { }

    static WorkflowTemplate resolve(WorkflowTemplate base, Boolean customised, boolean legacyPath) {
        if (!WorkflowTemplates.NOTEBOOK.equals(base.definitionId()) || !Boolean.FALSE.equals(customised)) return base;
        List<StepSpec> steps = base.steps().stream().map(step -> {
            if (legacyPath) {
                return step.order() >= 6 && step.order() <= 9
                        ? copy(step, false, step.blocks(), step.checklists(), step.gates()) : step;
            }
            return switch (step.code()) {
                case "PRODUCTION_PLANNING" -> replace(step, "planningChecks", PLANNING_CHECKS,
                        List.of("NOTEBOOK ORDER SHARED WITH BINDER", "CHECKED AVAILABILITY OF NOTEBOOKS", "CHECKED AVAILABILITY OF PAPER"), true);
                case "PRODUCTION_FOLLOW_UP" -> replace(step, "productionChecks", PRODUCTION_CHECKS,
                        List.of("FOLDING OF TITLE", "RULED PAPER RECEIVED", "PAPER COUNTING", "PAPER FILLING", "PINNING", "CUTTING", "PACKING"), false);
                default -> step;
            };
        }).toList();
        return new WorkflowTemplate(base.definitionId(), base.title(), base.introMessage(), steps);
    }

    private static StepSpec replace(StepSpec step, String oldKey, String newKey, List<String> items, boolean binderOnly) {
        Map<String, ChecklistSpec> checklists = new LinkedHashMap<>(step.checklists());
        checklists.remove(oldKey);
        checklists.put(newKey, new ChecklistSpec(items, null, "note"));
        List<BlockSpec> blocks = step.blocks().stream().map(block -> new BlockSpec(block.type(), block.title(), block.fields(),
                oldKey.equals(block.checklist()) ? newKey : block.checklist(), block.save(),
                binderOnly && block.type() == BlockType.VENDOR_SELECTION ? List.of("BINDERS") : block.categories(), block.suggestedByItem())).toList();
        List<GateSpec> gates = step.gates().stream().map(gate -> new GateSpec(gate.type(), gate.fields(), gate.field(), gate.values(),
                oldKey.equals(gate.checklist()) ? newKey : gate.checklist(), gate.except(),
                binderOnly && gate.type() == GateType.VENDORS_SELECTED ? List.of("BINDERS") : gate.categories())).toList();
        return copy(step, step.customisedOnly(), blocks, checklists, gates);
    }

    private static StepSpec copy(StepSpec step, boolean customisedOnly, List<BlockSpec> blocks,
                                 Map<String, ChecklistSpec> checklists, List<GateSpec> gates) {
        return new StepSpec(step.order(), step.code(), step.title(), step.description(), step.phase(), step.defaultSla(),
                customisedOnly, step.icon(), step.tabs(), blocks, step.fields(), checklists, gates, step.signOff(), step.superadminCompletes());
    }
}
