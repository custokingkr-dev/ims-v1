import {ArrowDown,ArrowUp,Plus,Trash2} from 'lucide-react';
import type {BlockSpec,FieldKind,FieldSpec,WorkflowPalette,WorkflowStage} from './api';
import {addChecklist,addChecklistItem,addField,approvalLabel,changeApproval,cleanDerived,fieldFor,moveChecklistItem,removeChecklistItem} from './model';

const FIELD_TYPES:ReadonlyArray<[FieldKind,string]>=[['TEXT','Text'],['WORDS','Long text'],['URL','Web link'],['DATE','Date'],['WHOLE','Whole number'],['NUMBER','Number'],['CHOICE','Choice']];
const PHASES=[['INTAKE','Intake and design'],['PLANNING','Planning'],['PRODUCTION','Production'],['VERIFICATION','Verification'],['DELIVERY','Delivery']] as const;
const emptyBlock=(name:string,title:string):BlockSpec=>({type:'CHECKLIST',title,checklist:name,fields:null,save:null,categories:null,suggestedByItem:null});

/** Edits typed definitions only. Runtime values and approvals belong to each order. */
export function WorkflowStageEditor({stage,original,palette,required=false,disabled=false,onChange}:{
 stage:WorkflowStage;original?:WorkflowStage;palette:WorkflowPalette;required?:boolean;disabled?:boolean;onChange:(stage:WorkflowStage)=>void;
}){
 const change=(next:WorkflowStage)=>onChange(cleanDerived(next));
 const spec=(patch:Partial<WorkflowStage['spec']>)=>change({...stage,spec:{...stage.spec,...patch}});
 const field=(name:string,value:FieldSpec)=>spec({fields:{...stage.spec.fields,[name]:value}});
 const protectedReview=!!original?.spec.signOff||!!original?.spec.gates.some(gate=>gate.type==='HEAD_APPROVED');
 const itemsCount=Object.values(stage.spec.checklists).reduce((sum,list)=>sum+list.items.length,0);
 const moveField=(from:number,delta:number)=>{
  const order=[...stage.fieldOrder],to=from+delta;if(to<0||to>=order.length)return;
  [order[from],order[to]]=[order[to],order[from]];change({...stage,fieldOrder:order});
 };
 const removeField=(name:string)=>{
  const fields={...stage.spec.fields};delete fields[name];change({...stage,fieldOrder:stage.fieldOrder.filter(key=>key!==name),requiredFields:stage.requiredFields.filter(key=>key!==name),spec:{...stage.spec,fields}});
 };
 const removeChecklist=(name:string)=>{
  const checklists={...stage.spec.checklists},ids={...stage.checklistItemKeys};delete checklists[name];delete ids[name];change({...stage,checklistOrder:stage.checklistOrder.filter(key=>key!==name),checklistItemKeys:ids,spec:{...stage.spec,checklists}});
 };
 const checklistTitle=(name:string,title:string)=>{
  const found=stage.spec.blocks.some(block=>block.type==='CHECKLIST'&&block.checklist===name);
  spec({blocks:found?stage.spec.blocks.map(block=>block.type==='CHECKLIST'&&block.checklist===name?{...block,title}:block):[...stage.spec.blocks,emptyBlock(name,title)]});
 };
 return <section className="ck-config-stage" aria-label="Stage configuration">
  <header className="ck-config-section-heading"><h3>Edit stage</h3>{required&&<span className="ck-wf-badge is-neutral">Required step</span>}</header>
  <fieldset disabled={disabled} className="ck-config-fieldset">
   <div className="ck-setup-fields">
    <label className="field">Stage name<input value={stage.spec.title} maxLength={200} onChange={event=>spec({title:event.target.value})}/></label>
    <label className="field">Phase<select value={stage.spec.phase} onChange={event=>spec({phase:event.target.value as WorkflowStage['spec']['phase']})}>{PHASES.map(([value,label])=><option key={value} value={value}>{label}</option>)}</select></label>
   </div>
   <label className="field">Instructions<textarea value={stage.spec.description} maxLength={2000} rows={3} onChange={event=>spec({description:event.target.value})}/></label>
   {!original&&<div className="ck-config-duration">
    <label className="field">Initial time slot<input type="number" min={1} max={10000} placeholder="No timer" value={stage.spec.defaultSla?.value??''} onChange={event=>spec({defaultSla:event.target.value?{value:Number(event.target.value),unit:stage.spec.defaultSla?.unit??'HOURS'}:null})}/></label>
    <label className="field">Time unit<select value={stage.spec.defaultSla?.unit??'HOURS'} disabled={!stage.spec.defaultSla} onChange={event=>spec({defaultSla:stage.spec.defaultSla?{...stage.spec.defaultSla,unit:event.target.value as 'HOURS'|'WORKING_DAYS'}:null})}><option value="HOURS">Hours</option><option value="WORKING_DAYS">Working days</option></select></label>
    <p className="ck-setup-muted">Existing stage timings are managed in Time slots.</p>
   </div>}

   <div className="ck-config-section-heading"><h4>Fields</h4><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={stage.fieldOrder.length>=palette.maxFields} onClick={()=>onChange(addField(stage))}><Plus size={14} aria-hidden="true"/> Add field</button></div>
   {stage.fieldOrder.length===0&&<p className="ck-setup-muted">No fields added.</p>}
   {stage.fieldOrder.map((name,index)=>{
    const value=stage.spec.fields[name],protectedField=!!original?.spec.fields[name],requiredField=!!original?.requiredFields.includes(name),number=index+1;
    const linkedComment=stage.spec.blocks.some(block=>block.type==='CHECKLIST'&&block.fields?.includes(name));
    return <div className="ck-config-definition" key={name}>
     <div className="ck-config-definition-heading"><strong>Field {number}</strong>{protectedField&&<span className="ck-setup-muted">Required domain field</span>}<div className="ck-config-buttons">
      <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={index===0} aria-label={`Move field ${number} up`} onClick={()=>moveField(index,-1)}><ArrowUp size={14}/></button>
      <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={index===stage.fieldOrder.length-1} aria-label={`Move field ${number} down`} onClick={()=>moveField(index,1)}><ArrowDown size={14}/></button>
      <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={protectedField||linkedComment} title={linkedComment?'Remove the linked checklist item to detach its comment field.':undefined} aria-label={`Remove field ${number}`} onClick={()=>removeField(name)}><Trash2 size={14}/></button>
     </div></div>
     <div className="ck-setup-fields">
      <label className="field">Field name {number}<input value={value.label} maxLength={200} onChange={event=>field(name,{...value,label:event.target.value})}/></label>
      <label className="field">Field type {number}<select disabled={protectedField} value={value.kind} onChange={event=>field(name,{...fieldFor(event.target.value as FieldKind,value.label),placeholder:value.placeholder})}>{FIELD_TYPES.map(([kind,label])=><option key={kind} value={kind}>{label}</option>)}</select></label>
     </div>
     <label className="ck-config-check"><input type="checkbox" aria-label={`Required field ${number}`} checked={stage.requiredFields.includes(name)} disabled={requiredField} onChange={event=>change({...stage,requiredFields:event.target.checked?[...stage.requiredFields,name]:stage.requiredFields.filter(key=>key!==name)})}/>Required before completing this stage</label>
     <label className="field">Hint for field {number}<input value={value.placeholder??''} maxLength={1000} onChange={event=>field(name,{...value,placeholder:event.target.value||null})}/></label>
     {['WHOLE','NUMBER','TEXT','WORDS','URL'].includes(value.kind)&&<div className="ck-setup-fields">
      {['WHOLE','NUMBER'].includes(value.kind)&&<label className="field">Minimum for field {number}<input type="number" step={1} disabled={protectedField} value={value.min??''} onChange={event=>field(name,{...value,min:event.target.value===''?null:Number(event.target.value)})}/></label>}
      <label className="field">{value.kind==='WORDS'?'Word limit':value.kind==='TEXT'||value.kind==='URL'?'Character limit':'Maximum'} for field {number}<input type="number" step={1} disabled={protectedField} value={value.max??''} onChange={event=>field(name,{...value,max:event.target.value===''?null:Number(event.target.value)})}/></label>
     </div>}
     {value.kind==='CHOICE'&&<div className="ck-config-options">
      {(value.choices??[]).map((pair,option)=><div key={pair[0]} className="ck-config-option-row"><label className="field">Option {option+1} for field {number}<input value={pair[1]} maxLength={200} onChange={event=>field(name,{...value,choices:value.choices!.map((item,at)=>at===option?[item[0],event.target.value]:item)})}/></label><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" aria-label={`Remove option ${option+1} from field ${number}`} disabled={protectedField||(value.choices?.length??0)<2} onClick={()=>field(name,{...value,choices:value.choices!.filter((_,at)=>at!==option)})}><Trash2 size={14}/></button></div>)}
      <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={protectedField} onClick={()=>field(name,{...value,choices:[...(value.choices??[]),[`option${crypto.randomUUID().replace(/-/g,'')}`,'New option']]})}>Add option to field {number}</button>
     </div>}
    </div>;
   })}

   <div className="ck-config-section-heading"><h4>Checklists</h4><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={itemsCount>=palette.maxChecklistItems} onClick={()=>onChange(addChecklist(stage))}><Plus size={14} aria-hidden="true"/> Add checklist</button></div>
   {stage.checklistOrder.length===0&&<p className="ck-setup-muted">No checklists added.</p>}
   {stage.checklistOrder.map((name,index)=>{
    const list=stage.spec.checklists[name],number=index+1,protectedList=original?.spec.checklists[name]?.signOffItem!=null;
    return <div key={name} className="ck-config-definition">
     <div className="ck-config-definition-heading"><label className="field">Checklist name {number}<input value={stage.spec.blocks.find(block=>block.type==='CHECKLIST'&&block.checklist===name)?.title??'Checklist'} maxLength={200} onChange={event=>checklistTitle(name,event.target.value)}/></label><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={protectedList} onClick={()=>removeChecklist(name)} aria-label={`Remove checklist ${number}`}><Trash2 size={14}/></button></div>
     {list.items.map((text,item)=><div key={stage.checklistItemKeys[name][item]} className="ck-config-check-row">
      <label className="field">Check {item+1} in checklist {number}<textarea rows={2} maxLength={1000} value={text} onChange={event=>spec({checklists:{...stage.spec.checklists,[name]:{...list,items:list.items.map((old,at)=>at===item?event.target.value:old)}}})}/>{list.signOffItem===item&&<small>Recorded by the authorised reviewer.</small>}</label>
      <div className="ck-config-buttons"><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={item===0} onClick={()=>onChange(moveChecklistItem(stage,name,item,-1))} aria-label={`Move check ${item+1} in checklist ${number} up`}><ArrowUp size={14}/></button><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={item===list.items.length-1} onClick={()=>onChange(moveChecklistItem(stage,name,item,1))} aria-label={`Move check ${item+1} in checklist ${number} down`}><ArrowDown size={14}/></button><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={list.signOffItem===item||list.items.length===1} onClick={()=>onChange(removeChecklistItem(stage,name,item))} aria-label={`Remove check ${item+1} from checklist ${number}`}><Trash2 size={14}/></button></div>
     </div>)}
     <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={itemsCount>=palette.maxChecklistItems||stage.fieldOrder.length>=palette.maxFields&&stage.spec.blocks.some(block=>block.type==='CHECKLIST'&&block.checklist===name&&!!block.fields?.length)} onClick={()=>onChange(addChecklistItem(stage,name,palette.maxFields))}>Add check to checklist {number}</button>
    </div>;
   })}

   <div className="ck-config-section-heading"><h4>Approval</h4></div>
   <label className="field">Approval rule<select disabled={protectedReview} value={stage.approval?.approverRole??''} onChange={event=>onChange(changeApproval(stage,event.target.value?{approverRole:event.target.value,commentRequired:stage.approval?.commentRequired??false}:null))}>
    <option value="">{protectedReview?'Required existing review':'No additional approval'}</option>{palette.approvalRoles.map(role=><option key={role} value={role}>{approvalLabel(role)}</option>)}
   </select></label>
   {protectedReview?<p className="ck-setup-muted">Required review authority is kept for this step.</p>:stage.approval&&<label className="ck-config-check"><input type="checkbox" checked={stage.approval.commentRequired} onChange={event=>onChange(changeApproval(stage,{...stage.approval!,commentRequired:event.target.checked}))}/>Require an approval comment</label>}
  </fieldset>
 </section>;
}
