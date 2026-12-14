import {cleanup,fireEvent,render,screen,waitFor,within} from '@testing-library/react';
import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import {WorkflowConfigurator} from './WorkflowConfigurator';
import {configurationApi} from './api';
import {newStage} from './model';
import type {CompiledWorkflow,WorkflowDraft,WorkflowRevision,WorkflowScope} from './api';
vi.mock('./api',async importOriginal=>{const actual=await importOriginal<typeof import('./api')>();return {...actual,configurationApi:Object.fromEntries(Object.keys(actual.configurationApi).map(name=>[name,vi.fn()]))};});
const owner=vi.mocked(configurationApi);
const categories=[{code:'BELTS',label:'Belts',active:true,sortOrder:1,workflowDefinition:'GENERAL_ITEM_ORDER_WORKFLOW' as const,orderCode:'BL',itemNoun:'belt'},{code:'TIES',label:'Ties',active:true,sortOrder:2,workflowDefinition:'GENERAL_ITEM_ORDER_WORKFLOW' as const,orderCode:'TI',itemNoun:'tie'}];
const drafts:Record<string,WorkflowDraft>={};
const compile=(draft:WorkflowDraft):CompiledWorkflow=>({document:draft.document,template:{definitionId:draft.scope.definitionId,title:draft.document.name,introMessage:'',steps:draft.document.stages.map(stage=>stage.spec)},stageKeys:Object.fromEntries(draft.document.stages.map((stage,index)=>[index+1,stage.key])),ruleHashes:{}});
beforeEach(()=>{
 vi.resetAllMocks();for(const category of categories){const scope:WorkflowScope={definitionId:category.workflowDefinition,categoryCode:category.code,customised:null};drafts[category.code]={id:category.code,scope,protection:'FULL',draftVersion:3,document:{name:`${category.label} run`,introMessage:'',stages:[newStage('Order details'),newStage('Delivery')]},assignedRevisionId:'old-revision',updatedAt:'2026-12-14T04:00:00Z',updatedBy:1};}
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
