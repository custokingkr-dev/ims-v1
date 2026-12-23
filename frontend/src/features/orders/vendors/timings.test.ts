import { describe, expect, it } from 'vitest';
import { timingChoices, timingSteps } from './timings';
import type { WorkflowTemplate } from '../../../generated/orderWorkflowClient';

describe('catalogue timing choices', () => {
  it('includes every catalogue category, inactive entries and new categories sharing a definition', () => {
    const options = timingChoices([
      {code:'TIES',label:'Ties',active:true,sortOrder:2,workflowDefinition:'GENERAL_ITEM_ORDER_WORKFLOW'},
      {code:'BELTS',label:'Belts',active:true,sortOrder:1,workflowDefinition:'GENERAL_ITEM_ORDER_WORKFLOW'},
      {code:'TROPHIES',label:'Trophies',active:true,sortOrder:3,workflowDefinition:null},
      {code:'CALENDARS',label:'Calendars',active:false,sortOrder:4,workflowDefinition:'GENERAL_ITEM_ORDER_WORKFLOW'},
    ]);
    expect(options.map(o=>o.categoryCode)).toEqual(['BELTS','TIES','TROPHIES','CALENDARS']);
    expect(options[0].key).not.toBe(options[1].key);expect(options[0].definitionId).toBe(options[1].definitionId);
    expect(options[2].disabled).toBe(true);expect(options[2].label).toContain('no workflow configured');expect(options[3].label).toContain('inactive');
  });
  it('offers independent customised and non-customised choices for notebook workflows', () => {
    const options = timingChoices([{code:'NOTEBOOKS',label:'Notebooks',active:true,sortOrder:1,workflowDefinition:'NOTEBOOK_ORDER_TRACKER'}]);
    expect(options).toHaveLength(2);expect(options.map(o=>o.customised)).toEqual([true,false]);expect(options[0].key).not.toBe(options[1].key);
    expect(options[0].label).toContain('customised');expect(options[1].label).toContain('non-customised');
  });
  it('uses mapping and category identity in keys so remapping cannot reuse another editor', () => {
    const base={code:'ITEMS',label:'Items',active:true,sortOrder:1};
    expect(timingChoices([{...base,workflowDefinition:'GENERAL_ITEM_ORDER_WORKFLOW'}])[0].key).not.toBe(timingChoices([{...base,workflowDefinition:'FLIER_ORDER_WORKFLOW'}])[0].key);
  });
  it('shows the non-custom notebook path without renumbering steps', () => {
    const template={steps:Array.from({length:12},(_,i)=>({order:i+1,customisedOnly:![1,5,10,11,12].includes(i+1)}))} as WorkflowTemplate;
    expect(timingSteps(template,false).map(s=>s.order)).toEqual([1,5,10,11,12]);expect(timingSteps(template,true)).toHaveLength(12);expect(timingSteps(template,null)).toHaveLength(12);
  });
});
