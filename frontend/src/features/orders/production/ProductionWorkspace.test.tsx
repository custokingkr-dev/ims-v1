import {cleanup,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import {ProductionWorkspace} from './ProductionWorkspace';
import {productionApi,type ProductionOrder} from './api';
vi.mock('./api',async load=>({...await load<typeof import('./api')>(),productionApi:{get:vi.fn(),action:vi.fn()}}));
vi.mock('../../../contexts/AuthContext',()=>({useAuth:()=>({user:{role:'OPERATIONS',userId:42}})}));
vi.mock('../../../hooks/usePermissions',()=>({usePermissions:()=>({can:()=>true})}));
vi.mock('./ProductionDesigns',()=>({ProductionDesigns:()=>null}));
vi.mock('../workflow/OrderDetailsActions',()=>({OrderPdfActions:()=>null}));
const order:ProductionOrder={orderId:'A',orderNumber:'TIE-1',categoryCode:'TIES',schoolId:7,schoolName:'School',orderedCount:6,placedAt:'2026-12-16T10:00:00Z',timeZone:'Asia/Kolkata',status:'IN_PROGRESS',version:1,tracks:['READYMADE','COTTON'].map((key,index)=>({key,label:key,orderedCount:3,lineKeys:[key],revisionId:'revision',version:1,currentStage:'DETAILS',completedStages:0,stages:[{key:'DETAILS',title:'Details',slaHours:2,status:'IN_PROGRESS',version:index+3,fields:[{key:'reference',label:'Reference',type:'TEXT',required:true}],checks:[],data:{reference:''},canSave:true,canComplete:true,canApprove:true,canReopen:false,errors:[]}]})),history:[]};
beforeEach(()=>{vi.clearAllMocks();vi.mocked(productionApi.get).mockResolvedValue(order);});afterEach(cleanup);
it('keeps sibling edits separate and binds each action to the displayed stage version',async()=>{
 vi.mocked(productionApi.action).mockResolvedValue({...order,version:2});render(<ProductionWorkspace initial={order} onBack={()=>{}}/>);
 fireEvent.change(screen.getByLabelText('Reference'),{target:{value:'Readymade ref'}});fireEvent.click(screen.getByRole('tab',{name:/COTTON/}));fireEvent.change(screen.getByLabelText('Reference'),{target:{value:'Cotton ref'}});fireEvent.click(screen.getByRole('tab',{name:/READYMADE/}));expect(screen.getByLabelText('Reference')).toHaveValue('Readymade ref');
 fireEvent.click(screen.getByRole('button',{name:'Save stage'}));await waitFor(()=>expect(productionApi.action).toHaveBeenCalledOnce());expect(productionApi.action).toHaveBeenCalledWith('A','READYMADE','DETAILS',expect.objectContaining({action:'SAVE',expectedVersion:3,requestId:expect.any(String),values:{reference:'Readymade ref'}}));
 expect(screen.queryByRole('button',{name:'Approve'})).not.toBeInTheDocument();
});
it('requires a refresh after an unconfirmed response and never automatically replays the action',async()=>{
 vi.mocked(productionApi.action).mockRejectedValue(new Error('network'));render(<ProductionWorkspace initial={order} onBack={()=>{}}/>);fireEvent.click(screen.getByRole('button',{name:'Save stage'}));await screen.findByText(/outcome is unconfirmed/i);expect(screen.getByRole('button',{name:'Save stage'})).toBeDisabled();expect(productionApi.action).toHaveBeenCalledOnce();fireEvent.click(screen.getByRole('button',{name:'Refresh production'}));await waitFor(()=>expect(productionApi.get).toHaveBeenCalledOnce());expect(productionApi.action).toHaveBeenCalledOnce();
});

it('retains the original version of unsaved sibling edits when another action refreshes the order',async()=>{
 const changed=structuredClone(order);changed.tracks[1].stages[0].version=9;vi.mocked(productionApi.action).mockResolvedValue(changed);render(<ProductionWorkspace initial={order} onBack={()=>{}}/>);
 fireEvent.click(screen.getByRole('tab',{name:/COTTON/}));fireEvent.change(screen.getByLabelText('Reference'),{target:{value:'Old version edit'}});fireEvent.click(screen.getByRole('tab',{name:/READYMADE/}));fireEvent.click(screen.getByRole('button',{name:'Save stage'}));await waitFor(()=>expect(productionApi.action).toHaveBeenCalledOnce());fireEvent.click(screen.getByRole('tab',{name:/COTTON/}));fireEvent.click(screen.getByRole('button',{name:'Save stage'}));await waitFor(()=>expect(productionApi.action).toHaveBeenCalledTimes(2));expect(vi.mocked(productionApi.action).mock.calls[1][3].expectedVersion).toBe(4);
});

it('names checklist requirements consistently after saving and after a refused completion', async () => {
 const initial = structuredClone(order);
 const stage = initial.tracks[0].stages[0];
 stage.status = 'ACTIVE';
 stage.checks = [
  {key: 'specificationsVerified', label: 'specifications Verified', required: true},
  {key: 'designsVerified', label: 'designs Verified', required: true},
 ];
 stage.errors = ['specificationsVerified must be confirmed', 'designsVerified must be confirmed'];
 const saved = structuredClone(initial);
 const savedStage = saved.tracks[0].stages[0];
 savedStage.version++;
 savedStage.data.specificationsVerified = true;
 savedStage.errors = ['designsVerified must be confirmed'];
 vi.mocked(productionApi.action).mockResolvedValueOnce(saved).mockRejectedValueOnce({
  response: {status: 400, data: {message: 'designsVerified must be confirmed; Confirm the current design before continuing'}},
 });
 render(<ProductionWorkspace initial={initial} onBack={() => {}} />);
 expect(screen.getByText('Confirm “Specifications verified”.')).toBeVisible();
 fireEvent.click(screen.getByRole('checkbox', {name: /Specifications verified/}));
 fireEvent.click(screen.getByRole('button', {name: 'Save stage'}));
 await screen.findByText('Stage saved.');
 expect(screen.queryByText('Confirm “Specifications verified”.')).not.toBeInTheDocument();
 expect(screen.getByText('Confirm “Designs verified”.')).toBeVisible();
 expect(vi.mocked(productionApi.action).mock.calls[0][3].values).toMatchObject({specificationsVerified: true});
 fireEvent.click(screen.getByRole('button', {name: 'Complete stage'}));
 await screen.findByText('Confirm “Designs verified”. Confirm the current design before continuing.');
 expect(screen.queryByText(/designsVerified/)).not.toBeInTheDocument();
});
