import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import api from '../../../services/api';
import { OrderDetailsActions, OPERATIONS_DESIGN_FOLDER } from './OrderDetailsActions';

const state=vi.hoisted(()=>({id:'CK-1',role:'OPERATIONS',preview:false,loaded:true}));
vi.mock('./context',()=>({useWorkflow:()=>({view:{orderId:state.id},summary:state.loaded?{orderId:state.id,orderNumber:'FX-TEST-1'}:null,user:{role:state.role},preview:state.preview})}));
vi.mock('../../../services/api',()=>({default:{get:vi.fn()}}));
beforeEach(()=>{state.id='CK-1';state.role='OPERATIONS';state.preview=false;state.loaded=true;vi.clearAllMocks();URL.createObjectURL=vi.fn(()=> 'blob:export');URL.revokeObjectURL=vi.fn();vi.spyOn(HTMLAnchorElement.prototype,'click').mockImplementation(()=>{});});
afterEach(()=>{cleanup();vi.restoreAllMocks();});

it.each(['OPERATIONS','OPERATOR_SUPERADMIN'])('shows the manual upload destination and exact naming note to %s',role=>{
  state.role=role;render(<OrderDetailsActions/>);
  expect(screen.getByRole('link',{name:/Upload images in Google Drive/})).toHaveAttribute('href',OPERATIONS_DESIGN_FOLDER);
  expect(screen.getByRole('link')).toHaveAttribute('rel','noopener noreferrer');
  expect(screen.getByText('SCHOOL_NAME_ORDER_NO_DDMMYYY')).toBeInTheDocument();
  expect(screen.getByText(/do not automatically appear/)).toBeInTheDocument();
});
it('keeps the manual upload shortcut scoped to the requested operational roles',()=>{
  state.role='SUPERADMIN';render(<OrderDetailsActions/>);expect(screen.queryByRole('link')).toBeNull();
});
it('offers PDF only and downloads from the authorized order endpoint',async()=>{
  vi.mocked(api.get).mockResolvedValue({data:new Blob(['file'])});render(<OrderDetailsActions/>);
  expect(screen.queryByRole('button',{name:'Export Excel'})).toBeNull();
  fireEvent.click(screen.getByRole('button',{name:'Export PDF'}));
  await waitFor(()=>expect(HTMLAnchorElement.prototype.click).toHaveBeenCalledTimes(1));
  expect(api.get).toHaveBeenCalledWith('/catalog/orders/CK-1/export',{params:{format:'pdf',portalOrigin:window.location.origin},responseType:'blob'});
});
it('does not repeat an in-flight export and reports a failed download',async()=>{
  let reject!:(error:Error)=>void;vi.mocked(api.get).mockReturnValue(new Promise((_,fail)=>{reject=fail;}));render(<OrderDetailsActions/>);
  fireEvent.click(screen.getByRole('button',{name:'Export PDF'}));fireEvent.click(screen.getByRole('button',{name:'Export PDF'}));expect(api.get).toHaveBeenCalledTimes(1);
  await act(async()=>reject(new Error('private transport detail')));expect(await screen.findByRole('alert')).toHaveTextContent('could not be exported');expect(screen.queryByText('private transport detail')).toBeNull();
});
it('discards a late export after leaving the order',async()=>{
  let resolve!:(value:{data:Blob})=>void;vi.mocked(api.get).mockReturnValue(new Promise(done=>{resolve=done;}));const page=render(<OrderDetailsActions/>);
  fireEvent.click(screen.getByRole('button',{name:'Export PDF'}));state.id='CK-2';page.rerender(<OrderDetailsActions/>);
  await act(async()=>resolve({data:new Blob(['old'])}));expect(URL.createObjectURL).not.toHaveBeenCalled();expect(screen.getByRole('button',{name:'Export PDF'})).toBeEnabled();
});
it('disables exports without a loaded order or in a layout preview',()=>{
  state.loaded=false;const page=render(<OrderDetailsActions/>);expect(screen.getByRole('button',{name:'Export PDF'})).toBeDisabled();
  state.loaded=true;state.preview=true;page.rerender(<OrderDetailsActions/>);expect(screen.getByRole('button',{name:'Export PDF'})).toBeDisabled();
});
