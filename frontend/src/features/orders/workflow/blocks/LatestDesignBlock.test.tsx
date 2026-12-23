import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { BlockSpec, DesignFile } from '../types';
import { LatestDesignBlock } from './LatestDesignBlock';

const state = vi.hoisted(() => ({ orderId: 'CK-A', role: '', files: null as DesignFile[] | null, error: '', preview: false, reload: vi.fn(), blob: vi.fn(), read: vi.fn(), readOrder: vi.fn(), save: vi.fn() }));
vi.mock('../context', async original => ({ ...await original<typeof import('../context')>(), useWorkflow: () => ({ view: { orderId: state.orderId, timeZone: 'Asia/Kolkata', can: { canManageDesignFiles: true } }, user: { role: state.role }, stages: [], preview: state.preview, designFiles: { files: state.files, error: state.error, reload: state.reload } }) }));
vi.mock('../designRevisionApi', () => ({ readRevisionOrder: state.readOrder, saveDesignRevision: state.save }));
vi.mock('../api', () => ({ workflowApi: { uploadedDesignFiles: state.read, designFileBlob: state.blob }, workflowError: (e: unknown, fallback: string) => e instanceof Error ? e.message : fallback }));
const block = { type: 'LATEST_DESIGN', title: 'Latest uploaded design' } as unknown as BlockSpec;
const file = (id: number, at: string, extra: Partial<DesignFile> = {}): DesignFile => ({ id, assetKind: 'DESIGN_DRAFT', contentType: 'image/png', originalFilename: `art-${id}.png`, sizeBytes: 20, uploadedAt: at, supersededAt: null, ...extra });
beforeEach(() => {
  state.orderId = 'CK-A'; state.role = ''; state.files = null; state.error = ''; state.preview = false; vi.clearAllMocks();
  state.readOrder.mockResolvedValue({ orderId: 'CK-A', version: 1, lines: [], accept: 'image/png', maxBytes: 5242880 });
  state.read.mockImplementation(async () => { if (state.error) throw new Error(state.error); return state.files ?? new Promise<DesignFile[]>(() => {}); });
  state.blob.mockResolvedValue(new Blob([new Uint8Array([1,2,3])], { type: 'image/png' }));
  URL.createObjectURL = vi.fn(() => 'blob:latest-design'); URL.revokeObjectURL = vi.fn();
});
afterEach(cleanup);

describe('latest uploaded design in main workflow', () => {
  it('adds intake artwork rather than production drafts when a notebook path has no design stage', async () => {
    state.role = 'OPERATIONS'; state.files = [];
    render(<LatestDesignBlock block={block} />);
    fireEvent.click(await screen.findByRole('button', { name: /^Add design$/ }));
    await screen.findByLabelText('Choose design file');
    expect(state.readOrder).toHaveBeenCalledWith('CK-A', 'DESIGN');
  });
  it('identifies both Flex line designs independently', async () => {
    state.files = [file(11, '2026-12-14T12:00:00Z', { assetKind: 'DESIGN', lineKey: 'a', lineNo: 1 }), file(12, '2026-12-14T12:01:00Z', { assetKind: 'DESIGN', lineKey: 'b', lineNo: 2 })];
    render(<LatestDesignBlock block={block} />);
    await screen.findAllByRole('img');
    expect(screen.getByText(/Sub Item 1 · Order artwork/)).toBeInTheDocument();
    expect(screen.getByText(/Sub Item 2 · Order artwork/)).toBeInTheDocument();
  });
  it('shows every active order artwork, print reference and draft newest first while ignoring superseded and unrelated files', async () => {
    state.files = [file(2, '2026-12-13T12:00:00Z', { assetKind: 'DESIGN' }), file(3, '2026-12-13T13:00:00Z', { supersededAt: '2026-12-13T14:00:00Z' }), file(1, '2026-12-13T11:00:00Z', { assetKind: 'PRINT_REFERENCE' }), file(4, '2026-12-13T14:00:00Z'), file(5, '2026-12-13T15:00:00Z', { assetKind: 'PRE_DELIVERY_PHOTO' })];
    render(<LatestDesignBlock block={block} />);
    expect(await screen.findByRole('img', { name: 'Latest uploaded design: art-2.png' })).toBeInTheDocument();
    expect(state.blob).toHaveBeenCalledWith('CK-A', 2);
    expect(await screen.findAllByRole('img')).toHaveLength(3);
    const list = screen.getByRole('list', { name: 'Current uploaded designs' });
    expect(within(list).getAllByRole('listitem').map(item => within(item).getByRole('img').getAttribute('alt'))).toEqual(['Latest uploaded design: art-4.png', 'Latest uploaded design: art-2.png', 'Latest uploaded design: art-1.png']);
    expect(screen.getByText(/Order artwork · Uploaded/)).toBeInTheDocument();
    expect(screen.getByText(/Print reference · Uploaded/)).toBeInTheDocument();
    expect(screen.getByText(/Design draft · Uploaded/)).toBeInTheDocument();
    expect(state.read).toHaveBeenCalledWith('CK-A');
    expect(state.blob).toHaveBeenCalledTimes(3);
    expect(screen.queryByText('art-3.png')).not.toBeInTheDocument();
    expect(screen.queryByText('art-5.png')).not.toBeInTheDocument();
    expect(screen.queryByLabelText(/School order PDF link/i)).not.toBeInTheDocument();
  });
  it('uses the newest id when uploads have the same timestamp', async () => {
    state.files = [file(9, '2026-12-13T12:00:00Z'), file(4, '2026-12-13T12:00:00Z')];
    render(<LatestDesignBlock block={block} />);
    expect(await screen.findByRole('img', { name: 'Latest uploaded design: art-9.png' })).toBeInTheDocument();
    expect(screen.getAllByRole('img').map(image => image.getAttribute('alt'))).toEqual(['Latest uploaded design: art-9.png', 'Latest uploaded design: art-4.png']);
  });
  it('keeps loading, no current design and failed reads distinct, and retries the gallery read', async () => {
    const page = render(<LatestDesignBlock block={block} />); expect(screen.getByRole('status')).toHaveTextContent(/Loading/);
    state.files = [file(1, '2026-12-13T12:00:00Z', { supersededAt: '2026-12-13T14:00:00Z' })];page.rerender(<LatestDesignBlock block={block} />);
    expect(await screen.findByText('No design uploaded yet.')).toBeInTheDocument();
    state.files = [...state.files];
    state.error = 'Asset service unavailable';page.rerender(<LatestDesignBlock block={block} />);
    expect(await screen.findByRole('alert')).toHaveTextContent('Asset service unavailable');expect(screen.queryByText('No design uploaded yet.')).not.toBeInTheDocument();
    state.error = ''; state.files = [file(2, '2026-12-13T12:00:00Z')];
    fireEvent.click(screen.getByRole('button', { name: 'Retry design files' }));
    expect(await screen.findByRole('img')).toHaveAccessibleName('Latest uploaded design: art-2.png');
    expect(state.reload).not.toHaveBeenCalled();
  });
  it.each([['application/pdf', 'art.pdf', 'View file'], ['application/vnd.corel-draw', 'art.cdr', 'Download file']])('shows %s as an authenticated file action', async (contentType, name, action) => {
    state.files = [file(1, '2026-12-13T12:00:00Z', { contentType, originalFilename: name })];render(<LatestDesignBlock block={block} />);
    expect(await screen.findByText(name)).toBeInTheDocument();expect(screen.getByRole('button', { name: action })).toBeInTheDocument();expect(state.blob).not.toHaveBeenCalled();
  });
  it('does not display a previous order image when the scope changes during an image read', async () => {
    let finish!: (b: Blob) => void;state.blob.mockReturnValue(new Promise<Blob>(resolve => { finish = resolve; }));
    state.files = [file(1, '2026-12-13T12:00:00Z')];const page = render(<LatestDesignBlock block={block} />);
    await waitFor(() => expect(state.blob).toHaveBeenCalled());
    state.orderId = 'CK-B';state.files = [];page.rerender(<LatestDesignBlock block={block} />);
    await act(async () => finish(new Blob(['old picture'])));
    await waitFor(() => expect(URL.revokeObjectURL).toHaveBeenCalled());expect(screen.queryByRole('img')).not.toBeInTheDocument();expect(await screen.findByText('No design uploaded yet.')).toBeInTheDocument();
  });
  it('refreshes the gallery after the workflow draft ledger reloads, including removal of a preview', async () => {
    state.files = [file(1, '2026-12-13T11:00:00Z')];
    const page = render(<LatestDesignBlock block={block} />);
    expect(await screen.findByRole('img')).toHaveAccessibleName('Latest uploaded design: art-1.png');
    state.files = [file(1, '2026-12-13T11:00:00Z', { supersededAt: '2026-12-13T12:00:00Z' }), file(2, '2026-12-13T12:00:00Z')];
    page.rerender(<LatestDesignBlock block={block} />);
    expect(await screen.findByRole('img', { name: 'Latest uploaded design: art-2.png' })).toBeInTheDocument();
    expect(screen.queryByText('art-1.png')).not.toBeInTheDocument();
    expect(URL.revokeObjectURL).toHaveBeenCalledTimes(1);
    page.unmount(); expect(URL.revokeObjectURL).toHaveBeenCalledTimes(2);
  });
  it('expands the selected image when there are several uploads', async () => {
    state.files = [file(1, '2026-12-13T11:00:00Z'), file(2, '2026-12-13T12:00:00Z')];
    render(<LatestDesignBlock block={block} />);
    fireEvent.click(await screen.findByRole('button', { name: 'Expand latest uploaded design: art-1.png' }));
    expect(within(screen.getByRole('dialog')).getByRole('img')).toHaveAccessibleName('Latest uploaded design: art-1.png');
  });
  it('does not load service assets for a layout preview', () => {
    state.preview = true; state.files = [];
    render(<LatestDesignBlock block={block} />);
    expect(screen.getByText('No design uploaded yet.')).toBeInTheDocument();expect(state.read).not.toHaveBeenCalled();
  });
});
