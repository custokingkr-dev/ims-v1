import {cleanup,fireEvent,render,screen,waitFor,within} from '@testing-library/react';
import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import {WorkflowConfigurator} from './WorkflowConfigurator';
import {configurationApi} from './api';
import {newStage} from './model';
import {useState} from 'react';
import {WorkspaceDraftProvider} from '../../../pages/workspace/WorkspaceDrafts';
import type {CompiledWorkflow,WorkflowDraft,WorkflowRevision,WorkflowScope,WorkflowStage} from './api';
import {normaliseTemplate} from '../workflow/testFixtures';
vi.mock('./api',async importOriginal=>{const actual=await importOriginal<typeof import('./api')>();return {...actual,configurationApi:Object.fromEntries(Object.keys(actual.configurationApi).map(name=>[name,vi.fn()]))};});
vi.mock('../../../contexts/AuthContext',()=>({useAuth:()=>({user:{userId:42}})}));
const owner=vi.mocked(configurationApi);
const categories=[{code:'BELTS',label:'Belts',active:true,sortOrder:1,workflowDefinition:'GENERAL_ITEM_ORDER_WORKFLOW' as const,orderCode:'BL',itemNoun:'belt'},{code:'TIES',label:'Ties',active:true,sortOrder:2,workflowDefinition:'GENERAL_ITEM_ORDER_WORKFLOW' as const,orderCode:'TI',itemNoun:'tie'}];
const drafts:Record<string,WorkflowDraft>={};
const compile=(draft:WorkflowDraft):CompiledWorkflow=>({document:draft.document,template:{definitionId:draft.scope.definitionId,title:draft.document.name,introMessage:'',steps:draft.document.stages.map(stage=>stage.spec)},stageKeys:Object.fromEntries(draft.document.stages.map((stage,index)=>[index+1,stage.key])),ruleHashes:{}});
beforeEach(()=>{
 vi.resetAllMocks();sessionStorage.clear();for(const category of categories){const scope:WorkflowScope={definitionId:category.workflowDefinition,categoryCode:category.code,customised:null};drafts[category.code]={id:category.code,scope,protection:'FULL',draftVersion:3,document:{name:`${category.label} run`,introMessage:'',stages:[newStage('Order details'),newStage('Delivery')]},assignedRevisionId:'old-revision',updatedAt:'2026-12-14T04:00:00Z',updatedBy:1};}
 owner.categories.mockResolvedValue(categories.map(row=>({...row,emoji:'',description:'',orderType:'One-time',formEnabled:true})));owner.list.mockImplementation(async scope=>[drafts[scope.categoryCode]]);owner.draft.mockImplementation(async id=>drafts[id]);owner.versions.mockResolvedValue([]);
 owner.palette.mockImplementation(async scope=>({scope,stages:drafts[scope.categoryCode].document.stages,requiredStageKeys:drafts[scope.categoryCode].document.stages.map(stage=>stage.key),approvalRoles:['ASSIGNED_OPERATOR','OPERATOR_SUPERADMIN','SUPERADMIN'],maxStages:30,maxFields:50,maxChecklistItems:100}));
 owner.save.mockImplementation(async(id,version,document)=>drafts[id]={...drafts[id],document,draftVersion:version+1});owner.compile.mockImplementation(async(id,document)=>compile({...drafts[id],document}));
 owner.publish.mockImplementation(async id=>{const row=drafts[id];const revision:WorkflowRevision={id:'published',workflowId:id,scope:row.scope,protection:row.protection,revisionNumber:1,physicalDefinitionId:'private',compiled:compile(row),contentHash:'fixture',publishedAt:'2026-12-14T04:00:00Z',publishedBy:1,builtin:false};drafts[id]={...row,draftVersion:row.draftVersion+1,assignedRevisionId:revision.id};owner.versions.mockResolvedValue([revision]);return revision;});
});
afterEach(cleanup);
it('saves the loaded version and publishes only after the current saved draft was previewed',async()=>{
 render(<WorkflowConfigurator/>);await screen.findByRole('textbox',{name:'Workflow name'});await waitFor(()=>expect(screen.getByRole('textbox',{name:'Workflow name'})).toHaveValue('Belts run'));fireEvent.click(screen.getByRole('button',{name:'Add stage'}));fireEvent.change(screen.getByRole('textbox',{name:'Stage name'}),{target:{value:'Packing'}});fireEvent.click(screen.getByRole('button',{name:'Save draft'}));
 await waitFor(()=>expect(owner.save).toHaveBeenCalledWith('BELTS',3,expect.objectContaining({stages:expect.arrayContaining([expect.objectContaining({spec:expect.objectContaining({title:'Packing'})})])})));
 fireEvent.click(screen.getByRole('button',{name:'Preview draft'}));const preview=await screen.findByRole('dialog',{name:'Workflow preview'});fireEvent.click(within(preview).getByRole('button',{name:'Close preview'}));fireEvent.click(screen.getByRole('button',{name:'Publish'}));
 const confirm=await screen.findByRole('dialog',{name:'Publish workflow'});fireEvent.click(within(confirm).getByRole('button',{name:'Publish workflow'}));await waitFor(()=>expect(owner.publish).toHaveBeenCalledWith('BELTS',4,'old-revision'));expect(await screen.findByText(/Published version 1/)).toBeInTheDocument();
});
it('keeps unsaved edits until the operator explicitly discards them before changing category',async()=>{
 render(<WorkflowConfigurator/>);await screen.findByRole('textbox',{name:'Workflow name'});await waitFor(()=>expect(screen.getByRole('textbox',{name:'Workflow name'})).toHaveValue('Belts run'));fireEvent.change(screen.getByRole('textbox',{name:'Workflow name'}),{target:{value:'Unsaved belt flow'}});fireEvent.change(screen.getByRole('combobox',{name:'Category'}),{target:{value:'TIES'}});
 let confirm=await screen.findByRole('dialog',{name:'Discard unsaved changes?'});fireEvent.click(within(confirm).getByRole('button',{name:'Keep editing'}));expect(screen.getByRole('textbox',{name:'Workflow name'})).toHaveValue('Unsaved belt flow');
 fireEvent.change(screen.getByRole('combobox',{name:'Category'}),{target:{value:'TIES'}});confirm=await screen.findByRole('dialog',{name:'Discard unsaved changes?'});fireEvent.click(within(confirm).getByRole('button',{name:'Discard changes'}));await waitFor(()=>expect(screen.getByRole('textbox',{name:'Workflow name'})).toHaveValue('Ties run'));expect(screen.getByRole('combobox',{name:'Category'})).toHaveValue('TIES');
});
it('retains edits and their expected version after a save conflict',async()=>{
 owner.save.mockRejectedValue({response:{status:409,data:{message:'Draft changed; reload and compare your edits'}}});render(<WorkflowConfigurator/>);await screen.findByRole('textbox',{name:'Workflow name'});await waitFor(()=>expect(screen.getByRole('textbox',{name:'Workflow name'})).toHaveValue('Belts run'));fireEvent.change(screen.getByRole('textbox',{name:'Workflow name'}),{target:{value:'Keep this name'}});fireEvent.click(screen.getByRole('button',{name:'Save draft'}));
 await screen.findByRole('alert');expect(screen.getByRole('textbox',{name:'Workflow name'})).toHaveValue('Keep this name');expect(owner.save).toHaveBeenCalledTimes(1);expect(owner.save.mock.calls[0][1]).toBe(3);
});
it('requires reconciliation after an unconfirmed publication, even after another preview',async()=>{
 owner.publish.mockRejectedValue(new Error('Lost response'));render(<WorkflowConfigurator/>);await screen.findByRole('textbox',{name:'Workflow name'});fireEvent.click(screen.getByRole('button',{name:'Preview draft'}));let dialog=await screen.findByRole('dialog',{name:'Workflow preview'});fireEvent.click(within(dialog).getByRole('button',{name:'Close preview'}));fireEvent.click(screen.getByRole('button',{name:'Publish'}));dialog=await screen.findByRole('dialog',{name:'Publish workflow'});fireEvent.click(within(dialog).getByRole('button',{name:'Publish workflow'}));await screen.findByText(/Publication result is unconfirmed/);
 fireEvent.click(screen.getByRole('button',{name:'Preview draft'}));dialog=await screen.findByRole('dialog',{name:'Workflow preview'});fireEvent.click(within(dialog).getByRole('button',{name:'Close preview'}));expect(screen.getByRole('button',{name:'Publish'})).toBeDisabled();expect(owner.publish).toHaveBeenCalledTimes(1);
 fireEvent.click(screen.getByRole('button',{name:'Reload saved draft'}));await waitFor(()=>expect(owner.draft).toHaveBeenCalledTimes(2));
});
it('copies a selected immutable version from another category in the same family',async()=>{
 const source:WorkflowRevision={id:'tie-version',workflowId:'TIES',scope:drafts.TIES.scope,protection:'FULL',revisionNumber:4,physicalDefinitionId:'private',compiled:compile(drafts.TIES),contentHash:'fixture',publishedAt:'2026-12-14T04:00:00Z',publishedBy:1,builtin:false};owner.versions.mockImplementation(async id=>id==='TIES'?[source]:[]);
 owner.create.mockImplementation(async(scope,name,copy)=>{const row={...drafts.BELTS,id:'copied',scope,document:{...source.compiled.document,name}};drafts.copied=row;return row;});render(<WorkflowConfigurator/>);await screen.findByRole('textbox',{name:'Workflow name'});fireEvent.click(screen.getByText('Create another workflow'));fireEvent.change(screen.getByRole('combobox',{name:'Copy from category'}),{target:{value:'TIES'}});await screen.findByRole('option',{name:/version 4/});fireEvent.change(screen.getByRole('combobox',{name:'Start from'}),{target:{value:'tie-version'}});fireEvent.change(screen.getByRole('textbox',{name:'New workflow name'}),{target:{value:'Belts from reviewed ties'}});fireEvent.click(screen.getByRole('button',{name:'Create workflow'}));await waitFor(()=>expect(owner.create).toHaveBeenCalledWith(drafts.BELTS.scope,'Belts from reviewed ties','tie-version',false,expect.any(String)));
});
it('recovers unsaved edits after changing workspace panels without adopting a newer save version',async()=>{
 function Host(){const [visible,setVisible]=useState(true);return <WorkspaceDraftProvider><button onClick={()=>setVisible(old=>!old)}>Switch panel</button>{visible&&<WorkflowConfigurator/>}</WorkspaceDraftProvider>;}
 render(<Host/>);await screen.findByRole('textbox',{name:'Workflow name'});fireEvent.change(screen.getByRole('textbox',{name:'Workflow name'}),{target:{value:'Keep my recovered draft'}});fireEvent.click(screen.getByRole('button',{name:'Switch panel'}));drafts.BELTS={...drafts.BELTS,draftVersion:10,document:{...drafts.BELTS.document,name:'Another saved name'}};fireEvent.click(screen.getByRole('button',{name:'Switch panel'}));await screen.findByRole('textbox',{name:'Workflow name'});await waitFor(()=>expect(owner.draft).toHaveBeenCalledTimes(2));expect(screen.getByRole('textbox',{name:'Workflow name'})).toHaveValue('Keep my recovered draft');fireEvent.click(screen.getByRole('button',{name:'Save draft'}));await waitFor(()=>expect(owner.save).toHaveBeenCalledWith('BELTS',3,expect.objectContaining({name:'Keep my recovered draft'})));
});

it('reconciles a committed creation after its response is lost without creating another draft',async()=>{
 owner.create.mockRejectedValue(new Error('Lost create response'));owner.draft.mockImplementation(async id=>drafts[id]??{...drafts.BELTS,id,document:{...drafts.BELTS.document,name:'Recovered creation'}});
 render(<WorkflowConfigurator/>);await screen.findByRole('textbox',{name:'Workflow name'});fireEvent.click(screen.getByText('Create another workflow'));fireEvent.click(screen.getByRole('button',{name:'Create workflow'}));
 await waitFor(()=>expect(screen.getByRole('textbox',{name:'Workflow name'})).toHaveValue('Recovered creation'));expect(owner.create).toHaveBeenCalledTimes(1);expect(owner.create.mock.calls[0][4]).toEqual(expect.any(String));
});

it('retries an unconfirmed creation with the original ID and payload',async()=>{
 owner.create.mockRejectedValue(new Error('Lost response'));owner.draft.mockImplementation(async id=>{if(id==='BELTS')return drafts.BELTS;throw {response:{status:404}};});render(<WorkflowConfigurator/>);await screen.findByRole('textbox',{name:'Workflow name'});fireEvent.click(screen.getByText('Create another workflow'));fireEvent.change(screen.getByRole('textbox',{name:'New workflow name'}),{target:{value:'Original operation'}});fireEvent.click(screen.getByRole('button',{name:'Create workflow'}));await screen.findByRole('button',{name:'Retry same creation'});await waitFor(()=>expect(screen.getByRole('button',{name:'Retry same creation'})).toBeEnabled());
 const first=owner.create.mock.calls[0];fireEvent.change(screen.getByRole('textbox',{name:'New workflow name'}),{target:{value:'Changed form'}});fireEvent.click(screen.getByRole('button',{name:'Retry same creation'}));await waitFor(()=>expect(owner.create).toHaveBeenCalledTimes(2));expect(owner.create.mock.calls[1]).toEqual(first);
});
it('rereads category assignment after an activation response is lost',async()=>{
 const extra={...categories[0],code:'NEW_CONFIG',label:'New Config',workflowDefinition:null,orderCode:'NC'};drafts.NEW_CONFIG={...drafts.BELTS,id:'NEW_CONFIG',scope:{...drafts.BELTS.scope,categoryCode:'NEW_CONFIG'}};
 const fresh={...extra,workflowDefinition:'GENERAL_ITEM_ORDER_WORKFLOW' as const};owner.categories.mockResolvedValueOnce([extra] as never).mockResolvedValueOnce([extra] as never).mockResolvedValue([fresh] as never);owner.list.mockResolvedValue([drafts.NEW_CONFIG]);owner.draft.mockResolvedValue(drafts.NEW_CONFIG);owner.assignCategory.mockRejectedValue(new Error('Lost activation response'));
 render(<WorkflowConfigurator/>);await screen.findByRole('textbox',{name:'Workflow name'});fireEvent.click(screen.getByRole('button',{name:'Enable workflow'}));await screen.findByText(/Category workflow enabled/);expect(owner.assignCategory).toHaveBeenCalledTimes(1);expect(owner.categories).toHaveBeenCalledTimes(3);expect(screen.queryByRole('button',{name:'Enable workflow'})).not.toBeInTheDocument();
});
// The shipped system stage, as operations-service loads it (quotation and billing PR 3).
const {readFileSync}=await vi.importActual<{readFileSync:(path:string,encoding:string)=>string}>('node:fs');
const {cwd}=await vi.importActual<{cwd:()=>string}>('node:process');
const QUOTATION_SPEC=normaliseTemplate({steps:[JSON.parse(readFileSync(`${cwd()}/../services/operations-service/src/main/resources/workflow-configuration/system-stages/QUOTATION_BILLING.json`,'utf8'))]}).steps[0];
it('offersQuotationStage',async()=>{
 const sys=(code:string,title:string,order:number):WorkflowStage=>{const stage=newStage(title,'INTAKE');return {...stage,key:`sys:${code}`,spec:{...stage.spec,code,order}};};
 const fliers={code:'FLIERS',label:'Fliers',active:true,sortOrder:1,workflowDefinition:'FLIER_ORDER_WORKFLOW' as const,orderCode:'FE',itemNoun:'flier'};
 owner.categories.mockResolvedValue([{...fliers,emoji:'',description:'',orderType:'One-time',formEnabled:true}]);
 const scope:WorkflowScope={definitionId:'FLIER_ORDER_WORKFLOW',categoryCode:'FLIERS',customised:null};
 const stages=[sys('ORDER_DETAILS','Order details',1),sys('DESIGNING_ACTIVITY','Designing Activity',2),sys('CDR_CONVERSION','CDR Conversion',4)];
 drafts.FLIERS={id:'FLIERS',scope,protection:'FULL',draftVersion:3,document:{name:'Fliers run',introMessage:'',stages},assignedRevisionId:'old-revision',updatedAt:'2026-12-14T04:00:00Z',updatedBy:1};
 const quotation:WorkflowStage={key:'sys:QUOTATION_BILLING',spec:{...QUOTATION_SPEC,order:3},fieldOrder:[],checklistOrder:[],checklistItemKeys:{},requiredFields:[],approval:null};
 owner.palette.mockImplementation(async requested=>({scope:requested,stages:[stages[0],stages[1],quotation,stages[2]],requiredStageKeys:stages.map(stage=>stage.key),approvalRoles:['ASSIGNED_OPERATOR','OPERATOR_SUPERADMIN','SUPERADMIN'],maxStages:30,maxFields:50,maxChecklistItems:100}));
 render(<WorkflowConfigurator/>);await waitFor(()=>expect(screen.getByRole('textbox',{name:'Workflow name'})).toHaveValue('Fliers run'));
 const restore=screen.getByRole('combobox',{name:'Restore system stage'});
 expect(within(restore).getByRole('option',{name:'Quotation & Billing'})).toBeInTheDocument();
 fireEvent.change(restore,{target:{value:'sys:QUOTATION_BILLING'}});fireEvent.click(screen.getByRole('button',{name:'Restore stage'}));
 fireEvent.click(screen.getByRole('button',{name:'Save draft'}));
 // It goes back where the palette places it, after Designing Activity, with its card and gate intact.
 await waitFor(()=>expect(owner.save).toHaveBeenCalledWith('FLIERS',3,expect.objectContaining({stages:[
  expect.objectContaining({key:'sys:ORDER_DETAILS'}),expect.objectContaining({key:'sys:DESIGNING_ACTIVITY'}),
  expect.objectContaining({key:'sys:QUOTATION_BILLING',spec:expect.objectContaining({title:'Quotation & Billing',icon:'Receipt',
   blocks:[expect.objectContaining({type:'QUOTATION',title:'Quotation & Billing'})],gates:[expect.objectContaining({type:'QUOTATION_ACCEPTED'})]})}),
  expect.objectContaining({key:'sys:CDR_CONVERSION'})]})));
 // The layout preview has no order, so the card says what it holds instead of reading a quotation.
 fireEvent.click(screen.getByRole('button',{name:'Preview draft'}));const preview=await screen.findByRole('dialog',{name:'Workflow preview'});
 fireEvent.change(within(preview).getByRole('combobox',{name:'Preview stage'}),{target:{value:'3'}});
 expect(within(preview).getByRole('heading',{name:'Step 3: Quotation & Billing'})).toBeInTheDocument();
 expect(within(preview).getByText(/The order's quotation appears here/)).toBeInTheDocument();
 expect(within(preview).queryByRole('region',{name:'Quotation'})).not.toBeInTheDocument();
});
