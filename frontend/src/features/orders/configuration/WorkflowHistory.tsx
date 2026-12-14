import {useEffect,useRef,useState} from 'react';
import {Modal} from '../../../components/Modal';
import './configuration.css';
import {workflowError} from '../shared/errors';
import {configurationApi,type MigrationHistory,type WorkflowDocument} from './api';
const record=(value:unknown):Record<string,unknown>=>value&&typeof value==='object'&&!Array.isArray(value)?value as Record<string,unknown>:{};
const stamp=(value:unknown)=>typeof value==='string'?new Date(value).toLocaleString():'Unknown time';
const value=(saved:unknown)=>saved===null?'None':typeof saved==='string'||typeof saved==='number'||typeof saved==='boolean'?String(saved):JSON.stringify(saved);

/** An archive is evidence of earlier data, never an editable current stage or a new approval. */
export function WorkflowHistory({orderId}:{orderId:string}){
 const [open,setOpen]=useState(false),[rows,setRows]=useState<MigrationHistory[]|null>(null),[error,setError]=useState(''),[retry,setRetry]=useState(0);const request=useRef(0);
 useEffect(()=>{setOpen(false);setRows(null);setError('');request.current++;},[orderId]);
 useEffect(()=>{if(!open)return;const generation=++request.current;setRows(null);setError('');configurationApi.history(orderId).then(history=>{if(request.current===generation)setRows(history);}).catch(e=>{if(request.current===generation)setError(workflowError(e));});return()=>{request.current++;};},[open,orderId,retry]);
 return <><div className="ck-wf-block-actions"><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" onClick={()=>setOpen(true)}>Workflow history</button></div>
  {open&&<Modal title="Workflow history" onClose={()=>setOpen(false)} footer={<button type="button" className="ck-btn ck-btn-ghost" onClick={()=>setOpen(false)}>Close history</button>}>
   <p>Read-only snapshots from before each migration. Earlier approvals retain their original signer and time; the current stage determines what must be approved now.</p>
   {error&&<p role="alert" className="ck-setup-error">{error} <button type="button" className="ck-btn ck-btn-ghost" onClick={()=>setRetry(old=>old+1)}>Retry history</button></p>}
   {!rows&&!error&&<p role="status">Loading workflow history...</p>}{rows?.length===0&&<p>No workflow migrations recorded.</p>}
   {rows?.map(history=>{const compiled=record(history.snapshot.sourceWorkflow),document=record(compiled.document) as Partial<WorkflowDocument>,steps=Array.isArray(history.snapshot.steps)?history.snapshot.steps:[];
    return <details key={history.previewId} className="ck-config-definition" open><summary><strong>{document.name??'Earlier workflow'}</strong> - before migration at {stamp(history.at)}</summary>
     <p className="ck-setup-muted">Migrated by user {history.actorId}. {steps.length} earlier stage records.</p>
     {steps.map((raw,index)=>{const row=record(raw),order=Number(row.step_order),stage=document.stages?.find(item=>item.spec.order===order),data=record(row.data),signOff=record(data.signOff),review=record(data.reviewRequest);return <section key={index} className="ck-config-definition"><h4>{stage?.spec.title??`Earlier step ${order}`}</h4><p>{String(row.status??'Unknown status').toLowerCase()} - started {stamp(row.started_at)} - due {stamp(row.due_at)}</p>
      <dl>{Object.entries(data).filter(([key])=>key!=='signOff'&&key!=='reviewRequest'&&!key.startsWith('_')).map(([key,saved])=>{const field=stage?.spec.fields[key],list=stage?.spec.checklists[key],shown=list&&Array.isArray(saved)?saved.map(index=>typeof index==='number'?list.items[index]??`Earlier check ${index+1}`:value(index)).join('; '):value(saved);return <div key={key}><dt>{field?.label??(list?'Checked items':`Earlier field (${key})`)}</dt><dd>{shown||'None'}</dd></div>;})}</dl>
      {Object.keys(signOff).length>0&&<p>Earlier approval by user {String(signOff.by??'unknown')} at {stamp(signOff.at)}{typeof signOff.comment==='string'?`: ${signOff.comment}`:''}</p>}
      {Object.keys(review).length>0&&<p>Earlier review requested by user {String(review.by??'unknown')} at {stamp(review.at)}</p>}
     </section>;})}
    </details>;
   })}
  </Modal>}
 </>;
}
