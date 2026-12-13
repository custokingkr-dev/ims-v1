import {cleanup,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import {SignOffBlock} from './SignOffBlocks';
import {StageContext,type StageContextValue} from './shared';
import type {WorkflowContextValue} from '../context';
import {makeView,normaliseTemplate} from '../testFixtures';
import type {BlockSpec} from '../types';
const state=vi.hoisted(()=>({workflow:{} as WorkflowContextValue}));
vi.mock('../context',()=>({useWorkflow:()=>state.workflow}));
const owner={approveStage:vi.fn(),requestStageChanges:vi.fn(),signOff:vi.fn()};
const template=normaliseTemplate({definitionId:'GENERAL_ITEM_ORDER_WORKFLOW',title:'Inspection',introMessage:'',steps:[{order:1,code:'INSPECTION',title:'Inspection',phase:'PRODUCTION',description:'Inspect the batch',fields:{},checklists:{},gates:[{type:'SIGNED_OFF'}],blocks:[{type:'SIGN_OFF'}],signOff:{label:'Approve stage',role:'SUPERADMIN',banner:'Stage approval is required',approverRole:'OPERATOR_SUPERADMIN',commentRequired:true}}]});
const block:BlockSpec={type:'SIGN_OFF',title:null,fields:null,checklist:null,save:null,categories:null,suggestedByItem:null};
let stage:StageContextValue;
beforeEach(()=>{
 vi.clearAllMocks();const view=makeView(template,{operatorSuperadmin:true,steps:{1:{can:{canEdit:false,canComplete:false,canReopen:false,canSignOff:true,canAddNote:false,canRequestReview:false}}}});
 owner.approveStage.mockResolvedValue(view);owner.requestStageChanges.mockResolvedValue(view);
 state.workflow={view,busy:false,api:owner,mutate:vi.fn(async action=>action())} as unknown as WorkflowContextValue;
 stage={stage:{view:view.steps[0],spec:{...template.steps[0],signOff:{label:'Approve stage',role:'SUPERADMIN',banner:'Approval required',approverRole:'OPERATOR_SUPERADMIN',commentRequired:true}}},editable:false,draft:{},setDraft:vi.fn(),saveFields:vi.fn(),saveData:vi.fn(),flush:vi.fn(async()=>({...view.steps[0],version:view.steps[0].version+2}))};
});
afterEach(cleanup);
it('requires the configured comment and sends approval with the version produced by flushing fields',async()=>{
 render(<StageContext.Provider value={stage}><SignOffBlock block={block}/></StageContext.Provider>);
 expect(screen.getByRole('button',{name:'Approve stage'})).toBeDisabled();fireEvent.change(screen.getByRole('textbox',{name:/Approval comment/}),{target:{value:' Inspected batch '}});fireEvent.click(screen.getByRole('button',{name:'Approve stage'}));
 await waitFor(()=>expect(owner.approveStage).toHaveBeenCalledWith(state.workflow.view.orderId,1,'Inspected batch',stage.stage.view.version+2));expect(stage.flush).toHaveBeenCalledTimes(1);expect(owner.signOff).not.toHaveBeenCalled();
});
it('requires a reason for changes and never approves or saves unrelated field drafts',async()=>{
 render(<StageContext.Provider value={stage}><SignOffBlock block={block}/></StageContext.Provider>);expect(screen.getByRole('button',{name:'Request changes'})).toBeDisabled();
 fireEvent.change(screen.getByRole('textbox',{name:/Approval comment/}),{target:{value:'Replace the label'}});fireEvent.click(screen.getByRole('button',{name:'Request changes'}));
 await waitFor(()=>expect(owner.requestStageChanges).toHaveBeenCalledWith(state.workflow.view.orderId,1,'Replace the label',stage.stage.view.version));expect(owner.approveStage).not.toHaveBeenCalled();expect(stage.flush).not.toHaveBeenCalled();
});
