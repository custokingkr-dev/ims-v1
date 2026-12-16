import {cleanup,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {afterEach,expect,it,vi} from 'vitest';
import {ProductionSetup} from './ProductionSetup';
import {productionApi} from './api';
vi.mock('../../../contexts/AuthContext',()=>({useAuth:()=>({user:{role:'OPERATOR_SUPERADMIN'}})}));
vi.mock('../../../hooks/usePermissions',()=>({usePermissions:()=>({can:()=>true})}));
vi.mock('./api',()=>({productionApi:{profiles:vi.fn(),preview:vi.fn(),publish:vi.fn()}}));
afterEach(()=>{cleanup();vi.clearAllMocks();});
it('previews edited timings and requires that exact preview before publishing',async()=>{
 const profile={key:'MEDALS',categoryCode:'MEDALS',label:'Medals',version:2,revisionId:'rev2',variant:'',stages:[{key:'ORDER_DETAILS',title:'Order Details',slaHours:2,fields:[],checks:[]}]};
 vi.mocked(productionApi.profiles).mockResolvedValue([profile] as never);vi.mocked(productionApi.preview).mockResolvedValue({valid:true,stages:profile.stages,errors:[]});vi.mocked(productionApi.publish).mockResolvedValue({...profile,version:3});render(<ProductionSetup/>);
 const hours=await screen.findByLabelText('Order Details SLA hours');fireEvent.change(hours,{target:{value:'5'}});expect(screen.getByRole('button',{name:'Publish production revision'})).toBeDisabled();fireEvent.click(screen.getByRole('button',{name:'Preview production revision'}));await waitFor(()=>expect(screen.getByRole('button',{name:'Publish production revision'})).not.toBeDisabled());fireEvent.click(screen.getByRole('button',{name:'Publish production revision'}));await waitFor(()=>expect(productionApi.publish).toHaveBeenCalledWith(expect.objectContaining({version:2}),expect.arrayContaining([expect.objectContaining({slaHours:5})]),expect.any(String),undefined));
});

it('publishes explicit deduplicated choices for a custom Select control',async()=>{
 const profile={key:'MEDALS',categoryCode:'MEDALS',label:'Medals',version:2,revisionId:'rev2',variant:'',stages:[{key:'ORDER_DETAILS',title:'Order Details',slaHours:2,fields:[],checks:[]}]};vi.mocked(productionApi.profiles).mockResolvedValue([profile] as never);vi.mocked(productionApi.preview).mockResolvedValue(profile);vi.mocked(productionApi.publish).mockResolvedValue({...profile,version:3});render(<ProductionSetup/>);fireEvent.click(await screen.findByRole('button',{name:'Add field to Order Details'}));fireEvent.change(screen.getByRole('combobox',{name:/custom_.* type/}),{target:{value:'SELECT'}});fireEvent.change(screen.getByLabelText('Choices (one per line)'),{target:{value:'PRINT\nPASTE\nPRINT'}});fireEvent.click(screen.getByRole('button',{name:'Preview production revision'}));await waitFor(()=>expect(screen.getByRole('button',{name:'Publish production revision'})).not.toBeDisabled());fireEvent.click(screen.getByRole('button',{name:'Publish production revision'}));await waitFor(()=>expect(productionApi.publish).toHaveBeenCalled());expect(vi.mocked(productionApi.publish).mock.calls[0][1][0].fields[0].options).toEqual(['PRINT','PASTE']);
});
