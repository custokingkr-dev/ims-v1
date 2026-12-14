import {cleanup,render,screen,waitFor} from '@testing-library/react';
import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import {OrderWorkflowPage} from './OrderWorkflowPage';
import {workflowApi,workflowApiForRevision} from './api';
import {makeSummary,makeView,normaliseTemplate} from './testFixtures';
import type {WorkflowRuntime} from '../../../generated/orderWorkflowClient';
const {readFileSync}=await vi.importActual<{readFileSync:(path:string,encoding:string)=>string}>('node:fs');
const {cwd}=await vi.importActual<{cwd:()=>string}>('node:process');
const template=normaliseTemplate(JSON.parse(readFileSync(`${cwd()}/../services/operations-service/src/main/resources/workflow-templates/GENERAL_ITEM_ORDER_WORKFLOW.json`,'utf8')));
const revision='11111111-1111-4111-8111-111111111111';
vi.mock('../../../contexts/AuthContext',()=>({useAuth:()=>({user:{role:'OPERATIONS',userId:42,fullName:'Operator'}})}));
vi.mock('./api',async importOriginal=>{
 const actual=await importOriginal<typeof import('./api')>();
 const fake={...actual.workflowApi,runtime:vi.fn(),view:vi.fn(),template:vi.fn(),summary:vi.fn(),designFiles:vi.fn(),uploadedDesignFiles:vi.fn(),vendors:vi.fn(),vendorCategories:vi.fn(),activity:vi.fn(),operators:vi.fn(),calls:vi.fn()};
 return {...actual,workflowApi:fake,workflowApiForRevision:vi.fn(()=>fake)};
});
const runtime=(orderId:string):WorkflowRuntime=>{
 const custom={...template,steps:template.steps.map(s=>s.order===2?{...s,title:'Studio review'}:s)};
 const view=makeView(custom,{orderId});return {view,template:custom,revisionId:revision,initialRevisionId:revision,configured:true,stageKeys:Object.fromEntries(custom.steps.map(s=>[s.order,`stage-${s.order}`]))};
};
beforeEach(()=>{
 vi.clearAllMocks();vi.mocked(workflowApi.runtime).mockImplementation(async id=>runtime(id));vi.mocked(workflowApi.view).mockRejectedValue(new Error('Legacy view must not be used'));vi.mocked(workflowApi.template).mockRejectedValue(new Error('Builtin template must not be used'));
 vi.mocked(workflowApi.summary).mockResolvedValue(makeSummary());vi.mocked(workflowApi.designFiles).mockResolvedValue([]);vi.mocked(workflowApi.uploadedDesignFiles).mockResolvedValue([]);vi.mocked(workflowApi.vendors).mockResolvedValue([]);vi.mocked(workflowApi.vendorCategories).mockResolvedValue([]);vi.mocked(workflowApi.operators).mockResolvedValue([]);vi.mocked(workflowApi.calls).mockResolvedValue([]);vi.mocked(workflowApi.activity).mockResolvedValue({entries:[],nextBefore:null});
});
afterEach(cleanup);
it('renders the pinned runtime and binds its actions without reading a separate builtin template',async()=>{
 render(<OrderWorkflowPage orderId="ORDER-A" onBack={()=>{}}/>);expect((await screen.findAllByText('Studio review')).length).toBeGreaterThan(0);expect(workflowApiForRevision).toHaveBeenCalledWith(revision);expect(workflowApi.view).not.toHaveBeenCalled();expect(workflowApi.template).not.toHaveBeenCalled();
});
it('ignores an earlier runtime response after switching orders and back',async()=>{
 let first:((value:WorkflowRuntime)=>void)|undefined;vi.mocked(workflowApi.runtime).mockImplementationOnce(()=>new Promise(resolve=>{first=resolve;}));
 const page=render(<OrderWorkflowPage orderId="ORDER-A" onBack={()=>{}}/>);await waitFor(()=>expect(workflowApi.runtime).toHaveBeenCalledWith('ORDER-A'));
 page.rerender(<OrderWorkflowPage orderId="ORDER-B" onBack={()=>{}}/>);await screen.findAllByText('Studio review');page.rerender(<OrderWorkflowPage orderId="ORDER-A" onBack={()=>{}}/>);await waitFor(()=>expect(workflowApi.runtime).toHaveBeenCalledTimes(3));
 const stale=runtime('ORDER-A');stale.template.steps[1]={...stale.template.steps[1],title:'Stale first response'};first?.(stale);await waitFor(()=>expect(screen.queryByText('Stale first response')).not.toBeInTheDocument());
});
