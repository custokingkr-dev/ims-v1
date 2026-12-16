import {cleanup,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {afterEach,expect,it,vi} from 'vitest';
import {WorkbookImport} from './WorkbookImport';
import {tieDefinition} from './catalogTestFixtures';
import api from '../../services/api';
vi.mock('../../services/api',()=>({default:{post:vi.fn()}}));
afterEach(()=>{cleanup();vi.clearAllMocks();});
it('previews only and requires explicit corrected row confirmation before adding any lines',async()=>{
 const confirmed=vi.fn();vi.mocked(api.post).mockResolvedValue({data:{fileName:'ties.xlsx',sha256:'hash',categoryCode:'TIES',orderSelections:{},lines:[{sourceSheet:'Sheet1',sourceRow:2,lineKey:'row-2',selections:{TIE_TYPE:'READYMADE',LENGTH:'',CATEGORY_TEXT:'Primary'},bookCount:4,pageCount:1,errors:['Select a supported length.']}],errors:['Sheet1 row 2: Select a supported length.'],warnings:[],images:[]}});
 render(<WorkbookImport category="TIES" definition={tieDefinition} schoolId={7} onConfirm={confirmed}/>);
 fireEvent.change(screen.getByLabelText('Import workbook'),{target:{files:[new File(['data'],'ties.xlsx')]}});
 await screen.findByText('Select a supported length.');expect(confirmed).not.toHaveBeenCalled();expect(screen.getByRole('button',{name:'Confirm import'})).toBeDisabled();
 expect(api.post).toHaveBeenCalledWith('/catalog/orders/workbook-preview',expect.any(FormData),expect.objectContaining({params:expect.objectContaining({category:'TIES',schoolId:7})}));
 fireEvent.change(screen.getByLabelText('Row 2 Length'),{target:{value:tieDefinition.groups.find(g=>g.code==='LENGTH')!.options[0].code}});
 fireEvent.click(screen.getByRole('button',{name:'Use corrected row 2'}));fireEvent.click(screen.getByRole('button',{name:'Confirm import'}));
 await waitFor(()=>expect(confirmed).toHaveBeenCalledOnce());expect(api.post).toHaveBeenCalledTimes(1);
});
it('does not offer confirmation for a blank Medal specification',async()=>{
 vi.mocked(api.post).mockResolvedValue({data:{fileName:'medals.xlsx',sha256:'h',categoryCode:'MEDALS',orderSelections:{},lines:[],errors:['This is a blank specification. Enter quantities in the native form.'],warnings:[],images:[]}});
 render(<WorkbookImport category="MEDALS" definition={tieDefinition} schoolId={7} onConfirm={vi.fn()}/>);
 fireEvent.change(screen.getByLabelText('Import workbook'),{target:{files:[new File(['data'],'medals.xlsx')]}});
 await screen.findByText(/blank specification/);expect(screen.getByRole('button',{name:'Confirm import'})).toBeDisabled();
});

it('drops a delayed workbook preview when school scope changes',async()=>{
 let resolve:(value:unknown)=>void=()=>{};vi.mocked(api.post).mockImplementationOnce(()=>new Promise(done=>{resolve=done;}) as never);const confirmed=vi.fn();const page=render(<WorkbookImport category="TIES" definition={tieDefinition} schoolId={7} onConfirm={confirmed}/>);fireEvent.change(screen.getByLabelText('Import workbook'),{target:{files:[new File(['data'],'ties.xlsx')]}});page.rerender(<WorkbookImport category="TIES" definition={tieDefinition} schoolId={8} onConfirm={confirmed}/>);resolve({data:{fileName:'foreign.xlsx',sha256:'h',categoryCode:'TIES',orderSelections:{},lines:[],errors:[],warnings:[],images:[]}});await waitFor(()=>expect(screen.queryByText('foreign.xlsx')).not.toBeInTheDocument());expect(confirmed).not.toHaveBeenCalled();expect(screen.getByLabelText('Import workbook')).toHaveAttribute('accept','.xlsx');
});
it('corrects Medal per-order sources within the workbook review before confirmation',async()=>{
 const definition={...tieDefinition,category:{...tieDefinition.category,code:'MEDALS'},groups:['RIBBON_SOURCE','HOOK_SOURCE'].map((code,index)=>({id:90+index,categoryCode:'MEDALS',code,label:index?'Hook source':'Ribbon source',scope:'ORDER' as const,level:index,required:false,active:true,selectionType:'SINGLE',options:['SCHOOL','CUSTOKING'].map((code,i)=>({id:i,groupId:90+index,code,label:code,specText:null,widthMm:null,heightMm:null,specStatus:'CONFIRMED' as const,sortOrder:i,active:true}))}))};
 const confirmed=vi.fn();vi.mocked(api.post).mockResolvedValue({data:{fileName:'medals.xlsx',sha256:'h',categoryCode:'MEDALS',orderSelections:{},lines:[{sourceSheet:'Sheet1',sourceRow:2,lineKey:'m-2',selections:{AWARD_TEXT:'Winner',GOLD_QTY:'3',SILVER_QTY:'0',BRONZE_QTY:'0',GOLD_STICKER_ONLY:'YES',RIBBON_TYPE:'SATIN_HALF_INCH',HOOK_NEEDED:'YES'},bookCount:3,pageCount:1,errors:['Choose ribbon supply source.']}],errors:['Sheet1 row 2: Choose ribbon supply source.'],warnings:[],images:[]}});
 render(<WorkbookImport category="MEDALS" definition={definition} schoolId={7} onConfirm={confirmed}/>);fireEvent.change(screen.getByLabelText('Import workbook'),{target:{files:[new File(['data'],'medals.xlsx')]}});fireEvent.change(await screen.findByLabelText('Import Ribbon source'),{target:{value:'SCHOOL'}});fireEvent.change(screen.getByLabelText('Import Hook source'),{target:{value:'CUSTOKING'}});fireEvent.click(screen.getByRole('button',{name:'Use corrected row 2'}));fireEvent.click(screen.getByRole('button',{name:'Confirm import'}));expect(confirmed).toHaveBeenCalledWith(expect.objectContaining({orderSelections:{RIBBON_SOURCE:'SCHOOL',HOOK_SOURCE:'CUSTOKING'}}),{});
});
