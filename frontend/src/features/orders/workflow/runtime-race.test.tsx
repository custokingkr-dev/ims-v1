import {act,cleanup,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import {OrderWorkflowPage} from './OrderWorkflowPage';
import {workflowApi} from './api';
import {makeSummary,makeView,normaliseTemplate} from './testFixtures';
import type {OrderWorkflowView} from './types';
import type {WorkflowRuntime} from '../../../generated/orderWorkflowClient';
const state=vi.hoisted(()=>({action:Promise.resolve({} as OrderWorkflowView)}));
vi.mock('../../../contexts/AuthContext',()=>({useAuth:()=>({user:{userId:42,role:'OPERATIONS',fullName:'Operator'}})}));
vi.mock('./api',async importOriginal=>{const actual=await importOriginal<typeof import('./api')>();const api={...actual.workflowApi,runtime:vi.fn(),summary:vi.fn(),designFiles:vi.fn(),vendors:vi.fn(),vendorCategories:vi.fn(),calls:vi.fn()};return {...actual,workflowApi:api,workflowApiForRevision:()=>api};});
vi.mock('./StagePanel',async()=>{
 const {useWorkflow}=await import('./context');
 return {StagePanel:()=>{const current=useWorkflow();return <div>
  <button onClick={()=>void current.mutate(()=>state.action)}>Save delayed action</button>
  <button onClick={()=>void current.reload()}>Reload runtime during action</button>
  <p data-testid="current-runtime">{current.template.title} / {current.view.steps[0].title}</p>
  <p data-testid="current-step-version">{current.view.steps[0].version}</p>
 </div>;}};
});
beforeEach(()=>{
 vi.clearAllMocks();vi.mocked(workflowApi.runtime).mockReset();vi.mocked(workflowApi.summary).mockResolvedValue(makeSummary());vi.mocked(workflowApi.designFiles).mockResolvedValue([]);vi.mocked(workflowApi.vendors).mockResolvedValue([]);vi.mocked(workflowApi.vendorCategories).mockResolvedValue([]);vi.mocked(workflowApi.calls).mockResolvedValue([]);
});
afterEach(cleanup);
const snapshot=(name:string,revisionId:string):WorkflowRuntime=>{
  const template=normaliseTemplate({definitionId:'GENERAL_ITEM_ORDER_WORKFLOW',title:name,introMessage:'',steps:[{order:1,code:'ORDER_DETAILS',title:name,description:'',phase:'INTAKE',blocks:[],fields:{},checklists:{},gates:[]}]});
  return {view:makeView(template,{orderId:'ORDER-A'}),template,revisionId,initialRevisionId:revisionId,configured:true,stageKeys:{1:'sys:ORDER_DETAILS'}};
 };
it('never merges an older successful mutation into a newer runtime revision',async()=>{
 const before=snapshot('Intake A','11111111-1111-4111-8111-111111111111'),after=snapshot('Intake B','22222222-2222-4222-8222-222222222222');
 after.view.version=before.view.version+1;vi.mocked(workflowApi.runtime).mockResolvedValueOnce(before).mockResolvedValue(after);vi.mocked(workflowApi.summary).mockResolvedValue(makeSummary());vi.mocked(workflowApi.designFiles).mockResolvedValue([]);vi.mocked(workflowApi.vendors).mockResolvedValue([]);vi.mocked(workflowApi.vendorCategories).mockResolvedValue([]);vi.mocked(workflowApi.calls).mockResolvedValue([]);
 let release!:(view:OrderWorkflowView)=>void;state.action=new Promise(resolve=>{release=resolve;});
 render(<OrderWorkflowPage orderId="ORDER-A" onBack={()=>{}}/>);await screen.findByText('Intake A / Intake A');fireEvent.click(screen.getByText('Save delayed action'));fireEvent.click(screen.getByText('Reload runtime during action'));await screen.findByText('Intake B / Intake B');
 await act(async()=>release(before.view));await waitFor(()=>expect(screen.getByTestId('current-runtime')).toHaveTextContent('Intake B / Intake B'));
});


it('does not replace a successful save with a read that began before that save', async () => {
 const initial=snapshot('Intake','11111111-1111-4111-8111-111111111111');
 let finishRead!:(value:WorkflowRuntime)=>void;
 vi.mocked(workflowApi.runtime).mockReset().mockResolvedValueOnce(initial).mockImplementationOnce(()=>new Promise(resolve=>{finishRead=resolve;}));
 const saved={...initial.view,steps:initial.view.steps.map(step=>({...step,version:step.version+1}))};state.action=Promise.resolve(saved);
 render(<OrderWorkflowPage orderId="ORDER-A" onBack={()=>{}}/>);await screen.findByText('Intake / Intake');fireEvent.click(screen.getByText('Reload runtime during action'));await waitFor(()=>expect(finishRead).toBeDefined());
 fireEvent.click(screen.getByText('Save delayed action'));await waitFor(()=>expect(screen.getByTestId('current-step-version')).toHaveTextContent(String(saved.steps[0].version)));
 await act(async()=>finishRead(initial));await waitFor(()=>expect(screen.getByTestId('current-step-version')).toHaveTextContent(String(saved.steps[0].version)));
});


it('accepts a genuinely newer migration snapshot even when its read began before our save completed', async () => {
 const initial=snapshot('Intake A','11111111-1111-4111-8111-111111111111');
 const migrated=snapshot('Intake B','22222222-2222-4222-8222-222222222222');migrated.view.version=initial.view.version+1;migrated.view.steps[0].version=10;
 let finishRead!:(value:WorkflowRuntime)=>void;
 vi.mocked(workflowApi.runtime).mockResolvedValueOnce(initial).mockImplementationOnce(()=>new Promise(resolve=>{finishRead=resolve;}));
 const saved={...initial.view,steps:initial.view.steps.map(step=>({...step,version:step.version+1}))};state.action=Promise.resolve(saved);
 render(<OrderWorkflowPage orderId="ORDER-A" onBack={()=>{}}/>);await screen.findByText('Intake A / Intake A');fireEvent.click(screen.getByText('Reload runtime during action'));await waitFor(()=>expect(finishRead).toBeDefined());
 fireEvent.click(screen.getByText('Save delayed action'));await waitFor(()=>expect(screen.getByTestId('current-step-version')).toHaveTextContent(String(saved.steps[0].version)));
 await act(async()=>finishRead(migrated));await screen.findByText('Intake B / Intake B');expect(screen.getByTestId('current-step-version')).toHaveTextContent('10');
});
