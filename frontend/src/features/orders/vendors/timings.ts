import type { WorkflowDefinitionId, WorkflowTemplate } from '../../../generated/orderWorkflowClient';

export interface TimingProfile { definitionId: WorkflowDefinitionId; categoryCode: string; customised: boolean | null }
export interface TimingCategory { code: string; label: string; active: boolean; sortOrder: number; workflowDefinition?: WorkflowDefinitionId | null }
export interface TimingChoice { key: string; label: string; categoryCode: string; definitionId: WorkflowDefinitionId | null; customised: boolean | null; disabled: boolean }

/** Catalogue identity, not the shared definition id, identifies each independent timing editor. */
export function timingChoices(categories: readonly TimingCategory[]): TimingChoice[] {
  return [...categories].sort((a,b)=>a.sortOrder-b.sortOrder || a.label.localeCompare(b.label)).flatMap(category => {
    const definitionId = category.workflowDefinition ?? null;
    const variants = definitionId === 'NOTEBOOK_ORDER_TRACKER' ? [true,false] : [null];
    return variants.map(customised => {
      const variant = customised === null ? 'STANDARD' : customised ? 'CUSTOMISED' : 'NON_CUSTOMISED';
      const label = category.label + (customised === null ? '' : customised ? ' — customised' : ' — non-customised') + (category.active ? '' : ' (inactive)') + (definitionId ? '' : ' — no workflow configured');
      return { key: `${definitionId ?? 'UNCONFIGURED'}:${category.code}:${variant}`, label, categoryCode: category.code, definitionId, customised, disabled: !definitionId };
    });
  });
}

export function timingSteps(template: WorkflowTemplate, customised: boolean | null): WorkflowTemplate['steps'] {
  return customised === false ? template.steps.filter(step => !step.customisedOnly) : template.steps;
}
