import {cleanup,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {afterEach,expect,it,vi} from 'vitest';
import api from '../../../services/api';
import {ProductionMigrationReview} from './ProductionMigrationReview';
vi.mock('../../../services/api',()=>({default:{post:vi.fn()}}));afterEach(()=>{cleanup();vi.clearAllMocks();});
it('shows the concrete date and membership review then applies only the captured owner preview',async()=>{
 vi.mocked(api.post).mockResolvedValueOnce({data:{orderId:'A',eligible:true,expectedVersion:7,previewId:'preview-7',targetRevisions:{STANDARD:'revision-2'},blockers:[],tracks:[{key:'STANDARD',lineKeys:['line-1'],orderedCount:3}],beforeEstimatedCompletionDate:'2026-12-20',afterEstimatedCompletionDate:'2026-12-22'}}).mockResolvedValueOnce({data:{orderId:'A'}});
 render(<ProductionMigrationReview/>);fireEvent.change(screen.getByLabelText('Existing order ID'),{target:{value:'A'}});fireEvent.click(screen.getByRole('button',{name:'Preview production upgrade'}));await screen.findByText(/2026-12-20/);fireEvent.click(screen.getByRole('button',{name:'Apply reviewed production upgrade'}));await waitFor(()=>expect(api.post).toHaveBeenCalledWith('/workflows/production-orders/A/migration/apply',{expectedVersion:7,requestId:expect.any(String),previewId:'preview-7',targetRevisions:{STANDARD:'revision-2'}}));
});
