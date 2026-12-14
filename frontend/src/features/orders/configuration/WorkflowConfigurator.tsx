import {useCallback,useEffect,useRef,useState} from 'react';
import {ArrowDown,ArrowUp,Plus,Trash2} from 'lucide-react';
import {useDraftDirty,useWorkspaceDraft} from '../../../pages/workspace/WorkspaceDrafts';
import {Modal} from '../../../components/Modal';
import {useAuth} from '../../../contexts/AuthContext';
import {workflowError,httpStatus} from '../shared/errors';
import {configurationApi,scopeKey,type CompiledWorkflow,type WorkflowDocument,type WorkflowDraft,type WorkflowPalette,type WorkflowRevision,type WorkflowScope} from './api';
import {moveStage,newStage,orderedDocument} from './model';
import {WorkflowStageEditor} from './WorkflowStageEditor';
import {WorkflowMigrationReview} from './WorkflowMigrationReview';
import {WorkflowDraftPreview} from './WorkflowDraftPreview';
import './configuration.css';

type Creation={id:string;scope:WorkflowScope;name:string;copyId:string|null;minimum:boolean};
type Category=Awaited<ReturnType<typeof configurationApi.categories>>[number];
const FAMILIES:ReadonlyArray<[WorkflowScope['definitionId'],string]>=[['NOTEBOOK_ORDER_TRACKER','Notebook'],['FLIER_ORDER_WORKFLOW','Flier'],['FLEX_ORDER_WORKFLOW','Flex'],['BILL_BOOK_ORDER_WORKFLOW','Bill book'],['GENERAL_ITEM_ORDER_WORKFLOW','General item']];
const KNOWN_FAMILIES:Record<string,WorkflowScope['definitionId']>={NOTEBOOKS:'NOTEBOOK_ORDER_TRACKER',FLIERS:'FLIER_ORDER_WORKFLOW',FLEX:'FLEX_ORDER_WORKFLOW',BILL_BOOKS:'BILL_BOOK_ORDER_WORKFLOW',BILLBOOKS:'BILL_BOOK_ORDER_WORKFLOW',...Object.fromEntries(['CERTIFICATES','FLUTE_BOARDS','REPORT_CARDS','BROCHURES','BELTS','STANDEES','TIES'].map(code=>[code,'GENERAL_ITEM_ORDER_WORKFLOW' as const]))};
const defaultFamily=(code:string):WorkflowScope['definitionId']=>KNOWN_FAMILIES[code]??'GENERAL_ITEM_ORDER_WORKFLOW';

export function WorkflowConfigurator({onBlockingChange,onBusyChange,onRegisterDiscard}:{onBlockingChange?:(blocked:boolean)=>void;onBusyChange?:(busy:boolean)=>void;onRegisterDiscard?:(action:(()=>void)|null)=>void}){
 const [categories,setCategories]=useState<Category[]|null>(null),[category,setCategory]=useWorkspaceDraft<Category|null>('workflow.configuration.category',null);
 const [family,setFamily]=useWorkspaceDraft<WorkflowScope['definitionId']>('workflow.configuration.family','GENERAL_ITEM_ORDER_WORKFLOW'),[customised,setCustomised]=useWorkspaceDraft('workflow.configuration.customised',true);
 const [error,setError]=useState(''),[retry,setRetry]=useState(0),[blocked,setBlocked]=useState(false),[pending,setPending]=useState<(()=>void)|null>(null),[working,setWorking]=useState(false);
 const discard=useRef<(()=>void)|null>(null);const registerDiscard=useCallback((action:(()=>void)|null)=>{discard.current=action;},[]);
 useEffect(()=>{onRegisterDiscard?.(()=>discard.current?.());return()=>onRegisterDiscard?.(null);},[onRegisterDiscard]);
 useEffect(()=>{let current=true;configurationApi.categories().then(rows=>{if(!current)return;setCategories(rows);setError('');if(!category&&rows[0]){setCategory(rows[0]);setFamily(rows[0].workflowDefinition??defaultFamily(rows[0].code));}}).catch(e=>{if(current)setError(workflowError(e));});return()=>{current=false;};},[retry]);
 useEffect(()=>{onBlockingChange?.(blocked);return()=>onBlockingChange?.(false);},[blocked,onBlockingChange]);
 useEffect(()=>{onBusyChange?.(working);return()=>onBusyChange?.(false);},[working,onBusyChange]);
 const guard=(action:()=>void)=>{if(working)return;if(blocked)setPending(()=>action);else action();};
 const scope:WorkflowScope|null=category?{definitionId:family,categoryCode:category.code,customised:family==='NOTEBOOK_ORDER_TRACKER'?customised:null}:null;
 return <section className="ck-config" aria-label="Configure workflows">
  <header><h2>Configure workflows</h2><p className="ck-setup-muted">Build a workflow for each category. Published versions apply to new orders; move existing open orders only after reviewing a migration preview.</p></header>
  {error&&<div role="alert" className="ck-setup-error">{error} <button type="button" className="ck-btn ck-btn-ghost" onClick={()=>setRetry(value=>value+1)}>Retry categories</button></div>}
  {!categories&&!error&&<p role="status">Loading categories...</p>}
  {categories?.length===0&&<p>No product categories found.</p>}
  {category&&<div className="ck-setup-fields ck-config-scope">
   <label className="field">Category<select value={category.code} disabled={working} onChange={event=>{const next=categories?.find(row=>row.code===event.target.value);if(next)guard(()=>{setBlocked(false);setCategory(next);setFamily(next.workflowDefinition??defaultFamily(next.code));});}}>{categories?.map(row=><option key={row.code} value={row.code}>{row.label}{row.active?'':' (inactive)'}</option>)}</select></label>
   <label className="field">Workflow family<select value={family} disabled={working||!!category.workflowDefinition||!!KNOWN_FAMILIES[category.code]} onChange={event=>{const next=event.target.value as WorkflowScope['definitionId'];guard(()=>{setBlocked(false);setFamily(next);});}}>{FAMILIES.map(([value,label])=><option key={value} value={value}>{label}</option>)}</select></label>
   {family==='NOTEBOOK_ORDER_TRACKER'&&<label className="field">Notebook variant<select value={String(customised)} disabled={working} onChange={event=>{const next=event.target.value==='true';guard(()=>{setBlocked(false);setCustomised(next);});}}><option value="true">Customised</option><option value="false">Non-customised</option></select></label>}
  </div>}
  {scope&&category&&<ScopeEditor key={scopeKey(scope)} scope={scope} category={category} categories={categories??[]} onBlockingChange={setBlocked} onBusyChange={setWorking} onRegisterDiscard={registerDiscard} onCategoryAssigned={row=>{setCategory(row);setCategories(rows=>rows?.map(old=>old.code===row.code?row:old)??null);}}/>}
  {pending&&<DiscardDialog onKeep={()=>setPending(null)} onDiscard={()=>{const action=pending;setPending(null);discard.current?.();action();}}/>}
 </section>;
}

function DiscardDialog({onKeep,onDiscard}:{onKeep:()=>void;onDiscard:()=>void}){
 return <Modal title="Discard unsaved changes?" onClose={onKeep} footer={<><button className="ck-btn ck-btn-ghost" onClick={onKeep}>Keep editing</button><button className="ck-btn ck-btn-re" onClick={onDiscard}>Discard changes</button></>}><p>Your current draft edits have not been saved. Discard them to change this selection.</p></Modal>;
}

function ScopeEditor({scope,category,categories,onBlockingChange,onBusyChange,onRegisterDiscard,onCategoryAssigned}:{scope:WorkflowScope;category:Category;categories:Category[];onBlockingChange:(value:boolean)=>void;onBusyChange:(value:boolean)=>void;onRegisterDiscard:(action:(()=>void)|null)=>void;onCategoryAssigned:(category:Category)=>void}){
 const {user}=useAuth(),creationKey=`workflow-creation:${user?.userId}:${scopeKey(scope)}`;
 const [creation,setCreation]=useState<Creation|null>(()=>{try{const value=JSON.parse(sessionStorage.getItem(creationKey)??'null');return value&&typeof value.id==='string'&&scopeKey(value.scope)===scopeKey(scope)?value:null;}catch{return null;}});
 const [activationUnknown,setActivationUnknown]=useState(false);
 const draftKey=`workflow.configuration.editor:${scopeKey(scope)}`;
 const [editing,setEditing]=useWorkspaceDraft<{draft:WorkflowDraft|null;document:WorkflowDocument|null;dirty:boolean}>(draftKey,{draft:null,document:null,dirty:false});
 const {draft,document,dirty}=editing;
 const setDraft=useCallback((value:WorkflowDraft)=>setEditing(old=>({...old,draft:value})),[setEditing]);
 const setDocument=useCallback((value:WorkflowDocument)=>setEditing(old=>({...old,document:value})),[setEditing]);
 const setDirty=useCallback((value:boolean)=>setEditing(old=>({...old,dirty:value})),[setEditing]);
 const clearDirty=useDraftDirty(draftKey,dirty);
 useEffect(()=>{onRegisterDiscard(()=>{setDirty(false);clearDirty();});return()=>onRegisterDiscard(null);},[onRegisterDiscard,setDirty]);
 const [drafts,setDrafts]=useState<WorkflowDraft[]|null>(null),[palette,setPalette]=useState<WorkflowPalette|null>(null);
 const [versions,setVersions]=useState<WorkflowRevision[]>([]),[busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState('');
 const [selected,setSelected]=useState(''),[compiled,setCompiled]=useState<CompiledWorkflow|null>(null),[showPreview,setShowPreview]=useState(false),[confirmPublish,setConfirmPublish]=useState(false),[pending,setPending]=useState<(()=>void)|null>(null);
 const [migration,setMigration]=useState<WorkflowRevision|null>(null);
 const [newName,setNewName]=useState(''),[copyId,setCopyId]=useState(''),[minimum,setMinimum]=useState(false),[minimumAvailable,setMinimumAvailable]=useState(false),[optional,setOptional]=useState(''),[mustReload,setMustReload]=useState(false);
 const [copyCategory,setCopyCategory]=useState(scope.categoryCode),[copyVersions,setCopyVersions]=useState<WorkflowRevision[]>([]),[copyBusy,setCopyBusy]=useState(false),[copyError,setCopyError]=useState(''),[copyRetry,setCopyRetry]=useState(0);
 const [orderCode,setOrderCode]=useState(category.orderCode??''),[itemNoun,setItemNoun]=useState(category.itemNoun??'');
 const request=useRef(0),alive=useRef(true);
 useEffect(()=>{alive.current=true;return()=>{alive.current=false;request.current++;};},[]);
 useEffect(()=>{onBlockingChange(dirty||busy);},[dirty,busy,onBlockingChange]);
 useEffect(()=>{onBusyChange(busy);},[busy,onBusyChange]);
 useEffect(()=>{const listener=(event:BeforeUnloadEvent)=>{if(dirty||busy){event.preventDefault();event.returnValue='';}};window.addEventListener('beforeunload',listener);return()=>window.removeEventListener('beforeunload',listener);},[dirty,busy]);
 async function open(id:string,keepLocal=false){
  const recovered=keepLocal&&editing.dirty&&editing.draft?.id===id?editing:null;
  const generation=++request.current;setBusy(true);setError('');
  try{const row=await configurationApi.draft(id);const [choices,history]=await Promise.all([configurationApi.palette(scope,row.protection),configurationApi.versions(id)]);
   if(!alive.current||generation!==request.current)return;if(!recovered){setDraft(row);setDocument(row.document);setDirty(false);}else setNotice('Recovered unsaved edits. Saving will check the original draft version.');setPalette(choices);setVersions(history);setSelected((recovered?.document??row.document).stages[0]?.key??'');setCompiled(null);setMustReload(false);
  }catch(e){if(alive.current&&generation===request.current)setError(workflowError(e));}finally{if(alive.current&&generation===request.current)setBusy(false);}
 }
 async function load(){
  const generation=++request.current;setBusy(true);setError('');
  try{const rows=await configurationApi.list(scope);if(!alive.current||generation!==request.current)return;setDrafts(rows);if(draft&&rows.some(row=>row.id===draft.id))await open(draft.id,true);else if(rows[0])await open(rows[0].id);else setBusy(false);}
  catch(e){if(alive.current&&generation===request.current){setError(workflowError(e));setBusy(false);}}
 }
 useEffect(()=>{void load();if(!category.workflowDefinition)configurationApi.palette(scope,'MINIMUM').then(()=>{if(alive.current)setMinimumAvailable(true);}).catch(e=>{if(alive.current&&httpStatus(e)!==400)setError(workflowError(e));});},[]);
 useEffect(()=>{
  setCopyId('');setCopyError('');if(copyCategory===scope.categoryCode){setCopyVersions(versions);setCopyBusy(false);return;}
  let current=true;setCopyBusy(true);setCopyVersions([]);const from={...scope,categoryCode:copyCategory};
  configurationApi.list(from).then(rows=>Promise.all(rows.map(row=>configurationApi.versions(row.id)))).then(history=>{if(current)setCopyVersions(history.flat());}).catch(e=>{if(current)setCopyError(workflowError(e));}).finally(()=>{if(current)setCopyBusy(false);});return()=>{current=false;};
 },[copyCategory,copyRetry,versions]);
 const guard=(action:()=>void)=>{if(busy)return;if(dirty)setPending(()=>action);else action();};
 const edit=(next:WorkflowDocument)=>{setDocument(orderedDocument(next));setDirty(true);setCompiled(null);setNotice('');};
 const perform=async(action:()=>Promise<void>)=>{if(busy)return;setBusy(true);setError('');try{await action();}catch(e){if(alive.current)setError(workflowError(e));}finally{if(alive.current)setBusy(false);}};
 const finishCreation=async(row:WorkflowDraft)=>{if(!alive.current)return;sessionStorage.removeItem(creationKey);setCreation(null);setDrafts(rows=>[...(rows??[]).filter(old=>old.id!==row.id),row]);setNewName('');await open(row.id);setNotice('Workflow creation confirmed.');};
 const recoverCreation=async(marker:Creation)=>{try{const row=await configurationApi.draft(marker.id);if(scopeKey(row.scope)!==scopeKey(marker.scope))throw new Error('Created workflow has a different scope');await finishCreation(row);}catch(e){if(alive.current)setError(`Creation is unconfirmed. Check its result or retry the same creation operation. ${workflowError(e)}`);}};
 const sendCreation=async(marker:Creation)=>{try{await finishCreation(await configurationApi.create(marker.scope,marker.name,marker.copyId,marker.minimum,marker.id));}catch(e){const status=httpStatus(e);if(status&&status>=400&&status<500&&status!==409){sessionStorage.removeItem(creationKey);setCreation(null);throw e;}await recoverCreation(marker);}};
 const create=()=>void perform(async()=>{if(creation)return;const marker:Creation={id:crypto.randomUUID(),scope,name:newName.trim()||`${category.label} workflow`,copyId:copyId||null,minimum:!copyId&&minimum};sessionStorage.setItem(creationKey,JSON.stringify(marker));setCreation(marker);await sendCreation(marker);});
 const checkActivation=async()=>{const rows=await configurationApi.categories(),current=rows.find(row=>row.code===category.code);if(!current)throw new Error('Category could not be reread');
  const matches=current.workflowDefinition===scope.definitionId&&current.orderCode===orderCode.trim()&&(current.itemNoun??null)===(itemNoun.trim()||null);
  if(current.workflowDefinition){onCategoryAssigned(current);setActivationUnknown(false);if(matches)setNotice('Category workflow enabled. Ordering availability also depends on the category settings.');else throw new Error('Category assignment changed. Review its current configuration.');}
  return current;
 };
 const activate=()=>void perform(async()=>{const current=await checkActivation();if(current.workflowDefinition)return;try{const updated=await configurationApi.assignCategory(category.code,{expectedDefinition:null,expectedOrderCode:current.orderCode??null,definitionId:scope.definitionId,orderCode:orderCode.trim(),itemNoun:itemNoun.trim()||null});if(alive.current){onCategoryAssigned(updated);setNotice('Category workflow enabled. Ordering availability also depends on the category settings.');}}catch(e){const status=httpStatus(e);if(status&&status>=400&&status<500)throw e;setActivationUnknown(true);const refreshed=await checkActivation();if(!refreshed.workflowDefinition)throw new Error('Activation is unconfirmed. Check the category assignment before retrying.');}});

 const save=()=>{if(!draft||!document)return;void perform(async()=>{const row=await configurationApi.save(draft.id,draft.draftVersion,document);if(!alive.current)return;setDraft(row);setDocument(row.document);setDirty(false);setCompiled(null);setNotice('Draft saved. Preview it before publishing.');});};
 const preview=()=>{if(!draft||!document)return;void perform(async()=>{const result=await configurationApi.compile(draft.id,document);if(alive.current){setCompiled(result);setShowPreview(true);}});};
 const publish=()=>{if(!draft||dirty||!compiled)return;void perform(async()=>{
  let revision:WorkflowRevision;
  try{revision=await configurationApi.publish(draft.id,draft.draftVersion,draft.assignedRevisionId);}
  catch(e){setConfirmPublish(false);if(!httpStatus(e)||httpStatus(e)!>=500){setMustReload(true);setError('Publication result is unconfirmed. Reload the saved draft and published versions before trying again.');}else setError(workflowError(e));setCompiled(null);return;}
  if(!alive.current)return;setConfirmPublish(false);setNotice(`Published version ${revision.revisionNumber}. Existing orders keep their current version.`);setCompiled(null);setVersions(rows=>[revision,...rows]);
  try{const latest=await configurationApi.draft(draft.id);if(alive.current){setDraft(latest);setDocument(latest.document);}}
  catch(e){if(alive.current)setError(`Publication succeeded; the saved draft could not be refreshed. ${workflowError(e)}`);}
 });};
 const stage=document?.stages.find(row=>row.key===selected),required=palette?.requiredStageKeys??[];
 const available=palette?.stages.filter(row=>!document?.stages.some(item=>item.key===row.key))??[];
 const add=()=>{if(!document||!palette)return;const row=newStage();const stages=[...document.stages];stages.splice(Math.max(1,stages.length-1),0,row);edit({...document,stages});setSelected(row.key);};
 return <div className="ck-config-workspace" aria-busy={busy}>
  {error&&<p className="ck-setup-error" role="alert">{error}</p>}{notice&&<p className="ck-setup-notice" role="status">{notice}</p>}
  {creation&&<section><h3>Workflow creation needs checking</h3><p>A creation request for {creation.name} may already have succeeded.</p><button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={()=>void perform(()=>recoverCreation(creation))}>Check creation result</button><button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={()=>void perform(()=>sendCreation(creation))}>Retry same creation</button></section>}
  {activationUnknown&&<section><p>Category activation needs checking.</p><button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={()=>void perform(async()=>{await checkActivation();setActivationUnknown(false);})}>Check category assignment</button></section>}
  {drafts===null&&<><p role="status">Loading workflows...</p>{error&&<button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={()=>void load()}>Retry workflows</button>}</>}
  {drafts&&<>
   {drafts.length>0&&<div className="ck-config-toolbar"><label className="field">Workflow<select value={draft?.id??''} disabled={busy} onChange={event=>{const id=event.target.value;guard(()=>void open(id));}}>{drafts.map(row=><option key={row.id} value={row.id}>{row.id===draft?.id?draft.document.name:row.document.name}</option>)}</select></label><button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={()=>guard(()=>{if(draft)void open(draft.id);})}>Reload saved draft</button></div>}
   <details className="ck-config-create" open={drafts.length===0?true:undefined}><summary>Create another workflow</summary><fieldset className="ck-config-fieldset ck-setup-fields" disabled={busy||dirty}>
    <label className="field">New workflow name<input value={newName} maxLength={200} onChange={event=>setNewName(event.target.value)}/></label>
    <label className="field">Copy from category<select value={copyCategory} onChange={event=>setCopyCategory(event.target.value)}>{categories.filter(row=>(row.workflowDefinition??defaultFamily(row.code))===scope.definitionId).map(row=><option key={row.code} value={row.code}>{row.label}</option>)}</select></label>
    <label className="field">Start from<select disabled={copyBusy} value={copyId} onChange={event=>setCopyId(event.target.value)}><option value="">Original workflow</option>{copyVersions.map(row=><option key={row.id} value={row.id}>{row.compiled.document.name} - version {row.revisionNumber}</option>)}</select></label>
    {minimumAvailable&&!copyId&&<label className="ck-config-check"><input type="checkbox" checked={minimum} onChange={event=>setMinimum(event.target.checked)}/>Start with intake and delivery only</label>}
    <button type="button" className="ck-btn ck-btn-g" disabled={busy||!!creation||copyBusy||!!copyError} onClick={create}>Create workflow</button>
   </fieldset>{copyBusy&&<p role="status">Loading copy sources...</p>}{copyError&&<p className="ck-setup-error" role="alert">{copyError} <button type="button" className="ck-btn ck-btn-ghost" onClick={()=>setCopyRetry(value=>value+1)}>Retry copy sources</button></p>}{dirty&&<p className="ck-setup-muted">Save or discard the current edits before creating another workflow.</p>}</details>
  </>}
  {draft&&document&&palette&&<>
   <fieldset disabled={busy} className="ck-config-fieldset"><div className="ck-setup-fields"><label className="field">Workflow name<input value={document.name} maxLength={200} onChange={event=>edit({...document,name:event.target.value})}/></label><label className="field">Introduction<textarea value={document.introMessage} maxLength={1000} onChange={event=>edit({...document,introMessage:event.target.value})}/></label></div></fieldset>
   <div className="ck-config-toolbar"><span className="ck-setup-muted">{dirty?'Unsaved changes':`Saved draft ${draft.draftVersion}`} - {document.stages.length}/{palette.maxStages} stages</span><div className="ck-config-buttons"><button type="button" className="ck-btn ck-btn-ghost" disabled={busy||document.stages.length>=palette.maxStages} onClick={add}><Plus size={14}/>Add stage</button><button type="button" className="ck-btn ck-btn-ghost" disabled={busy||!dirty} onClick={save}>Save draft</button><button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={preview}>Preview draft</button><button type="button" className="ck-btn ck-btn-g" disabled={busy||dirty||!compiled||mustReload} onClick={()=>setConfirmPublish(true)}>Publish</button></div></div>
   <div className="ck-config-layout"><nav className="ck-config-stage-list" aria-label="Workflow stages">
    {document.stages.map((row,index)=><div key={row.key} className={`ck-config-stage-row ${row.key===selected?'is-selected':''}`}><button type="button" className="ck-config-select-stage" aria-current={row.key===selected?'step':undefined} onClick={()=>setSelected(row.key)}><span>{index+1}</span>{row.spec.title}</button><div className="ck-config-buttons">
     {([-1,1] as const).map(delta=><button key={delta} type="button" className="ck-btn ck-btn-ghost ck-btn-sm" aria-label={`Move ${row.spec.title} ${delta<0?'up':'down'}`} disabled={busy||moveStage(document,row.key,delta,required)===document} onClick={()=>edit(moveStage(document,row.key,delta,required))}>{delta<0?<ArrowUp size={14}/>:<ArrowDown size={14}/>}</button>)}
     <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" aria-label={`Remove ${row.spec.title}`} disabled={busy||required.includes(row.key)} onClick={()=>{const stages=document.stages.filter(item=>item.key!==row.key);edit({...document,stages});if(selected===row.key)setSelected(stages[Math.max(0,index-1)]?.key??'');}}><Trash2 size={14}/></button>
    </div></div>)}
    {available.length>0&&<div className="ck-config-definition"><label className="field">Restore system stage<select value={optional} onChange={event=>setOptional(event.target.value)}><option value="">Choose a stage</option>{available.map(row=><option key={row.key} value={row.key}>{row.spec.title}</option>)}</select></label><button className="ck-btn ck-btn-ghost" type="button" disabled={busy||!optional||document.stages.length>=palette.maxStages} onClick={()=>{const row=available.find(item=>item.key===optional);if(!row)return;const stages=[...document.stages];const at=stages.findIndex(item=>{const original=palette.stages.find(value=>value.key===item.key);return original&&original.spec.order>row.spec.order;});stages.splice(at<0?Math.max(0,stages.length-1):at,0,row);edit({...document,stages});setSelected(row.key);setOptional('');}}>Restore stage</button></div>}
   </nav>{stage&&<WorkflowStageEditor key={stage.key} stage={stage} original={palette.stages.find(row=>row.key===stage.key)} required={required.includes(stage.key)} palette={palette} disabled={busy} onChange={next=>edit({...document,stages:document.stages.map(row=>row.key===next.key?next:row)})}/>}</div>
   <section className="ck-config-versions"><h3>Published versions</h3>{versions.length===0?<p className="ck-setup-muted">No versions published for this workflow yet.</p>:versions.map(row=><div key={row.id} className="ck-config-version"><div><strong>Version {row.revisionNumber}</strong> - {row.compiled.document.name}<p className="ck-setup-muted">Published {new Date(row.publishedAt).toLocaleString()}{draft.assignedRevisionId===row.id?' - assigned to new orders':''}</p></div><button className="ck-btn ck-btn-ghost" disabled={busy} onClick={()=>guard(()=>{setDocument(row.compiled.document);setDirty(true);setCompiled(null);setSelected(row.compiled.document.stages[0]?.key??'');})}>Use version {row.revisionNumber} as draft</button><button type="button" className="ck-btn ck-btn-ghost" disabled={busy||dirty} onClick={()=>setMigration(row)}>Review migration to version {row.revisionNumber}</button></div>)}</section>
   {!category.workflowDefinition&&<section className="ck-config-definition"><h3>Enable category workflow</h3><p>Publish a version, then activate the category mapping for eligible new orders.</p><div className="ck-setup-fields"><label className="field">Order code<input value={orderCode} maxLength={4} onChange={event=>setOrderCode(event.target.value.toUpperCase())}/></label><label className="field">Item name<input value={itemNoun} maxLength={40} onChange={event=>setItemNoun(event.target.value)}/></label><button type="button" className="ck-btn ck-btn-g" disabled={busy||dirty||activationUnknown||!draft.assignedRevisionId||!orderCode.trim()} onClick={activate}>Enable workflow</button></div></section>}
  </>}
  {migration&&<WorkflowMigrationReview target={migration} onClose={()=>setMigration(null)}/>}
  {pending&&<DiscardDialog onKeep={()=>setPending(null)} onDiscard={()=>{const action=pending;setPending(null);setDirty(false);action();}}/>}
  {showPreview&&compiled&&<Modal title="Workflow preview" onClose={()=>setShowPreview(false)} footer={<button type="button" className="ck-btn ck-btn-ghost" onClick={()=>setShowPreview(false)}>Close preview</button>}><WorkflowDraftPreview compiled={compiled} scope={scope}/></Modal>}
  {confirmPublish&&draft&&<Modal title="Publish workflow" disabled={busy} onClose={()=>setConfirmPublish(false)} footer={<><button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={()=>setConfirmPublish(false)}>Cancel</button><button type="button" className="ck-btn ck-btn-g" disabled={busy} onClick={publish}>Publish workflow</button></>}><p>Publish <strong>{draft.document.name}</strong> for <strong>{category.label}{scope.customised===null?'':scope.customised?' (customised)':' (non-customised)'}</strong>?</p><p>Eligible new orders will use this version. Existing orders require a separate migration preview and approval.</p></Modal>}
 </div>;
}
