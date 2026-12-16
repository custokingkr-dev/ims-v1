import {cleanup,render,screen,waitFor} from '@testing-library/react';
import {afterEach,expect,it,vi} from 'vitest';
import {OrderDetailEntry} from '../workflow/OrderDetailEntry';
import {productionApi} from './api';
import {workflowApi} from '../workflow/api';
vi.mock('../../../contexts/AuthContext',()=>({useAuth:()=>({user:{role:'OPERATIONS'}})}));
vi.mock('../../../hooks/usePermissions',()=>({usePermissions:()=>({can:()=>true})}));
vi.mock('./api',()=>({productionApi:{get:vi.fn()}}));
vi.mock('../workflow/api',async load=>({...await load<typeof import('../workflow/api')>(),workflowApi:{runtime:vi.fn()}}));
vi.mock('./ProductionWorkspace',()=>({ProductionWorkspace:()=> <p>Independent production tracks</p>}));
afterEach(()=>{cleanup();vi.clearAllMocks();});
it('selects the actual owner execution and never opens a legacy runtime',async()=>{
 vi.mocked(productionApi.get).mockResolvedValue({orderId:'A'} as never);render(<OrderDetailEntry orderId="A" trackerManaged onBack={()=>{}}/>);await screen.findByText('Independent production tracks');expect(workflowApi.runtime).not.toHaveBeenCalled();
});
it('falls back only after a real owner 404 and keeps owner denials visible',async()=>{
 vi.mocked(productionApi.get).mockRejectedValue({response:{status:403,data:{message:'School scope denied'}}});render(<OrderDetailEntry orderId="A" trackerManaged onBack={()=>{}}/>);await screen.findByText('School scope denied');expect(workflowApi.runtime).not.toHaveBeenCalled();
 cleanup();vi.mocked(productionApi.get).mockRejectedValue({response:{status:404}});vi.mocked(workflowApi.runtime).mockRejectedValue(new Error('Legacy reached'));render(<OrderDetailEntry orderId="B" trackerManaged onBack={()=>{}}/>);await waitFor(()=>expect(workflowApi.runtime).toHaveBeenCalledWith('B'));
});
