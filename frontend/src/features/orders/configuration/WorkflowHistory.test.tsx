import {cleanup,fireEvent,render,screen} from '@testing-library/react';
import {afterEach,expect,it,vi} from 'vitest';
import {configurationApi} from './api';
import {WorkflowHistory} from './WorkflowHistory';
import {newStage} from './model';
vi.mock('./api',async original=>({...await original<typeof import('./api')>(),configurationApi:{history:vi.fn()}}));
afterEach(cleanup);
it('loads history on demand and shows original stage labels, values and approval time read-only',async()=>{
 const stage=newStage('Earlier packing');stage.spec.fields={batch:{kind:'TEXT',label:'Batch reference',placeholder:null,min:null,max:100,choices:null,legacy:false}};
 vi.mocked(configurationApi.history).mockResolvedValue([{previewId:'preview',sourceRevisionId:'old',targetRevisionId:'new',actorId:7,at:'2026-12-14T04:00:00Z',plan:{} as never,snapshot:{sourceWorkflow:{document:{name:'Original belt workflow',stages:[stage]}},steps:[{step_order:1,status:'ACTIVE',data:{batch:'Batch 17',signOff:{by:42,at:'2026-12-13T04:00:00Z',comment:'Earlier approval',proofHash:'PRIVATE_PROOF'}}}]}}]);
 render(<WorkflowHistory orderId="ORDER-1"/>);expect(configurationApi.history).not.toHaveBeenCalled();fireEvent.click(screen.getByRole('button',{name:'Workflow history'}));await screen.findByText('Earlier packing');expect(screen.getByText('Batch 17')).toBeInTheDocument();expect(screen.getByText(/Earlier approval by user 42/)).toBeInTheDocument();expect(screen.queryByText(/PRIVATE_PROOF/)).not.toBeInTheDocument();expect(screen.queryByRole('button',{name:/Approve|Save|Complete/})).not.toBeInTheDocument();
});
