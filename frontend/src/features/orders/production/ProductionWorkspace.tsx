import {useEffect,useRef,useState} from 'react';
import {ArrowLeft,Check,Lock,RefreshCw} from 'lucide-react';
import {useAuth} from '../../../contexts/AuthContext';
import {useDraftDirty,useWorkspaceDraft} from '../../../pages/workspace/WorkspaceDrafts';
import {Modal} from '../../../components/Modal';
import {formatStamp} from '../shared/slaFormat';
import {httpStatus,workflowError} from '../shared/errors';
import {OrderPdfActions} from '../workflow/OrderDetailsActions';
import {QuotationPanel} from '../../catalog/quotation/QuotationPanel';
import {OrderBillingEnrollment} from '../workflow/OrderBillingEnrollment';
import {ProductionDesigns} from './ProductionDesigns';
import {ProductionVendors} from './ProductionVendors';
import {productionApi,type ProductionAction,type ProductionField,type ProductionOrder,type ProductionStage} from './api';
import './production.css';

function checklistLabel({key, label}: ProductionStage['checks'][number]): string {
  // Published profiles can still carry the automatically split labels from the first release.
  const generatedLabel = key.replace(/([a-z])([A-Z])/g, '$1 $2');
  if (label !== generatedLabel && label !== key) return label;
  if (key === 'schoolContextVerified') return 'School details verified';
  return generatedLabel.charAt(0).toUpperCase() + generatedLabel.slice(1).toLowerCase();
}

function stageMessage(message: string, stage: ProductionStage): string {
  const [key, ...words] = message.split(' ');
  const detail = words.join(' ');
  const check = stage.checks.find(item => item.key === key);
  if (check && detail === 'must be confirmed') return `Confirm “${checklistLabel(check)}”.`;
  const field = stage.fields.find(item => item.key === key);
  return field && detail ? `${field.label} ${detail}` : message;
}

function actionMessage(error: unknown, stage: ProductionStage): string {
  const message = workflowError(error);
  const parts = message.split('; ');
  const formatted = parts.map(part => stageMessage(part, stage));
  if (parts.every((part, index) => part === formatted[index])) return message;
  return formatted.map(part => /[.!?]$/.test(part) ? part : `${part}.`).join(' ');
}

const stageStatuses: Record<string, {label: string; tone: string}> = {
  ACTIVE: {label: 'In progress', tone: 'is-primary'},
  COMPLETED: {label: 'Completed', tone: 'is-success'},
  LOCKED: {label: 'Pending', tone: 'is-neutral'},
};

function stageStatus(status: string) {
  return stageStatuses[status] ?? {label: status.toLowerCase().replace(/_/g, ' '), tone: 'is-neutral'};
}

export function ProductionFieldControl({field,value,disabled,onChange}:{field:ProductionField;value:unknown;disabled?:boolean;onChange:(value:unknown)=>void}){
 if(field.type==='CHECKBOX')return <label className="ck-production-check"><input type="checkbox" checked={value===true} disabled={disabled} onChange={event=>onChange(event.target.checked)}/>{field.label}{field.required?' *':''}</label>;
 return <label className="field"><span>{field.label}{field.required?' *':''}</span>{field.type==='SELECT'?<select aria-label={field.label} value={String(value??'')} disabled={disabled} onChange={event=>onChange(event.target.value)}><option value="">Select...</option>{field.options?.map(option=>{const code=typeof option==='string'?option:option.value??option.code??option.label;return <option key={code} value={code}>{typeof option==='string'?option:option.label}</option>;})}</select>:<input aria-label={field.label} type={{TEXT:'text',URL:'url',DATE:'date',NUMBER:'number'}[field.type]} min={field.type==='NUMBER'?0:undefined} step={field.type==='NUMBER'?1:undefined} value={String(value??'')} disabled={disabled} onChange={event=>onChange(field.type==='NUMBER'&&event.target.value!==''?Number(event.target.value):event.target.value)}/>}</label>;
}
export function ProductionWorkspace({initial,onBack,onChanged,onUpdated,onViewQuote,viewQuoteLabel='View tie quote',backLabel='Back to orders'}:{initial:ProductionOrder;onBack:()=>void;onChanged?:()=>void;onUpdated?:(order:ProductionOrder)=>void;onViewQuote?:()=>void;/** The commercial record's name: a tie's quote, or a quotation category's quotation. */viewQuoteLabel?:string;backLabel?:string}){
 const {user}=useAuth();const osa=user?.role==='OPERATOR_SUPERADMIN';
 const [order,setOrder]=useState(initial),[trackKey,setTrackKey]=useState(initial.tracks[0].key),[stageKeys,setStageKeys]=useState<Record<string,string>>({});
 const [drafts,setDrafts]=useWorkspaceDraft<Record<string,{values:Record<string,unknown>;version:number}>>(`production.order:${initial.orderId}`,{}),[comments,setComments]=useState<Record<string,string>>({});
 const [busy,setBusy]=useState(false),[frozen,setFrozen]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState(''),[leaving,setLeaving]=useState(false);
 const [invoiceSent,setInvoiceSent]=useState(false);
 const lock=useRef(false),alive=useRef(true);useEffect(()=>{alive.current=true;return()=>{alive.current=false;};},[]);
 const dirty=Object.keys(drafts).length>0;const clearDirty=useDraftDirty(`production.order:${initial.orderId}`,dirty);useEffect(()=>{const guard=(event:BeforeUnloadEvent)=>{if(dirty||busy){event.preventDefault();event.returnValue='';}};window.addEventListener('beforeunload',guard);return()=>window.removeEventListener('beforeunload',guard);},[dirty,busy]);
 const track=order.tracks.find(item=>item.key===trackKey)||order.tracks[0];
 const stage=track.stages.find(item=>item.key===stageKeys[track.key])||track.stages.find(item=>item.key===track.currentStage)||track.stages[0];
 const key=`${track.key}:${stage.key}`,values=drafts[key]?.values??stage.data,comment=comments[key]??'';
 const refresh=async()=>{if(lock.current)return;lock.current=true;setBusy(true);setError('');try{const next=await productionApi.get(order.orderId);if(alive.current){setOrder(next);onUpdated?.(next);setDrafts({});setComments({});setFrozen(false);setNotice('Production refreshed. Review the latest saved values before continuing.');}}catch(e){if(alive.current)setError(workflowError(e));}finally{lock.current=false;if(alive.current)setBusy(false);}};
 const action=async(action:ProductionAction['action'])=>{if(lock.current||frozen)return;if(['REOPEN','REQUEST_CHANGES'].includes(action)&&!comment.trim()){setError('Enter a reason before reopening or requesting changes.');return;}lock.current=true;setBusy(true);setError('');setNotice('');const requestKey=key;
  try{const next=await productionApi.action(order.orderId,track.key,stage.key,{action,expectedVersion:drafts[key]?.version??stage.version,requestId:crypto.randomUUID(),values:Object.fromEntries(Object.entries(values).filter(([field])=>stage.fields.some(item=>item.key===field)||stage.checks.some(item=>item.key===field))),...(comment.trim()?{comment:comment.trim()}:{})});if(!alive.current)return;setOrder(next);onUpdated?.(next);setDrafts(old=>Object.fromEntries(Object.entries(old).filter(([k])=>k!==requestKey)));setComments(old=>({...old,[requestKey]:''}));setNotice('Stage saved.');onChanged?.();}
  catch(e){if(!alive.current)return;const status=httpStatus(e);if(status===409||status===428){setFrozen(true);setError(`${actionMessage(e,stage)} Refresh production and review the current stage before submitting again.`);}else if(!status||status>=500||status===408){setFrozen(true);setError('Action outcome is unconfirmed. Refresh production and review history before submitting another action.');}else setError(actionMessage(e,stage));}
  finally{lock.current=false;if(alive.current)setBusy(false);}
 };
 const change=(field:string,value:unknown)=>setDrafts(old=>({...old,[key]:{values:{...values,[field]:value},version:old[key]?.version??stage.version}}));
 const deniedByBilling=order.orderDetailsBilling&&stage.key==='ORDER_DETAILS'&&!invoiceSent;
 const disabled=busy||frozen;const canEdit=stage.canSave||stage.canComplete||(osa&&stage.canApprove);
 const status = stageStatus(stage.status);
 const isActive = stage.status === 'ACTIVE';
 const stageNumber = track.stages.indexOf(stage) + 1;
 const outstandingChecks = stage.checks.filter(check => check.required && values[check.key] !== true).length;
 const otherRequirements = stage.errors?.filter(message => !stage.checks.some(check => message === `${check.key} must be confirmed`)) ?? [];
 const selectStage = (stageKey: string) => setStageKeys(old => ({...old, [track.key]: stageKey}));

 return <div className="ck-wf ck-production">
  <header className="ck-production-heading">
   <button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={() => dirty ? setLeaving(true) : onBack()}>
    <ArrowLeft size={16} aria-hidden="true"/>{backLabel}
   </button>
   <button type="button" className="ck-btn ck-btn-ghost" disabled={busy}
    onClick={() => { if (!dirty || frozen || window.confirm('Discard unsaved production edits and refresh?')) void refresh(); }}>
    <RefreshCw size={16} aria-hidden="true"/>Refresh production
   </button>
  </header>

  <div className="ck-production-summary">
   <div className="ck-production-identification">
    <h2>{order.orderNumber || order.orderId} · {order.categoryCode}</h2>
    <p>{order.schoolName} · {order.orderedCount} {order.orderedCount === 1 ? 'unit' : 'units'}</p>
    {onViewQuote && <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={busy} onClick={onViewQuote}>{viewQuoteLabel}</button>}
   </div>
   <div className="ck-production-dates">
    <p><strong>Estimated Completion: {order.requiredByDate || order.estimatedCompletionDate || 'Unavailable'}</strong></p>
    <p className="ck-wf-muted">Placed {formatStamp(order.placedAt, order.timeZone)}</p>
   </div>
   <div className="ck-production-documents">
    <OrderPdfActions orderId={order.orderId} orderNumber={order.orderNumber} role={user?.role}/>
   </div>
  </div>

  {error && <p role="alert" className="ck-alert ck-alert-re">{error}</p>}
  {notice && <p role="status" className="ck-alert ck-alert-g">{notice}</p>}
  {order.tracks.length > 1 && (
   <div role="tablist" aria-label="Production tracks" className="ck-production-tabs">
    {order.tracks.map(item => <button type="button" role="tab" aria-selected={item.key === track.key} key={item.key} disabled={busy}
     onClick={() => {setTrackKey(item.key); setError('');}}>
     {item.label} · {item.completedStages}/{item.stages.length}
     {Object.keys(drafts).some(k => k.startsWith(`${item.key}:`)) ? ' · Unsaved' : ''}
    </button>)}
   </div>
  )}

  <div className="ck-production-layout">
   <nav aria-label={`${track.label} stages`} className="ck-production-nav">
    <div className="ck-production-progress">
     <strong>Production stages</strong>
     <span>{track.completedStages} of {track.stages.length} complete</span>
     <progress aria-label="Production progress" value={track.completedStages} max={track.stages.length}/>
    </div>
    <ol className="ck-production-stage-list">
     {track.stages.map((item, index) => (
      <li key={item.key}>
       <button type="button" className="ck-production-nav-button" aria-pressed={stage.key === item.key}
        aria-current={item.status === 'ACTIVE' ? 'step' : undefined} disabled={busy} onClick={() => selectStage(item.key)}>
        <span className="ck-production-stage-number" aria-hidden="true">
         {item.status === 'COMPLETED' ? <Check size={14}/> : index + 1}
        </span>
        <span className="ck-production-stage-caption"><strong>{item.title}</strong><span>{stageStatus(item.status).label}</span></span>
        {item.status === 'LOCKED' && <Lock className="ck-production-stage-lock" size={13} aria-hidden="true"/>}
       </button>
      </li>
     ))}
    </ol>
    <label className="ck-production-stage-select">
     <span>View stage</span>
     <select value={stage.key} disabled={busy} onChange={event => selectStage(event.target.value)}>
      {track.stages.map((item, index) => <option key={item.key} value={item.key}>{index + 1}. {item.title} · {stageStatus(item.status).label}</option>)}
     </select>
    </label>
   </nav>

   <section aria-label={stage.title} className="ck-production-stage">
    <header className="ck-production-stage-heading">
     <div>
      <p className="ck-wf-muted">Stage {stageNumber} of {track.stages.length}</p>
      <h3>{stage.title}</h3>
     </div>
     <span className={`ck-wf-badge ${status.tone}`}>{status.label}</span>
     <p className="ck-production-stage-meta">
      <span>{stage.slaHours == null ? 'No timer' : `${stage.slaHours} ${stage.slaHours === 1 ? 'hour' : 'hours'} SLA`}</span>
      {stage.dueAt && <span>Due {formatStamp(stage.dueAt, order.timeZone)}</span>}
      <span>{track.orderedCount} {track.orderedCount === 1 ? 'unit' : 'units'}</span>
      {track.assigneeUserId && <span>Assigned to #{track.assigneeUserId}</span>}
     </p>
    </header>

    <div className="ck-production-stage-content">
     {isActive && otherRequirements.length > 0 && <div className="ck-production-requirements">
      <strong>Required before completion</strong>
      <ul>{otherRequirements.map((message, i) => <li key={i}>{stageMessage(message, stage)}</li>)}</ul>
     </div>}
     {stage.fields.length > 0 && <div className="ck-product-fields">
      {stage.fields.map(field => field.key === 'vendorIds'
       ? <ProductionVendors key={field.key} value={values[field.key]} disabled={disabled || !canEdit} onChange={value => change(field.key, value)}/>
       : <ProductionFieldControl key={field.key} field={field} value={values[field.key]} disabled={disabled || !canEdit} onChange={value => change(field.key, value)}/>)}
     </div>}
     {stage.checks.length > 0 && (
      <fieldset className="ck-production-checklist">
       <legend>Stage checklist</legend>
       {isActive && <p className="ck-production-checklist-count" role="status">
        {outstandingChecks === 0 ? 'Required checks complete' : `${outstandingChecks} required ${outstandingChecks === 1 ? 'check' : 'checks'} remaining`}
       </p>}
       <div className="ck-production-checks">
        {stage.checks.map(check => <label key={check.key}>
         <input type="checkbox" checked={values[check.key] === true} disabled={disabled || !canEdit} onChange={event => change(check.key, event.target.checked)}/>
         <span>{checklistLabel(check)}{check.required && <span className="ck-sr-only"> (required)</span>}</span>
        </label>)}
       </div>
      </fieldset>
     )}
     {order.orderDetailsBilling && stage.key === 'ORDER_DETAILS' && <QuotationPanel orderId={order.orderId} categoryCode={order.categoryCode}
      orderDetailsBilling onInvoiceSent={setInvoiceSent} headingLevel={4} onChanged={onChanged}/>}
     {osa && order.orderDetailsBilling === false && stage.key === 'ORDER_DETAILS' && isActive
      && <OrderBillingEnrollment orderId={order.orderId} disabled={disabled || dirty} onEnrolled={() => void refresh()}/>}
     {(canEdit || osa && stage.canReopen) && <label className="field ck-production-comment">
      <span>Stage comment / reason</span>
      <textarea rows={3} value={comment} maxLength={1000} disabled={disabled} onChange={event => {
       setComments(old => ({...old, [key]: event.target.value}));
       setDrafts(old => ({...old, [key]: old[key] ?? {values, version: stage.version}}));
      }}/>
     </label>}
    </div>

    <footer className="ck-production-stage-footer">
     {isActive && deniedByBilling && <p className="ck-wf-muted">Record the invoice PDF as sent in WhatsApp before completing Order Details.</p>}
     <div className="ck-production-actions">
      {!track.assigneeUserId && ['OPERATIONS', 'OPERATOR_SUPERADMIN'].includes(user?.role || '')
       && <button type="button" className="ck-btn ck-btn-ghost" disabled={disabled} onClick={() => void action('CLAIM')}>Assign to me</button>}
      {osa && stage.canReopen && <button type="button" className="ck-btn ck-btn-ghost" disabled={disabled} onClick={() => void action('REOPEN')}>Reopen stage</button>}
      <div className="ck-production-primary-actions">
       {stage.canSave && <button type="button" className="ck-btn ck-btn-ghost" disabled={disabled} onClick={() => void action('SAVE')}>Save stage</button>}
       {stage.canComplete && <button type="button" className="ck-btn ck-btn-g" disabled={disabled || deniedByBilling} onClick={() => void action('COMPLETE')}>Complete stage</button>}
       {osa && stage.canApprove && <>
        <button type="button" className="ck-btn ck-btn-ghost" disabled={disabled} onClick={() => void action('REQUEST_CHANGES')}>Request changes</button>
        <button type="button" className="ck-btn ck-btn-g" disabled={disabled || deniedByBilling} onClick={() => void action('APPROVE')}>Approve</button>
       </>}
      </div>
     </div>
    </footer>
   </section>
  </div>
  <ProductionDesigns order={order} track={track} onChanged={refresh}/>
  <section aria-label="Production history"><h3>Production history</h3>{!order.history.length?<p>No activity yet.</p>:<ol>{[...order.history].reverse().map(item=><li key={item.id}><strong>{item.trackKey} · {item.stageKey} · {item.action.replace(/_/g,' ')}</strong><p className="ck-wf-muted">User #{item.actorUserId} · {formatStamp(item.at,order.timeZone)}</p>{item.details!=null&&<p>{typeof item.details==='string'?item.details:JSON.stringify(item.details)}</p>}</li>)}</ol>}</section>
  {leaving&&<Modal title="Discard unsaved production edits?" onClose={()=>setLeaving(false)} footer={<><button type="button" className="ck-btn ck-btn-ghost" onClick={()=>setLeaving(false)}>Keep editing</button><button type="button" className="ck-btn ck-btn-re" onClick={()=>{setDrafts({});clearDirty();onBack();}}>Discard changes</button></>}><p>Each track retains its own unsaved edits until saved or discarded.</p></Modal>}
 </div>;
}
