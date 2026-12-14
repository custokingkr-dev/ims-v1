import {useCallback,useEffect,useRef,useState} from 'react';
import {useDraftDirty,useWorkspaceDraft} from '../../../pages/workspace/WorkspaceDrafts';
import {Modal} from '../../../components/Modal';
import {setupApi,type SchoolOption} from '../vendors/api';
import {timingChoices} from '../vendors/timings';
import {workflowError} from '../shared/errors';
import {configurationApi,scopeKey,type Sla,type TimingProfile,type TimingRevision,type TimingStage,type WorkflowScope} from './api';
import './configuration.css';
const text=(sla:Sla|null)=>sla?`${sla.value} ${sla.unit==='HOURS'?'hours':'working days'}`:'No timer';
type Edit={version:number;value:string;unit:Sla['unit'];none:boolean;base:string};
const baseline=(stage:TimingStage,school:boolean)=>JSON.stringify(school?[stage.defaultSla,stage.overridden,stage.override]:stage.defaultSla);

export function WorkflowTimings({schools,onBlockingChange,onBusyChange,onRegisterDiscard}:{schools:SchoolOption[];onBlockingChange?:(blocked:boolean)=>void;onBusyChange?:(busy:boolean)=>void;onRegisterDiscard?:(action:(()=>void)|null)=>void}){
 const [categories,setCategories]=useState<Awaited<ReturnType<typeof setupApi.timingCategories>>|null>(null),[chosen,setChosen]=useWorkspaceDraft('workflow.timings.selection',''),[error,setError]=useState(''),[retry,setRetry]=useState(0);
 const discard=useRef<(()=>void)|null>(null);const registerDiscard=useCallback((action:(()=>void)|null)=>{discard.current=action;},[]);
 useEffect(()=>{onRegisterDiscard?.(()=>discard.current?.());return()=>onRegisterDiscard?.(null);},[onRegisterDiscard]);
 const [blocked,setBlocked]=useState(false),[busy,setBusy]=useState(false),[pending,setPending]=useState<(()=>void)|null>(null);
 useEffect(()=>{let current=true;setupApi.timingCategories().then(rows=>{if(current){setCategories(rows);setError('');}}).catch(e=>{if(current)setError(workflowError(e));});return()=>{current=false;};},[retry]);
 useEffect(()=>{onBlockingChange?.(blocked||busy);return()=>onBlockingChange?.(false);},[blocked,busy,onBlockingChange]);
 useEffect(()=>{onBusyChange?.(busy);return()=>onBusyChange?.(false);},[busy,onBusyChange]);
 const guard=(action:()=>void)=>{if(busy)return;if(blocked)setPending(()=>action);else action();};
 const choices=timingChoices(categories??[]),choice=choices.find(row=>row.key===chosen&&!row.disabled)??choices.find(row=>!row.disabled);
 return <section className="ck-config"><header><h3>Time slots per step</h3><p className="ck-setup-muted">Hours use elapsed time; working days run Monday to Friday. Timings affect stages that start after saving. Each category, notebook variant and workflow version has independent timings.</p></header>
  {error&&<p role="alert" className="ck-setup-error">{error} <button type="button" className="ck-btn ck-btn-ghost" onClick={()=>setRetry(value=>value+1)}>Retry categories</button></p>}
  {!categories&&!error&&<p role="status">Loading categories...</p>}
  {categories&&<label className="field">Workflow template<select value={choice?.key??''} disabled={busy} onChange={event=>{const next=event.target.value;guard(()=>{setBlocked(false);setChosen(next);});}}>{!choice&&<option value="">No configured workflows</option>}{choices.map(row=><option key={row.key} value={row.key} disabled={row.disabled}>{row.label}</option>)}</select></label>}
  {choice?.definitionId&&<RevisionTimingEditor key={choice.key} scope={{definitionId:choice.definitionId,categoryCode:choice.categoryCode,customised:choice.customised}} label={choice.label} schools={schools} onDirty={setBlocked} onBusy={setBusy} onRegisterDiscard={registerDiscard}/>}
  {pending&&<TimingDiscard onClose={()=>setPending(null)} onDiscard={()=>{const action=pending;setPending(null);discard.current?.();action();}}/>}
 </section>;
}
function TimingDiscard({onClose,onDiscard}:{onClose:()=>void;onDiscard:()=>void}){return <Modal title="Discard unsaved time slots?" onClose={onClose} footer={<><button className="ck-btn ck-btn-ghost" onClick={onClose}>Keep editing</button><button className="ck-btn ck-btn-re" onClick={onDiscard}>Discard changes</button></>}><p>Changing this selection discards unsaved time slots.</p></Modal>;}

function RevisionTimingEditor({scope,label,schools,onDirty,onBusy,onRegisterDiscard}:{scope:WorkflowScope;label:string;schools:SchoolOption[];onDirty:(value:boolean)=>void;onBusy:(value:boolean)=>void;onRegisterDiscard:(action:(()=>void)|null)=>void}){
 const [versions,setVersions]=useState<TimingRevision[]|null>(null),[revision,setRevision]=useWorkspaceDraft(`workflow.timings.revision:${scopeKey(scope)}`,''),[school,setSchool]=useWorkspaceDraft(`workflow.timings.school:${scopeKey(scope)}`,''),[pending,setPending]=useState<(()=>void)|null>(null);
 const discard=useRef<(()=>void)|null>(null);const registerDiscard=useCallback((action:(()=>void)|null)=>{discard.current=action;onRegisterDiscard(action);},[onRegisterDiscard]);
 const [dirty,setDirty]=useState(false),[busy,setBusy]=useState(false),[error,setError]=useState(''),[retry,setRetry]=useState(0);
 useEffect(()=>{let current=true;configurationApi.timingRevisions(scope).then(rows=>{if(current){setVersions(rows);if(!revision)setRevision(rows.find(row=>row.assigned)?.revisionId??rows[0]?.revisionId??'');setError('');}}).catch(e=>{if(current)setError(workflowError(e));});return()=>{current=false;};},[retry]);
 useEffect(()=>{onDirty(dirty);},[dirty,onDirty]);useEffect(()=>{onBusy(busy);},[busy,onBusy]);
 const guard=(action:()=>void)=>{if(busy)return;if(dirty)setPending(()=>action);else action();};
 return <>
  {error&&<p role="alert" className="ck-setup-error">{error} <button className="ck-btn ck-btn-ghost" onClick={()=>setRetry(value=>value+1)}>Retry versions</button></p>}
  {!versions&&!error&&<p role="status">Loading workflow versions...</p>}
  {versions&&<div className="ck-setup-fields"><label className="field">Workflow version<select value={revision} disabled={busy} onChange={event=>{const id=event.target.value;guard(()=>{setDirty(false);setRevision(id);});}}>{versions.length===0&&!revision&&<option value="">No workflow versions</option>}{revision&&!versions.some(row=>row.revisionId===revision)&&<option value={revision}>Earlier selected version</option>}{versions.map(row=><option key={row.revisionId} value={row.revisionId}>{row.builtin?'Original':`Version ${row.revisionNumber}`} - {row.name}{row.retainedNotebookPath?' (retained path)':''}{row.assigned?' - assigned':''} - {row.openOrders} open orders</option>)}</select></label>
   <label className="field">School<select value={school} disabled={busy} onChange={event=>{const id=event.target.value;guard(()=>{setDirty(false);setSchool(id);});}}><option value="">Defaults only</option>{school&&!schools.some(row=>String(row.id)===school)&&<option value={school}>Previously selected school</option>}{schools.map(row=><option key={row.id} value={row.id}>{row.name}</option>)}</select></label></div>}
  {revision&&<TimingRows key={`${scopeKey(scope)}|${revision}|${school}`} scope={scope} revision={revision} schoolId={school?Number(school):undefined} label={label} onDirty={setDirty} onBusy={setBusy} onRegisterDiscard={registerDiscard}/>}
  {pending&&<TimingDiscard onClose={()=>setPending(null)} onDiscard={()=>{const action=pending;setPending(null);discard.current?.();action();}}/>}
 </>;
}

function TimingRows({scope,revision,schoolId,label,onDirty,onBusy,onRegisterDiscard}:{scope:WorkflowScope;revision:string;schoolId?:number;label:string;onDirty:(value:boolean)=>void;onBusy:(value:boolean)=>void;onRegisterDiscard:(action:(()=>void)|null)=>void}){
 const draftKey=`workflow.timings.edits:${scopeKey(scope)}:${revision}:${schoolId??'default'}`;
 const [profile,setProfile]=useState<TimingProfile|null>(null),[edits,setEdits]=useWorkspaceDraft<Record<string,Edit>>(draftKey,{}),[busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState(''),[pending,setPending]=useState(false);
 const alive=useRef(true),generation=useRef(0);
 useEffect(()=>{alive.current=true;void load(true);return()=>{alive.current=false;generation.current++;};},[]);
 const dirty=Object.keys(edits).length>0;const clearDirty=useDraftDirty(draftKey,dirty);
 useEffect(()=>{onRegisterDiscard(()=>{setEdits({});clearDirty();});return()=>onRegisterDiscard(null);},[onRegisterDiscard,setEdits]);
 useEffect(()=>{onDirty(dirty);},[dirty,onDirty]);useEffect(()=>{onBusy(busy);},[busy,onBusy]);
 useEffect(()=>{const listener=(event:BeforeUnloadEvent)=>{if(dirty||busy){event.preventDefault();event.returnValue='';}};window.addEventListener('beforeunload',listener);return()=>window.removeEventListener('beforeunload',listener);},[dirty,busy]);
 async function load(keepEdits=false){const request=++generation.current;setBusy(true);setError('');try{const row=await configurationApi.timingProfile(scope,revision,schoolId);if(alive.current&&generation.current===request){setProfile(row);if(!keepEdits)setEdits({});}}catch(e){if(alive.current&&generation.current===request)setError(workflowError(e));}finally{if(alive.current&&generation.current===request)setBusy(false);}}
 const key=(stage:TimingStage,school:boolean)=>`${school?'school':'default'}:${stage.stageKey}`;
 const value=(stage:TimingStage,school:boolean):Edit=>edits[key(stage,school)]??{version:profile!.profileVersion,base:baseline(stage,school),value:String((school?stage.effective:stage.defaultSla)?.value??''),unit:(school?stage.effective:stage.defaultSla)?.unit??'HOURS',none:!(school?stage.effective:stage.defaultSla)};
 const edit=(stage:TimingStage,school:boolean,patch:Partial<Edit>)=>{setEdits(old=>({...old,[key(stage,school)]:{...value(stage,school),...patch}}));setNotice('');};
 const save=async(stage:TimingStage,school:boolean,reset=false)=>{if(!profile||busy)return;const captured=value(stage,school),id=key(stage,school);setBusy(true);setError('');
  try{const sla=captured.none?null:{value:Number(captured.value),unit:captured.unit};const next=reset?await configurationApi.resetSchoolTiming(scope,revision,schoolId!,stage.stageKey,captured.version):school?await configurationApi.setSchoolTiming(scope,revision,schoolId!,stage.stageKey,captured.version,sla):await configurationApi.setDefaultTiming(scope,revision,stage.stageKey,captured.version,sla,schoolId);
   if(!alive.current)return;setProfile(next);setEdits(old=>{const rest={...old};delete rest[id];
    // Only our successful single-version write proves no intervening writer. Rebase unchanged rows, never reads/restores.
    if(next.profileVersion===captured.version+1)for(const [pendingId,pending] of Object.entries(rest)){
     const isSchool=pendingId.startsWith('school:'),target=next.stages.find(row=>pendingId===key(row,isSchool));
     if(pending.version===captured.version&&target&&pending.base===baseline(target,isSchool))rest[pendingId]={...pending,version:next.profileVersion};
    }return rest;});setNotice(reset?`Step ${stage.step} back to default.`:`Step ${stage.step} ${school?'time slot':'default'} saved.`);
  }catch(e){if(alive.current)setError(workflowError(e));}finally{if(alive.current)setBusy(false);}
 };
 const controls=(stage:TimingStage,school:boolean)=>{const draft=value(stage,school),prefix=school?'School':'Default',valid=draft.none||/^\d+$/.test(draft.value)&&Number(draft.value)>0&&Number(draft.value)<=10000;return <div className="ck-sla-editor"><input type="text" inputMode="numeric" aria-label={`${prefix} value for step ${stage.step}`} disabled={busy||draft.none} value={draft.value} onChange={event=>edit(stage,school,{value:event.target.value})}/><select aria-label={`${prefix} unit for step ${stage.step}`} disabled={busy||draft.none} value={draft.unit} onChange={event=>edit(stage,school,{unit:event.target.value as Sla['unit']})}><option value="HOURS">Hours</option><option value="WORKING_DAYS">Working days</option></select><label className="ck-config-check"><input type="checkbox" aria-label={`No ${prefix.toLowerCase()} timer for step ${stage.step}`} disabled={busy} checked={draft.none} onChange={event=>edit(stage,school,{none:event.target.checked})}/>No timer</label><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={busy||!valid||!edits[key(stage,school)]} aria-label={`Save ${prefix.toLowerCase()} for step ${stage.step}`} onClick={()=>void save(stage,school)}>Save</button></div>;};
 return <div className="ck-config-workspace" aria-busy={busy}>
  {error&&<p role="alert" className="ck-setup-error">{error}</p>}{notice&&<p role="status" className="ck-setup-notice">{notice}</p>}
  <div><button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={()=>dirty?setPending(true):void load()}>Reload saved time slots</button>{dirty&&<p className="ck-setup-muted">Unsaved rows retain the version they read. Reload and compare after a conflict.</p>}</div>
  {!profile&&!error&&<p role="status">Loading time slots...</p>}
  {profile&&<><h4>Default for every school</h4><div className="ck-table-wrap"><table className="ck-table"><caption className="ck-sr-only">Default time slots of {label}</caption><thead><tr><th>Step</th><th>Default</th><th>Change to</th></tr></thead><tbody>{profile.stages.map(stage=><tr key={stage.stageKey}><td>{stage.step}. {stage.title}</td><td>{text(stage.defaultSla)}</td><td>{controls(stage,false)}</td></tr>)}</tbody></table></div>
   {schoolId!==undefined&&<><h4>School overrides</h4><div className="ck-table-wrap"><table className="ck-table"><caption className="ck-sr-only">Time slots at the chosen school</caption><thead><tr><th>Step</th><th>Current</th><th>Source</th><th>Change to</th><th>Actions</th></tr></thead><tbody>{profile.stages.map(stage=><tr key={stage.stageKey}><td>{stage.step}. {stage.title}</td><td>{text(stage.effective)}</td><td>{stage.overridden?'School override':'Default'}</td><td>{controls(stage,true)}</td><td><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" aria-label={`Use the default for step ${stage.step}`} disabled={busy||!stage.overridden} onClick={()=>void save(stage,true,true)}>Use default</button></td></tr>)}</tbody></table></div></>}
  </>}
  {pending&&<TimingDiscard onClose={()=>setPending(false)} onDiscard={()=>{setPending(false);void load();}}/>}
 </div>;
}
