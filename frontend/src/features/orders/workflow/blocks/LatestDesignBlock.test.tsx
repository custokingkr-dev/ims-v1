import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { BlockSpec, DesignFile } from '../types';
import { LatestDesignBlock } from './LatestDesignBlock';

const state = vi.hoisted(() => ({ orderId: 'CK-A', files: null as DesignFile[] | null, error: '', reload: vi.fn(), blob: vi.fn() }));
vi.mock('../context', () => ({ useWorkflow: () => ({ view: { orderId: state.orderId, timeZone: 'Asia/Kolkata' }, designFiles: { files: state.files, error: state.error, reload: state.reload } }) }));
vi.mock('../api', () => ({ workflowApi: { designFileBlob: state.blob }, workflowError: (_e: unknown, fallback: string) => fallback }));
const block = { type: 'LATEST_DESIGN', title: 'Latest uploaded design' } as unknown as BlockSpec;
const file = (id: number, at: string, extra: Partial<DesignFile> = {}): DesignFile => ({ id, assetKind: 'DESIGN_DRAFT', contentType: 'image/png', originalFilename: `art-${id}.png`, sizeBytes: 20, uploadedAt: at, supersededAt: null, ...extra });
beforeEach(() => {
  state.orderId = 'CK-A'; state.files = null; state.error = ''; vi.clearAllMocks();
  state.blob.mockResolvedValue(new Blob([new Uint8Array([1,2,3])], { type: 'image/png' }));
  URL.createObjectURL = vi.fn(() => 'blob:latest-design'); URL.revokeObjectURL = vi.fn();
});
afterEach(cleanup);

describe('latest uploaded design in main workflow', () => {
  it('chooses the newest active upload by time rather than array position and ignores superseded files', async () => {
    state.files = [file(2, '2026-12-13T12:00:00Z'), file(3, '2026-12-13T13:00:00Z', { supersededAt: '2026-12-13T14:00:00Z' }), file(1, '2026-12-13T11:00:00Z')];
    render(<LatestDesignBlock block={block} />);
    expect(await screen.findByRole('img', { name: 'Latest uploaded design: art-2.png' })).toBeInTheDocument();
    expect(state.blob).toHaveBeenCalledWith('CK-A', 2);
    expect(screen.queryByText('art-1.png')).not.toBeInTheDocument();
    expect(screen.queryByLabelText(/School order PDF link/i)).not.toBeInTheDocument();
  });
  it('uses the newest id when uploads have the same timestamp', async () => {
    state.files = [file(9, '2026-12-13T12:00:00Z'), file(4, '2026-12-13T12:00:00Z')];
    render(<LatestDesignBlock block={block} />);
    expect(await screen.findByRole('img', { name: 'Latest uploaded design: art-9.png' })).toBeInTheDocument();
  });
  it('keeps loading, no current design and failed reads distinct', () => {
    const page = render(<LatestDesignBlock block={block} />); expect(screen.getByRole('status')).toHaveTextContent(/Loading/);
    state.files = [file(1, '2026-12-13T12:00:00Z', { supersededAt: '2026-12-13T14:00:00Z' })];page.rerender(<LatestDesignBlock block={block} />);
    expect(screen.getByText('No design uploaded yet.')).toBeInTheDocument();
    state.error = 'Asset service unavailable';page.rerender(<LatestDesignBlock block={block} />);
    expect(screen.getByRole('alert')).toHaveTextContent('Asset service unavailable');expect(screen.queryByText('No design uploaded yet.')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Retry design files' }));expect(state.reload).toHaveBeenCalledTimes(1);
  });
  it.each([['application/pdf', 'art.pdf', 'View file'], ['application/vnd.corel-draw', 'art.cdr', 'Download file']])('shows %s as an authenticated file action', (contentType, name, action) => {
    state.files = [file(1, '2026-12-13T12:00:00Z', { contentType, originalFilename: name })];render(<LatestDesignBlock block={block} />);
    expect(screen.getByText(name)).toBeInTheDocument();expect(screen.getByRole('button', { name: action })).toBeInTheDocument();expect(state.blob).not.toHaveBeenCalled();
  });
  it('does not display a previous order image when the scope changes during an image read', async () => {
    let finish!: (b: Blob) => void;state.blob.mockReturnValue(new Promise<Blob>(resolve => { finish = resolve; }));
    state.files = [file(1, '2026-12-13T12:00:00Z')];const page = render(<LatestDesignBlock block={block} />);
    state.orderId = 'CK-B';state.files = [];page.rerender(<LatestDesignBlock block={block} />);finish(new Blob(['old picture']));
    await waitFor(() => expect(URL.revokeObjectURL).toHaveBeenCalled());expect(screen.queryByRole('img')).not.toBeInTheDocument();expect(screen.getByText('No design uploaded yet.')).toBeInTheDocument();
  });
});
