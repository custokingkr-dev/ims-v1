import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import api from '../../../services/api';
import { LineDesignUpload } from './LineDesignUpload';
const state=vi.hoisted(()=>({allowed:true,status:'ORDER_DETAILS',stageStatus:'ACTIVE',preview:false,run:vi.fn()}));
vi.mock('./context',()=>({useWorkflow:()=>({view:{orderId:'CK-1095',steps:[{status:state.stageStatus}]},summary:{status:state.status},user:{canUploadLineArtwork:state.allowed},busy:false,preview:state.preview,run:state.run,designFiles:{reload:async()=>{}}})}));
vi.mock('../../../services/api',()=>({default:{post:vi.fn()}}));
beforeEach(()=>{vi.clearAllMocks();state.allowed=true;state.status='ORDER_DETAILS';state.stageStatus='ACTIVE';state.preview=false;state.run.mockImplementation(async action=>{await action();return true;});URL.createObjectURL=vi.fn(()=> 'blob:selected');URL.revokeObjectURL=vi.fn();});
afterEach(cleanup);
it('uploads the missing second artwork to its own existing order line',async()=>{
  render(<LineDesignUpload lineKey="22222222-2222-4222-8222-222222222222" lineNo={2}/>);
  expect(screen.getByRole('button',{name:'Upload Line 2 design'})).toBeDisabled();
  const file=new File(['image'],'second.png',{type:'image/png'});
  fireEvent.change(within(screen.getByRole('region',{name:'Line 2 design upload'})).getByLabelText('Choose file'),{target:{files:[file]}});
  fireEvent.click(screen.getByRole('button',{name:'Upload Line 2 design'}));
  await waitFor(()=>expect(api.post).toHaveBeenCalledTimes(1));
  expect(vi.mocked(api.post).mock.calls[0][0]).toBe('/supply/orders/CK-1095/lines/22222222-2222-4222-8222-222222222222/design');
  expect((vi.mocked(api.post).mock.calls[0][1] as FormData).get('file')).toEqual(file);
});
it('keeps initial artwork edits within intake and authorized scope',()=>{
  state.allowed=false;const page=render(<LineDesignUpload lineKey="key" lineNo={2}/>);expect(screen.queryByRole('button')).toBeNull();
  state.allowed=true;state.status='PRODUCTION';page.rerender(<LineDesignUpload lineKey="key" lineNo={2}/>);expect(screen.queryByRole('button')).toBeNull();
  state.status='ORDER_DETAILS';state.preview=true;page.rerender(<LineDesignUpload lineKey="key" lineNo={2}/>);expect(screen.queryByRole('button')).toBeNull();
  state.preview=false;state.stageStatus='DONE';page.rerender(<LineDesignUpload lineKey="key" lineNo={2}/>);expect(screen.queryByRole('button')).toBeNull();
});
