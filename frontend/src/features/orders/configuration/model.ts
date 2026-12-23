import type {ApprovalRule,BlockSpec,FieldKind,FieldSpec,Phase,WorkflowDocument,WorkflowStage} from './api';

const key=(prefix:string)=>prefix+crypto.randomUUID().replace(/-/g,'');
export function newStage(title='New stage',phase:Phase='PRODUCTION'):WorkflowStage{
 const id=crypto.randomUUID();
 return {key:id,spec:{order:1,code:`USER_${id.replace(/-/g,'').toUpperCase()}`,title,description:'Complete this stage.',phase,defaultSla:null,customisedOnly:false,icon:'ClipboardList',tabs:['WORK','CHECKLIST','ACTIVITY'],blocks:[],fields:{},checklists:{},gates:[],signOff:null,superadminCompletes:false},fieldOrder:[],checklistOrder:[],checklistItemKeys:{},requiredFields:[],approval:null};
}
export const orderedDocument=(document:WorkflowDocument):WorkflowDocument=>({...document,stages:document.stages.map((stage,index)=>({...stage,spec:{...stage.spec,order:index+1}}))});
export function moveStage(document:WorkflowDocument,id:string,delta:number,required:readonly string[]):WorkflowDocument{
 const from=document.stages.findIndex(stage=>stage.key===id),to=from+delta;
 if(from<0||to<0||to>=document.stages.length)return document;
 const stages=[...document.stages];[stages[from],stages[to]]=[stages[to],stages[from]];const keys=stages.map(stage=>stage.key);
 if(required.some((stage,index)=>keys.indexOf(stage)<0||index>0&&keys.indexOf(stage)<=keys.indexOf(required[index-1]))||keys[0]!==document.stages[0].key||keys[keys.length-1]!==document.stages[document.stages.length-1].key)return document;
 return orderedDocument({...document,stages});
}
export function fieldFor(kind:FieldKind,label='New field'):FieldSpec{
 return {kind,label,placeholder:null,min:kind==='WHOLE'||kind==='NUMBER'?0:null,max:kind==='TEXT'?4000:kind==='WORDS'?100:kind==='URL'?1000:null,choices:kind==='CHOICE'?[[key('option'),'Option 1']]:null,legacy:false};
}
/** Manual rules and generated cards are rederived by the owner compiler; specialised controls remain intact. */
export function cleanDerived(stage:WorkflowStage):WorkflowStage{
 const generic=!!stage.approval||!!stage.spec.signOff?.approverRole;
 const fields=stage.spec.fields,lists=stage.spec.checklists;
 const blocks=stage.spec.blocks.filter(block=>!(generic&&block.type==='SIGN_OFF')).flatMap((block):BlockSpec[]=>{
  if(block.type==='FIELDS'){
   const kept=(block.fields??[]).filter(name=>!!fields[name]).sort((a,b)=>stage.fieldOrder.indexOf(a)-stage.fieldOrder.indexOf(b));return kept.length?[{...block,fields:kept}]:[];
  }
  if(block.type==='CHECKLIST'&&(!block.checklist||!lists[block.checklist]))return [];
  return [block];
 });
 return {...stage,spec:{...stage.spec,blocks,signOff:generic?null:stage.spec.signOff,gates:stage.spec.gates.filter(gate=>gate.type!=='FIELDS_PRESENT'&&gate.type!=='ALL_CHECKED'&&!(generic&&gate.type==='SIGNED_OFF'))}};
}
export function changeApproval(stage:WorkflowStage,approval:ApprovalRule|null):WorkflowStage{
 const cleaned=cleanDerived(stage);return cleanDerived({...cleaned,approval});
}
export function addField(stage:WorkflowStage,kind:FieldKind='TEXT'):WorkflowStage{
 const id=key('field');return cleanDerived({...stage,fieldOrder:[...stage.fieldOrder,id],spec:{...stage.spec,fields:{...stage.spec.fields,[id]:fieldFor(kind)}}});
}
export function addChecklist(stage:WorkflowStage):WorkflowStage{
 const name=key('check');return cleanDerived({...stage,checklistOrder:[...stage.checklistOrder,name],checklistItemKeys:{...stage.checklistItemKeys,[name]:[key('item')]},spec:{...stage.spec,checklists:{...stage.spec.checklists,[name]:{items:['New check'],source:'ours',signOffItem:null}}}});
}
export function addChecklistItem(stage:WorkflowStage,name:string,maxFields=50):WorkflowStage{
 const list=stage.spec.checklists[name],comment=stage.spec.blocks.find(block=>block.type==='CHECKLIST'&&block.checklist===name&&block.fields?.length);
 if(comment&&stage.fieldOrder.length>=maxFields)return stage;
 const field=comment?key('field'):null;
 const fields=field?{...stage.spec.fields,[field]:{...(stage.spec.fields[comment!.fields![0]]??fieldFor('WORDS')),label:'New check comments'}}:stage.spec.fields;
 const blocks=stage.spec.blocks.map(block=>field&&block.type==='CHECKLIST'&&block.checklist===name&&block.fields?{...block,fields:[...block.fields,field]}:block);
 return cleanDerived({...stage,fieldOrder:field?[...stage.fieldOrder,field]:stage.fieldOrder,spec:{...stage.spec,fields,blocks,checklists:{...stage.spec.checklists,[name]:{...list,items:[...list.items,'New check']}}},checklistItemKeys:{...stage.checklistItemKeys,[name]:[...stage.checklistItemKeys[name],key('item')]}});
}
export function moveChecklistItem(stage:WorkflowStage,name:string,from:number,delta:number):WorkflowStage{
 const list=stage.spec.checklists[name],to=from+delta;if(to<0||to>=list.items.length)return stage;
 const items=[...list.items],ids=[...stage.checklistItemKeys[name]],signOff=list.signOffItem===null?null:ids[list.signOffItem];
 [items[from],items[to]]=[items[to],items[from]];[ids[from],ids[to]]=[ids[to],ids[from]];
 const blocks=stage.spec.blocks.map(block=>{if(block.type!=='CHECKLIST'||block.checklist!==name||!block.fields)return block;const fields=[...block.fields];[fields[from],fields[to]]=[fields[to],fields[from]];return {...block,fields};});
 return cleanDerived({...stage,spec:{...stage.spec,blocks,checklists:{...stage.spec.checklists,[name]:{...list,items,signOffItem:signOff===null?null:ids.indexOf(signOff)}}},checklistItemKeys:{...stage.checklistItemKeys,[name]:ids}});
}
export function removeChecklistItem(stage:WorkflowStage,name:string,index:number):WorkflowStage{
 const list=stage.spec.checklists[name];if(list.signOffItem===index||list.items.length===1)return stage;
 const items=list.items.filter((_,at)=>at!==index),ids=stage.checklistItemKeys[name].filter((_,at)=>at!==index);
 const signOff=list.signOffItem===null?null:stage.checklistItemKeys[name][list.signOffItem];
 const blocks=stage.spec.blocks.map(block=>block.type==='CHECKLIST'&&block.checklist===name&&block.fields?{...block,fields:block.fields.filter((_,at)=>at!==index)}:block);
 return cleanDerived({...stage,spec:{...stage.spec,blocks,checklists:{...stage.spec.checklists,[name]:{...list,items,signOffItem:signOff===null?null:ids.indexOf(signOff)}}},checklistItemKeys:{...stage.checklistItemKeys,[name]:ids}});
}
export const approvalLabel=(role:string)=>({ASSIGNED_OPERATOR:'Assigned Operator',OPERATOR_SUPERADMIN:'Operator Superadmin',SUPERADMIN:'Superadmin'}[role]??'Unknown reviewer');
