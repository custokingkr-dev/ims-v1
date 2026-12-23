import {useMemo,useRef,useState} from 'react';
import {WorkflowContext,type WorkflowContextValue} from '../workflow/context';
import {StagePanel} from '../workflow/StagePanel';
import {workflowApi} from '../workflow/api';
import type {OrderWorkflowView,Stage,Tab} from '../workflow/types';
import type {CompiledWorkflow,WorkflowScope} from './api';
import '../workflow/workflow.css';

const noAction=()=>{};
const noAsync=async()=>{};
// A preview has no transport, even if a future renderer accidentally tries to call one.
const previewApi=Object.fromEntries(Object.keys(workflowApi).map(name=>[name,async()=>{throw new Error('The preview does not connect to orders.');}])) as unknown as typeof workflowApi;
const cannot={canAssign:false,canClaim:false,canSelectVendors:false,canSetDesigner:false,canSetContacts:false,canSetSchoolGroup:false,canLogCall:false,canAddNote:false,canManageDesignFiles:false,canApproveDesign:false};

export function WorkflowDraftPreview({compiled,scope}:{compiled:CompiledWorkflow;scope:WorkflowScope}){
 const stamp=useRef(new Date().toISOString());
 const [chosen,setChosen]=useState(compiled.template.steps[0]?.order??1);
 const [tab,setTab]=useState<Tab>('WORK');
 const path=useMemo(()=>compiled.template.steps.filter(step=>scope.customised!==false||!step.customisedOnly).map(step=>({...step,tabs:step.tabs.filter(value=>value==='WORK'||value==='CHECKLIST')})),[compiled,scope.customised]);
 const selected=path.findIndex(step=>step.order===chosen),index=selected<0?0:selected;
 const view=useMemo<OrderWorkflowView>(()=>{
  const current=path[index];
  return {orderId:'WORKFLOW_PREVIEW',orderNumber:null,definitionId:scope.definitionId,categoryCode:scope.categoryCode,itemCode:'PREVIEW',itemNoun:scope.definitionId==='NOTEBOOK_ORDER_TRACKER'?'notebook':'item',schoolId:0,schoolName:'Preview school',customised:scope.customised??false,orderedCount:1,placedAt:stamp.current,timeZone:'Asia/Kolkata',slaCompletionDate:null,instanceStatus:'IN_PROGRESS',status:current?.code??'',progress:{completed:index,total:path.length,currentStep:current?.order??null,currentCode:current?.code??null,currentTitle:current?.title??null,finished:false},assigneeUserId:null,assigneeName:null,design:{state:'NOT_SENT',comment:null,decidedAt:null,decidedBy:null,decidedByName:null,approvedCdrLink:null},vendorSelections:{},groups:{school:{url:null,source:'NONE'},internalApproval:{url:null,source:'NONE'},vendors:[]},designer:null,contacts:{schoolContactName:null,schoolContactPhone:null,factoryContactName:null,factoryContactPhone:null},internalNotes:[],upcomingActions:[],can:cannot,now:stamp.current,version:0,
   steps:path.map((step,at)=>({step:step.order,code:step.code,title:step.title,phase:step.phase,customisedOnly:step.customisedOnly,status:at<index?'COMPLETED':at===index?'ACTIVE':'LOCKED',assigneeUserId:null,assigneeName:null,startedAt:null,dueAt:null,overdue:false,sla:null,completedAt:null,completedBy:null,completedByName:null,data:{},dataSavedAt:null,dataSavedBy:null,dataSavedByName:null,signOff:null,notes:[],unmet:[],version:0,can:{canEdit:false,canComplete:false,canReopen:false,canSignOff:false,canAddNote:false,canRequestReview:false},reviewRequest:null}))};
 },[path,index,scope.definitionId,scope.categoryCode,scope.customised]);
 const stages=useMemo<Stage[]>(()=>path.map((spec,at)=>({spec,view:view.steps[at]})),[path,view]);
 const context:WorkflowContextValue={view,template:{...compiled.template,steps:path},stages,api:previewApi,revisionId:'PREVIEW',preview:true,summary:null,summaryError:'',user:{userId:0,fullName:'Preview',superadmin:false},offsetMs:0,busy:false,mutate:async()=>null,run:async()=>false,reload:noAsync,toast:noAction,goToStage:order=>{setChosen(order);setTab('WORK');},openCallForm:noAction,callPreset:null,designFiles:{files:[],error:'',reload:noAsync},directory:{vendors:[],categories:[],error:'',request:noAction,retry:noAction},callsVersion:0,callLogged:noAction};
 return <section className="ck-config-preview" aria-label="Workflow layout preview">
  <h3>Read-only preview</h3><p className="ck-setup-muted">Review each stage’s layout. Real order details, files and time slots appear during execution.</p>
  <label className="field">Preview stage<select value={path[index]?.order??''} onChange={event=>{setChosen(Number(event.target.value));setTab('WORK');}}>{path.map((step,at)=><option key={compiled.stageKeys[step.order]} value={step.order}>{at+1}. {step.title}</option>)}</select></label>
  {stages[index]&&<WorkflowContext.Provider value={context}><StagePanel key={compiled.stageKeys[stages[index].view.step]} stage={stages[index]} previous={stages[index-1]} next={stages[index+1]} overdue={false} tab={tab} onTab={setTab} draft={{}} onDraft={noAction}/></WorkflowContext.Provider>}
 </section>;
}
