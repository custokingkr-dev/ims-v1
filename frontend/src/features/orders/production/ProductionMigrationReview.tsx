import {useEffect,useRef,useState} from 'react';
import api from '../../../services/api';
import {workflowError,httpStatus} from '../shared/errors';
import type {ProductionField,ProductionStage,ProductionTrack} from './api';

interface UpgradePreview {
 orderId:string;eligible:boolean;expectedVersion:number;previewId:string;
 targetRevisions:Record<string,string>;blockers:string[];
 tracks?:ProductionTrack[];afterTracks?:ProductionTrack[];
 beforeEstimatedCompletionDate?:string|null;afterEstimatedCompletionDate?:string|null;
}
const incomplete='Migration preview is incomplete or inconsistent. Request a fresh preview from the updated production service before applying.';
const record=(value:unknown):value is Record<string,unknown>=>!!value&&typeof value==='object'&&!Array.isArray(value);
const text=(value:unknown):value is string=>typeof value==='string'&&value.length>0;
const nullableText=(value:unknown)=>value===null||text(value);
const canonical=(value:unknown):string=>Array.isArray(value)?'['+value.map(canonical).join(',')+']':record(value)?'{'+Object.keys(value).sort().map(key=>JSON.stringify(key)+':'+canonical(value[key])).join(',')+'}':JSON.stringify(value)??'undefined';
const equal=(before:unknown,after:unknown)=>canonical(before)===canonical(after);
function fieldShape(value:unknown):value is ProductionField {
 return record(value)&&text(value.key)&&text(value.label)&&['TEXT','URL','DATE','NUMBER','SELECT','CHECKBOX'].includes(String(value.type))
  &&typeof value.required==='boolean'&&(value.type!=='SELECT'||Array.isArray(value.options)&&value.options.length>0&&value.options.every(text));
}
function stageShape(value:unknown):value is ProductionStage {
 return record(value)&&text(value.key)&&text(value.title)&&['ACTIVE','LOCKED','COMPLETED'].includes(String(value.status))
  &&(value.slaHours===null||Number.isInteger(value.slaHours)&&Number(value.slaHours)>0)
  &&Number.isSafeInteger(value.version)&&nullableText(value.startedAt)&&nullableText(value.dueAt)&&nullableText(value.approvalRole)
  &&Array.isArray(value.fields)&&value.fields.every(fieldShape)
  &&Array.isArray(value.checks)&&value.checks.every(check=>record(check)&&text(check.key)&&text(check.label)&&typeof check.required==='boolean')
  &&record(value.data)&&['canSave','canComplete','canApprove','canReopen'].every(key=>typeof value[key]==='boolean')
  &&Array.isArray(value.errors)&&value.errors.every(error=>typeof error==='string');
}
function trackShape(value:unknown):value is ProductionTrack {
 return record(value)&&text(value.key)&&text(value.label)&&text(value.revisionId)&&Number.isSafeInteger(value.version)
  &&Number.isSafeInteger(value.orderedCount)&&Number(value.orderedCount)>0&&Number.isSafeInteger(value.completedStages)
  &&nullableText(value.currentStage)&&(value.assigneeUserId===null||Number.isSafeInteger(value.assigneeUserId))
  &&Array.isArray(value.lineKeys)&&value.lineKeys.length>0&&value.lineKeys.every(text)&&new Set(value.lineKeys).size===value.lineKeys.length
  &&Array.isArray(value.stages)&&value.stages.length>0&&value.stages.every(stageShape)
  &&new Set(value.stages.map(stage=>stage.key)).size===value.stages.length;
}
/** A complete owner simulation is required; missing old-server data never authorizes an opaque upgrade. */
function completePreview(value:UpgradePreview):boolean {
 if(!Number.isSafeInteger(value.expectedVersion)||!text(value.previewId)||!record(value.targetRevisions)
  ||!Array.isArray(value.tracks)||!value.tracks.length||!value.tracks.every(trackShape)
  ||!Array.isArray(value.afterTracks)||!value.afterTracks.every(trackShape)||value.tracks.length!==value.afterTracks.length)return false;
 const before=value.tracks,after=value.afterTracks;
 if(new Set(before.map(track=>track.key)).size!==before.length||new Set(after.map(track=>track.key)).size!==after.length
  ||!equal(Object.keys(value.targetRevisions).sort(),before.map(track=>track.key).sort()))return false;
 return before.every(track=>{
  const proposed=after.find(item=>item.key===track.key);
  if(!proposed||proposed.revisionId!==value.targetRevisions[track.key]||!text(proposed.revisionId)
   ||track.orderedCount!==proposed.orderedCount||!equal(track.lineKeys,proposed.lineKeys)
   ||track.assigneeUserId!==proposed.assigneeUserId||track.currentStage!==proposed.currentStage||track.completedStages!==proposed.completedStages
   ||!equal(track.stages.map(stage=>stage.key),proposed.stages.map(stage=>stage.key)))return false;
  return track.stages.every((stage,index)=>{
   const next=proposed.stages[index];
   if(stage.status!==next.status||stage.approvalRole!==next.approvalRole||!equal(stage.data,next.data))return false;
   if(stage.status==='ACTIVE'&&(stage.startedAt!==next.startedAt||stage.dueAt!==next.dueAt))return false;
   return stage.status!=='COMPLETED'||equal(
    {title:stage.title,slaHours:stage.slaHours,fields:stage.fields,checks:stage.checks,version:stage.version,startedAt:stage.startedAt,dueAt:stage.dueAt},
    {title:next.title,slaHours:next.slaHours,fields:next.fields,checks:next.checks,version:next.version,startedAt:next.startedAt,dueAt:next.dueAt});
  });
 });
}
const hours=(value:number|null)=>value===null?'No timer':value+' hours';
const reviewer=(role:string|null|undefined)=>role==='OPERATOR_SUPERADMIN'?'Operator Superadmin':role?role.replace(/_/g,' '):'Assigned Operations (no separate approval)';
function StageDefinition({label,stage}:{label:string;stage:ProductionStage}){
 return <section aria-label={label}>
  <h5>{label}: {stage.title}</h5>
  <p>SLA: {hours(stage.slaHours)}</p><p>Reviewer: {reviewer(stage.approvalRole)}</p>
  <h6>Fields</h6>{stage.fields.length?<ul>{stage.fields.map(field=><li key={field.key}>{field.label+' - '+field.type+' - '+(field.required?'Required':'Optional')}{field.type==='SELECT'&&<p>Choices: {(field.options||[]).map(option=>typeof option==='string'?option:option.label).join(', ')}</p>}</li>)}</ul>:<p>No fields.</p>}
  <h6>Checks</h6>{stage.checks.length?<ul>{stage.checks.map(check=><li key={check.key}>{check.label+' - '+(check.required?'Required':'Optional')}</li>)}</ul>:<p>No checks.</p>}
 </section>;
}
function TrackComparison({before,after}:{before:ProductionTrack;after:ProductionTrack}){
 return <article aria-label={before.label+' migration review'} className="ck-production-migration-track">
  <h4>{before.label}</h4>
  <dl className="ck-production-specs"><div><dt>Current revision</dt><dd>{before.revisionId}</dd></div><div><dt>Proposed revision</dt><dd>{after.revisionId}</dd></div></dl>
  <p>Ordered quantity retained: {before.orderedCount} units. Membership retained: {before.lineKeys.length} Sub Items.</p>
  <details><summary>Exact saved Sub Item keys</summary><ul>{before.lineKeys.map(key=><li key={key}><code>{key}</code></li>)}</ul></details>
  {before.stages.map((stage,index)=>{
   const proposed=after.stages[index];
   return <details key={stage.key} role="group" aria-label={before.label+' '+stage.title+' migration details'} className="ck-production-migration-stage">
    <summary>{stage.title} - {stage.status.replace(/_/g,' ')} - SLA {hours(stage.slaHours)} to {hours(proposed.slaHours)}</summary>
    {stage.status==='COMPLETED'&&<p>Completed work retained: {stage.title}. Saved data and approval metadata are unchanged.</p>}
    {stage.status==='ACTIVE'&&<><p>Active start retained: {stage.startedAt||'Not recorded'}</p><p>Active deadline retained: {stage.dueAt||'No deadline'}</p></>}
    <div className="ck-production-migration-comparison"><StageDefinition label="Current stage" stage={stage}/><StageDefinition label="Proposed stage" stage={proposed}/></div>
   </details>;
  })}
 </article>;
}
export function ProductionMigrationReview(){
 const [orderId,setOrderId]=useState(''),[preview,setPreview]=useState<UpgradePreview|null>(null),[busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState(''),[frozen,setFrozen]=useState(false);
 const generation=useRef(0),lock=useRef(false);useEffect(()=>()=>{generation.current++;},[]);
 const load=async()=>{
  if(lock.current||!orderId.trim())return;
  const id=orderId.trim(),request=++generation.current;lock.current=true;setBusy(true);setError('');setNotice('');setPreview(null);
  try{
   const {data}=await api.post<UpgradePreview>('/workflows/production-orders/'+encodeURIComponent(id)+'/migration/preview');
   if(request!==generation.current)return;
   if(data?.orderId!==id||typeof data.eligible!=='boolean'||!Array.isArray(data.blockers)||!data.blockers.every(text))throw new Error('Migration preview could not be read.');
   if(data.eligible&&!completePreview(data))throw new Error(incomplete);
   setPreview(data);setFrozen(false);
  }catch(e){if(request===generation.current)setError(workflowError(e));}
  finally{lock.current=false;if(request===generation.current)setBusy(false);}
 };
 const apply=async()=>{
  if(lock.current||frozen||!preview?.eligible||preview.blockers.length||!completePreview(preview))return;
  const captured=preview,request=generation.current;lock.current=true;setBusy(true);setError('');
  try{
   const {data}=await api.post('/workflows/production-orders/'+encodeURIComponent(captured.orderId)+'/migration/apply',{expectedVersion:captured.expectedVersion,requestId:crypto.randomUUID(),previewId:captured.previewId,targetRevisions:captured.targetRevisions});
   if(request!==generation.current)return;
   if(data?.orderId!==captured.orderId)throw new Error('Upgrade result could not be confirmed.');
   setPreview(null);setNotice('Reviewed production upgrade applied. Open the order to review its pinned tracks.');
  }catch(e){if(request===generation.current){setFrozen(true);setError(workflowError(e)+' '+(httpStatus(e)===409?'The order or preview changed.':'Upgrade outcome may be unconfirmed.')+' Review the order and request a fresh preview before applying again.');}}
  finally{lock.current=false;if(request===generation.current)setBusy(false);}
 };
 return <section aria-label="Production migration review"><h3>Review an existing order</h3>
  <p className="ck-wf-muted">Review the current and proposed revisions, controls, saved membership and date effect before applying an owner-validated upgrade.</p>
  <label className="field"><span>Existing order ID</span><input value={orderId} disabled={busy} onChange={event=>{generation.current++;setOrderId(event.target.value);setPreview(null);setError('');setNotice('');}}/></label>
  <button type="button" className="ck-btn ck-btn-ghost" disabled={busy||!orderId.trim()} onClick={()=>void load()}>Preview production upgrade</button>
  {error&&<p role="alert">{error}</p>}{notice&&<p role="status">{notice}</p>}
  {preview&&<><p>Order {preview.orderId} - {preview.eligible?'Ready for review':'Upgrade blocked'}</p>
   {preview.blockers.map((message,index)=><p role="alert" key={index}>{message}</p>)}
   <p>Estimated Completion: {preview.beforeEstimatedCompletionDate||'Unavailable'} to {preview.afterEstimatedCompletionDate||'Unavailable'}</p>
   {preview.eligible&&preview.tracks?.map(track=><TrackComparison key={track.key} before={track} after={preview.afterTracks!.find(item=>item.key===track.key)!}/>)}
   {preview.eligible&&!preview.blockers.length&&<><p className="ck-wf-muted">Completed work and saved data are retained. Review every proposed stage above; active start and deadline timestamps remain fixed.</p>
    <button type="button" className="ck-btn ck-btn-g" disabled={busy||frozen} onClick={()=>void apply()}>Apply reviewed production upgrade</button></>}
  </>}
 </section>;
}
