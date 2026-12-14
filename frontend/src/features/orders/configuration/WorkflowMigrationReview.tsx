import {useEffect,useRef,useState} from 'react';
import {Modal} from '../../../components/Modal';
import {useAuth} from '../../../contexts/AuthContext';
import {httpStatus,workflowError} from '../shared/errors';
import {approvalLabel} from './model';
import {configurationApi,type MigrationCandidates,type MigrationPreview,type MigrationReceipt,type WorkflowDocument,type WorkflowRevision,type WorkflowScope} from './api';

type Pending={previewId:string;targetRevisionId:string;scope:WorkflowScope;startedAt:string};
const date=(value:string|null)=>value?new Date(value).toLocaleString():'None';

export function WorkflowMigrationReview({target,onClose}:{target:WorkflowRevision;onClose:()=>void}){
 const {user}=useAuth(),storageKey=`workflow-migration:${user?.userId}`;
 const [pending,setPending]=useState<Pending|null>(()=>{try{const value=JSON.parse(sessionStorage.getItem(storageKey)??'null');return value&&typeof value.previewId==='string'?value:null;}catch{return null;}});
 const [candidates,setCandidates]=useState<MigrationCandidates|null>(null),[offset,setOffset]=useState(0),[selection,setSelection]=useState<Record<string,string>>({}),[preview,setPreview]=useState<MigrationPreview|null>(null);
 const [sources,setSources]=useState<Record<string,WorkflowRevision>|null>(null),[reviewed,setReviewed]=useState(false),[receipt,setReceipt]=useState<MigrationReceipt|null>(null),[busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState(''),[invalid,setInvalid]=useState(false),[now,setNow]=useState(Date.now());
 const alive=useRef(true),read=useRef(0);
 useEffect(()=>{alive.current=true;const timer=window.setInterval(()=>setNow(Date.now()),1000);return()=>{alive.current=false;read.current++;window.clearInterval(timer);};},[]);
 useEffect(()=>{if(pending){void reconcile(pending);return;}const request=++read.current;setCandidates(null);setError('');configurationApi.candidates(target.id,offset).then(rows=>{if(alive.current&&read.current===request)setCandidates(rows);}).catch(e=>{if(alive.current&&read.current===request)setError(workflowError(e));});},[target.id,offset]);
 async function reconcile(marker:Pending){
  setBusy(true);setError('');try{const result=await configurationApi.migrationReceipt(marker.previewId);if(!alive.current)return;
   if(result.status==='APPLIED'&&result.receipt){setReceipt(result.receipt);setNotice(`Migration confirmed for ${result.receipt.orders.length} order${result.receipt.orders.length===1?'':'s'}.`);sessionStorage.removeItem(storageKey);setPending(null);}
   else setNotice('The migration result is not confirmed. It may still be running. Check its result or explicitly retry the same reviewed operation.');
  }catch(e){if(alive.current)setError(`The migration result could not be checked. ${workflowError(e)}`);}finally{if(alive.current)setBusy(false);}
 }
 async function buildPreview(){if(busy||pending)return;setBusy(true);setError('');setReviewed(false);setPreview(null);setSources(null);setInvalid(false);
  try{const result=await configurationApi.previewMigration(target.id,Object.keys(selection));if(!alive.current)return;setPreview(result);
   const ids=[...new Set(result.orders.map(row=>row.sourceRevisionId))];const revisions=await Promise.all(ids.map(id=>configurationApi.revision(id)));if(alive.current)setSources(Object.fromEntries(revisions.map(row=>[row.id,row])));
  }catch(e){if(alive.current)setError(workflowError(e));}finally{if(alive.current)setBusy(false);}
 }
 async function apply(id:string){if(busy)return;const marker=pending??{previewId:id,targetRevisionId:target.id,scope:target.scope,startedAt:new Date().toISOString()};
  // Save before sending, so an interrupted response is recoverable after closing the screen.
  try{sessionStorage.setItem(storageKey,JSON.stringify(marker));}catch{setError('Cannot save migration recovery information in this browser. Enable session storage before applying.');return;}
  setPending(marker);setBusy(true);setError('');setNotice('');
  try{const result=await configurationApi.applyMigration(id);if(alive.current){setReceipt(result);setNotice(`Migration confirmed for ${result.orders.length} order${result.orders.length===1?'':'s'}.`);setPending(null);sessionStorage.removeItem(storageKey);}}
  catch(e){if(!alive.current)return;const status=httpStatus(e);if(status&&status>=400&&status<500){setError(workflowError(e));setInvalid(true);setPending(null);sessionStorage.removeItem(storageKey);}else{setNotice('The apply response was interrupted. Checking the saved receipt...');await reconcile(marker);}}
  finally{if(alive.current)setBusy(false);}
 }
 const expired=!!preview&&now>=Date.parse(preview.expiresAt),blocked=!!preview?.orders.some(row=>row.plan.blockers.length>0||!row.projection||!Array.isArray(row.callbacks)),count=Object.keys(selection).length;
 const canApply=!!preview&&!!sources&&reviewed&&!expired&&!blocked&&!invalid&&!busy&&!pending&&!receipt;
 return <Modal title="Review order migration" disabled={busy} onClose={onClose} subtitle={`${target.compiled.document.name} - version ${target.revisionNumber}`} footer={<button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={onClose}>Close migration review</button>}>
  <div className="ck-config-workspace">
   <p>Choose up to 25 open orders. Review their changes before applying this published version. Active start times, deadlines and assignees are preserved.</p>
   {error&&<p role="alert" className="ck-setup-error">{error}</p>}{notice&&<p role="status" className="ck-setup-notice">{notice}</p>}
   {pending&&<section className="ck-config-definition"><h3>Migration result needs checking</h3><p>A reviewed migration for {pending.scope.categoryCode} was sent at {date(pending.startedAt)}. A pending receipt does not prove it failed.</p><div className="ck-config-buttons"><button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={()=>void reconcile(pending)}>Check migration result</button><button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={()=>void apply(pending.previewId)}>Retry same reviewed operation</button></div></section>}
   {!pending&&!receipt&&<>
    {!candidates&&!error&&<p role="status">Loading open orders...</p>}
    {candidates&&<><div className="ck-table-wrap"><table className="ck-table"><caption>Open orders eligible for review</caption><thead><tr><th>Select</th><th>Order</th><th>School</th><th>Current stage</th></tr></thead><tbody>{candidates.orders.map(row=><tr key={row.orderId}><td><input type="checkbox" aria-label={`Select ${row.orderNumber??row.orderId} at ${row.schoolName??row.schoolId}`} checked={!!selection[row.orderId]} disabled={busy||count>=25&&!selection[row.orderId]} onChange={event=>{setSelection(old=>{const next={...old};if(event.target.checked)next[row.orderId]=row.orderNumber??row.orderId;else delete next[row.orderId];return next;});setPreview(null);setReviewed(false);}}/></td><td>{row.orderNumber??row.orderId}</td><td>{row.schoolName??`School ${row.schoolId}`}</td><td>{row.currentTitle??`Step ${row.currentStep}`}</td></tr>)}</tbody></table></div>
     {candidates.total===0&&<p>No open orders are available for this migration.</p>}
     <div className="ck-config-toolbar"><span>{count}/25 selected - {candidates.total} available</span><div className="ck-config-buttons"><button type="button" className="ck-btn ck-btn-ghost" disabled={busy||offset===0} onClick={()=>setOffset(value=>Math.max(0,value-25))}>Previous orders</button><button type="button" className="ck-btn ck-btn-ghost" disabled={busy||offset+25>=candidates.total} onClick={()=>setOffset(value=>value+25)}>Next orders</button><button type="button" className="ck-btn ck-btn-g" disabled={busy||count===0} onClick={()=>void buildPreview()}>Preview selected orders</button></div></div>
    </>}
    {preview&&<section className="ck-config-migration-preview"><h3>Review changes</h3><p>Preview expires at {date(preview.expiresAt)}. {expired?'This preview has expired. Refresh it before applying.':''}</p>
     {preview.orders.map(order=><article key={order.orderId} className="ck-config-definition"><h4>{selection[order.orderId]??order.orderId} - {order.sourceName} to version {target.revisionNumber}</h4>
      {order.plan.blockers.length>0&&<div role="alert"><strong>Migration blocked</strong><ul>{order.plan.blockers.map(reason=><li key={reason}>{reason}</li>)}</ul></div>}
      {order.projection?<p>Resulting order status: {order.projection.stepTitle} - step {order.projection.stepOrder} of {order.projection.totalSteps}, {order.projection.completedSteps} completed.</p>:<p role="alert">Status projection is missing. Refresh this preview.</p>}
      {Array.isArray(order.callbacks)?order.callbacks.length>0?<div className="ck-table-wrap"><table className="ck-table"><caption>Open callback mapping</caption><thead><tr><th>Contact</th><th>Current stage</th><th>New stage</th><th>Due (unchanged)</th></tr></thead><tbody>{order.callbacks.map(call=><tr key={call.callId}><td>{call.contact}</td><td>{call.fromStep}. {call.fromTitle}</td><td>{call.toStep===null?'Removed - blocked':`${call.toStep}. ${call.toTitle}`}</td><td>{date(call.dueAt)}</td></tr>)}</tbody></table></div>:<p>No open callbacks.</p>:<p role="alert">Callback mapping is missing. Refresh this preview.</p>}
      <ul>{order.plan.changes.map((change,index)=><li key={index}>{change.title}: {change.kind.toLowerCase().replace(/_/g,' ')}{change.fromStep!==null&&change.toStep!==null&&change.fromStep!==change.toStep?` (step ${change.fromStep} to ${change.toStep})`:''}</li>)}</ul>
      {sources?.[order.sourceRevisionId]&&<DefinitionChanges before={sources[order.sourceRevisionId].compiled.document} after={target.compiled.document}/>}
      {order.plan.stages.map(stage=>{const definition=target.compiled.document.stages.find(row=>row.key===stage.stageKey);return <div key={stage.stageKey}><strong>{definition?.spec.title??`Step ${stage.row.stepOrder}`}</strong>{stage.row.status==='ACTIVE'&&<p>Active - assigned {stage.row.assigneeUserId===null?'to nobody':`to user ${stage.row.assigneeUserId}`} - started {date(stage.row.startedAt)} - due {date(stage.row.dueAt)}</p>}{stage.approvalRetained&&<p>Existing approval retained with its original signer and time.</p>}{stage.approvalInvalidated&&<p>Existing approval cleared; a new decision is required.</p>}{stage.unmetRequirements.length>0&&<p>Still required: {stage.unmetRequirements.map(key=>key==='SIGNED_OFF'?'Approval':definition?.spec.fields[key]?.label??(definition?.spec.checklists[key]?'Checklist checks':key)).join(', ')}</p>}</div>;})}
     </article>)}
     {!sources&&<p>Source workflow details must load before applying. Refresh the preview if they could not be read.</p>}
     <label className="ck-config-check"><input type="checkbox" checked={reviewed} disabled={busy} onChange={event=>setReviewed(event.target.checked)}/>I reviewed every selected order, its stage, fields, checklists, approvals and blockers.</label>
     <div className="ck-config-buttons"><button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={()=>void buildPreview()}>Refresh migration preview</button><button type="button" className="ck-btn ck-btn-g" disabled={!canApply} onClick={()=>void apply(preview.id)}>Apply reviewed migration</button></div>
    </section>}
   </>}
   {receipt&&<p>The applied orders retain their earlier workflow data in Workflow history.</p>}
  </div>
 </Modal>;
}

function DefinitionChanges({before,after}:{before:WorkflowDocument;after:WorkflowDocument}){
 const changes:string[]=[];
 for(const old of before.stages){const next=after.stages.find(stage=>stage.key===old.key);if(!next){changes.push(`Removed stage: ${old.spec.title}`);continue;}
  for(const key of new Set([...old.fieldOrder,...next.fieldOrder]))if(JSON.stringify(old.spec.fields[key])!==JSON.stringify(next.spec.fields[key])||old.requiredFields.includes(key)!==next.requiredFields.includes(key))changes.push(`${next.spec.title}: ${old.spec.fields[key]?next.spec.fields[key]?'changed':'removed':'added'} field ${next.spec.fields[key]?.label??old.spec.fields[key].label}`);
  for(const key of new Set([...old.checklistOrder,...next.checklistOrder]))if(JSON.stringify(old.spec.checklists[key])!==JSON.stringify(next.spec.checklists[key])||JSON.stringify(old.checklistItemKeys[key])!==JSON.stringify(next.checklistItemKeys[key]))changes.push(`${next.spec.title}: checklist changed (${(next.spec.checklists[key]??old.spec.checklists[key]).items.join('; ')})`);
  if(JSON.stringify(old.approval)!==JSON.stringify(next.approval))changes.push(`${next.spec.title}: approval rule changed to ${next.approval?approvalLabel(next.approval.approverRole):'no configurable approval'}`);
 }
 for(const stage of after.stages.filter(next=>!before.stages.some(old=>old.key===next.key))){
  const fields=stage.fieldOrder.map(key=>`${stage.spec.fields[key].label}${stage.requiredFields.includes(key)?' (required)':''}`);
  const checks=stage.checklistOrder.flatMap(key=>stage.spec.checklists[key].items);
  changes.push(`Added stage ${stage.spec.title}${fields.length?`; fields: ${fields.join(', ')}`:''}${checks.length?`; checks: ${checks.join('; ')}`:''}${stage.approval?`; approval: ${approvalLabel(stage.approval.approverRole)}${stage.approval.commentRequired?' with comment':''}`:''}`);
 }
 return changes.length>0?<details open><summary>Field, checklist and approval changes</summary><ul>{changes.map((change,index)=><li key={index}>{change}</li>)}</ul></details>:<p className="ck-setup-muted">Existing field, checklist and approval definitions are unchanged.</p>;
}
