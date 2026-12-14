import {describe,expect,it} from 'vitest';
import {addChecklist,addChecklistItem,removeChecklistItem,fieldFor,addField,changeApproval,moveChecklistItem,moveStage,newStage,orderedDocument} from './model';
import type {WorkflowDocument} from './api';
describe('workflow draft identities and protected sequence',()=>{
 it('creates canonical stage and field identities that survive reordering',()=>{
  const first=newStage('Intake'),middle=newStage('Packing'),last=newStage('Delivery');
  const doc:WorkflowDocument={name:'Orders',introMessage:'',stages:[first,middle,last]};
  expect(first.spec.code).toBe(`USER_${first.key.replace(/-/g,'').toUpperCase()}`);
  expect(moveStage(doc,middle.key,-1,[first.key,last.key])).toBe(doc);
  const extra=newStage('Inspection');const all=orderedDocument({...doc,stages:[first,middle,extra,last]});const moved=moveStage(all,extra.key,-1,[first.key,last.key]);
  expect(moved.stages.map(s=>s.key)).toEqual([first.key,extra.key,middle.key,last.key]);expect(moved.stages.map(s=>s.spec.order)).toEqual([1,2,3,4]);
  const field=addField(middle);expect(field.fieldOrder[0]).toMatch(/^field[a-f0-9]{32}$/);expect(field.spec.fields[field.fieldOrder[0]].kind).toBe('TEXT');
 });
 it('moves checklist wording, tick identity and the server-owned sign-off index together',()=>{
  let stage=addChecklist(newStage('Inspection'));const name=stage.checklistOrder[0];const id=stage.checklistItemKeys[name][0];
  stage={...stage,spec:{...stage.spec,checklists:{[name]:{items:['Inspect','Signed approval'],signOffItem:1,source:'ours'}}},checklistItemKeys:{[name]:[id,'approval-item']}};
  const moved=moveChecklistItem(stage,name,1,-1);expect(moved.spec.checklists[name].items).toEqual(['Signed approval','Inspect']);expect(moved.checklistItemKeys[name]).toEqual(['approval-item',id]);expect(moved.spec.checklists[name].signOffItem).toBe(0);
 });
 it('clears a previous configured approval schema before rederiving a changed role',()=>{
  const stage=newStage('Inspection');const configured={...stage,approval:{approverRole:'SUPERADMIN',commentRequired:true},spec:{...stage.spec,signOff:{label:'Approve stage',role:'SUPERADMIN' as const,banner:'Approve',approverRole:'SUPERADMIN',commentRequired:true},gates:[{type:'SIGNED_OFF' as const,fields:null,field:null,values:null,checklist:null,except:null,categories:null}],blocks:[{type:'SIGN_OFF' as const,title:null,fields:null,checklist:null,save:null,categories:null,suggestedByItem:null}]}};
  const changed=changeApproval(configured,{approverRole:'OPERATOR_SUPERADMIN',commentRequired:false});expect(changed.approval?.approverRole).toBe('OPERATOR_SUPERADMIN');expect(changed.spec.signOff).toBeNull();expect(changed.spec.gates).toEqual([]);expect(changed.spec.blocks).toEqual([]);
 });
 it('keeps per-check comments bound to stable item identities through move, add and remove',()=>{
  const base=newStage('Bill book follow-up'),name='checks';
  const stage={...base,fieldOrder:['paperComment','dispatchComment'],checklistOrder:[name],checklistItemKeys:{[name]:['paper','dispatch']},spec:{...base.spec,fields:{paperComment:fieldFor('WORDS','Paper comments'),dispatchComment:fieldFor('WORDS','Dispatch comments')},checklists:{[name]:{items:['Paper procured','Printing dispatched'],signOffItem:null,source:'ours' as const}},blocks:[{type:'CHECKLIST' as const,title:'Follow-up',checklist:name,fields:['paperComment','dispatchComment'],save:'Save comments',categories:null,suggestedByItem:null}]}};
  const moved=moveChecklistItem(stage,name,0,1);expect(moved.checklistItemKeys[name]).toEqual(['dispatch','paper']);expect(moved.spec.blocks[0].fields).toEqual(['dispatchComment','paperComment']);
  const added=addChecklistItem(moved,name),fields=added.spec.blocks[0].fields!;expect(fields).toHaveLength(3);expect(fields.slice(0,2)).toEqual(['dispatchComment','paperComment']);expect(added.spec.fields[fields[2]].kind).toBe('WORDS');expect(added.fieldOrder).toContain(fields[2]);
  const removed=removeChecklistItem(stage,name,0);expect(removed.spec.blocks[0].fields).toEqual(['dispatchComment']);expect(removed.checklistItemKeys[name]).toEqual(['dispatch']);
 });

});
