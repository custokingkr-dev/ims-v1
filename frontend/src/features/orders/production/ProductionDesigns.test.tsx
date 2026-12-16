import {cleanup,render,screen} from '@testing-library/react';
import {afterEach,expect,it,vi} from 'vitest';
import {getFormOrder} from '../../catalog/api';
import type {ProductionOrder,ProductionTrack} from './api';
import {ProductionDesigns} from './ProductionDesigns';
vi.mock('../../../contexts/AuthContext',()=>({useAuth:()=>({user:{role:'OPERATOR_SUPERADMIN'}})}));
vi.mock('../../catalog/api',()=>({getFormOrder:vi.fn()}));
vi.mock('../workflow/context',()=>({useDesignFiles:()=>({files:[],error:'',reload:vi.fn()})}));
afterEach(()=>{cleanup();vi.resetAllMocks();});
it.each(['READYMADE','COTTON'])('explains the verified-intake reopen requirement for %s references',async key=>{
 vi.mocked(getFormOrder).mockResolvedValue({lines:[],orderSelections:{}} as never);
 const track={key,label:key,lineKeys:['member'],revisionId:'revision',stages:[{key:'ORDER_DETAILS',status:'COMPLETED'}]} as ProductionTrack;
 render(<ProductionDesigns order={{orderId:'A',categoryCode:'TIES',status:'IN_PROGRESS',version:1} as ProductionOrder} track={track} onChanged={async()=>{}}/>);
 await screen.findByText('Operator Superadmin must reopen verified Order Details before replacing references.');
});
