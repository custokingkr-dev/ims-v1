import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { DesignHistoryDialog, DesignRevisionDialog } from './DesignManagement';
import type { DesignFile } from './types';

const calls = vi.hoisted(() => ({ read: vi.fn(), save: vi.fn(), open: vi.fn() }));
vi.mock('./designRevisionApi', () => ({ readRevisionOrder: calls.read, saveDesignRevision: calls.save }));
vi.mock('./designFiles', async original => ({ ...await original<typeof import('./designFiles')>(), openDesignFile: calls.open }));
const first = { id: 10, assetKind: 'DESIGN', contentType: 'image/png', sizeBytes: 12, originalFilename: 'original.png', uploadedAt: '2026-12-15T02:00:00Z', lineKey: '11111111-1111-4111-8111-111111111111', lineNo: 1, designRootId: 10, revisionNumber: 1, uploadedBy: 7, uploadedRole: 'OPERATIONS', subItemAtUpload: '1', itemLabelAtUpload: 'Flex' } as DesignFile;
beforeEach(() => { vi.clearAllMocks(); calls.open.mockResolvedValue(undefined); calls.read.mockResolvedValue({ orderId: 'CK-1', version: 23, lines: [{ lineKey: first.lineKey, lineNo: 1 }], accept: 'image/png,image/jpeg,application/pdf', maxBytes: 5 * 1024 * 1024 }); calls.save.mockResolvedValue({ ...first, id: 12 }); });
afterEach(cleanup);

describe('versioned design management', () => {
  it('opens retained originals and identifies the item, recorded actor, revision and reason in history', async () => {
    const revised = { ...first, id: 12, revisionNumber: 2, subItemAtUpload: 'Sub Item 1', replacesAssetId: 10, changeReason: 'Correct school emblem', originalFilename: 'corrected.png', uploadedAt: '2026-12-15T03:00:00Z' };
    render(<DesignHistoryDialog orderId="CK-1" files={[{ ...first, supersededAt: revised.uploadedAt }, revised]} timeZone="Asia/Kolkata" onClose={vi.fn()} />);
    const dialog = screen.getByRole('dialog');
    expect(within(dialog).getByText('Correct school emblem')).toBeInTheDocument();
    expect(within(dialog).getAllByText(/Flex · Sub Item 1/)).toHaveLength(2);
    fireEvent.click(within(dialog).getByRole('button', { name: 'View original.png' }));
    await waitFor(() => expect(calls.open).toHaveBeenCalledWith('CK-1', expect.objectContaining({ id: 10 })));
    expect(within(dialog).getAllByText(/Operations · User #7/)).toHaveLength(2);
  });
  it('sends the loaded order version, exact predecessor and a stable request identity', async () => {
    const saved = vi.fn(); render(<DesignRevisionDialog orderId="CK-1" file={first} draft={false} onClose={vi.fn()} onSaved={saved} />);
    fireEvent.change(await screen.findByLabelText('Reason for design change'), { target: { value: 'Correct school emblem' } });
    const image = new File(['new'], 'replacement.png', { type: 'image/png' });
    fireEvent.change(screen.getByLabelText('Choose replacement file'), { target: { files: [image] } });
    fireEvent.click(screen.getByRole('button', { name: 'Save new version' }));
    await waitFor(() => expect(calls.save).toHaveBeenCalledTimes(1));
    expect(calls.save).toHaveBeenCalledWith('CK-1', expect.objectContaining({ expectedVersion: 23, replacesAssetId: 10, lineKey: first.lineKey, assetKind: 'DESIGN', reason: 'Correct school emblem', file: image, requestId: expect.any(String) }), undefined);
    await waitFor(() => expect(saved).toHaveBeenCalled());
  });
  it('makes the user choose the Sub Item or shared artwork of a new design when there are several', async () => {
    calls.read.mockResolvedValue({ orderId: 'CK-1', version: 23, lines: [{ lineKey: 'one', lineNo: 1 }, { lineKey: 'two', lineNo: 2 }], accept: 'image/png', maxBytes: 5 * 1024 * 1024 });
    render(<DesignRevisionDialog orderId="CK-1" draft onClose={vi.fn()} onSaved={vi.fn()} />);
    fireEvent.change(await screen.findByLabelText('Reason for design change'), { target: { value: 'New cover' } });
    fireEvent.change(screen.getByLabelText('Choose design file'), { target: { files: [new File(['new'], 'cover.png', { type: 'image/png' })] } });
    expect(screen.getByLabelText('Design for')).toHaveValue('');
    fireEvent.click(screen.getByRole('button', { name: 'Upload design' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Choose the Sub Item this design belongs to, or shared order artwork.');
    expect(calls.save).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText('Design for'), { target: { value: 'two' } });
    fireEvent.click(screen.getByRole('button', { name: 'Upload design' }));
    await waitFor(() => expect(calls.save).toHaveBeenCalledWith('CK-1', expect.objectContaining({ lineKey: 'two', assetKind: 'DESIGN_DRAFT' }), undefined));
  });
  it('starts on the only Sub Item, and sends no Sub Item for shared artwork or its replacement', async () => {
    const page = render(<DesignRevisionDialog orderId="CK-1" draft={false} onClose={vi.fn()} onSaved={vi.fn()} />);
    const select = await screen.findByLabelText('Design for'); expect(select).toHaveValue(first.lineKey);
    fireEvent.change(select, { target: { value: 'SHARED' } });
    fireEvent.change(screen.getByLabelText('Reason for design change'), { target: { value: 'School logo' } });
    fireEvent.change(screen.getByLabelText('Choose design file'), { target: { files: [new File(['new'], 'logo.png', { type: 'image/png' })] } });
    fireEvent.click(screen.getByRole('button', { name: 'Upload design' }));
    await waitFor(() => expect(calls.save).toHaveBeenCalledTimes(1)); expect(calls.save.mock.calls[0][1]).not.toHaveProperty('lineKey');
    page.unmount(); render(<DesignRevisionDialog orderId="CK-1" file={{ ...first, lineKey: null, lineNo: null }} draft={false} onClose={vi.fn()} onSaved={vi.fn()} />);
    expect(await screen.findByLabelText('Design for')).toHaveValue('SHARED'); expect(screen.getByLabelText('Design for')).toBeDisabled();
  });
  it('does not silently retry an uncertain upload and retries only the same locked payload explicitly', async () => {
    calls.save.mockRejectedValueOnce(new Error('Network unavailable')).mockResolvedValueOnce({ ...first, id: 12 });
    render(<DesignRevisionDialog orderId="CK-1" file={first} draft={false} onClose={vi.fn()} onSaved={vi.fn()} />);
    fireEvent.change(await screen.findByLabelText('Reason for design change'), { target: { value: 'Correct emblem' } });
    fireEvent.change(screen.getByLabelText('Choose replacement file'), { target: { files: [new File(['new'], 'new.png', { type: 'image/png' })] } });
    fireEvent.click(screen.getByRole('button', { name: 'Save new version' }));
    expect(await screen.findByRole('button', { name: 'Retry same upload' })).toBeInTheDocument();
    expect(calls.save).toHaveBeenCalledTimes(1); expect(screen.getByLabelText('Reason for design change')).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: 'Retry same upload' }));
    await waitFor(() => expect(calls.save).toHaveBeenCalledTimes(2));
    expect(calls.save.mock.calls[0][1]).toBe(calls.save.mock.calls[1][1]);
  });
  it('keeps a stale-version conflict blocked and displays the owner refusal', async () => {
    calls.save.mockRejectedValue({ response: { status: 409, data: { message: 'Reopen the approved design before changing its artwork' } } });
    render(<DesignRevisionDialog orderId="CK-1" file={first} draft={false} onClose={vi.fn()} onSaved={vi.fn()} />);
    fireEvent.change(await screen.findByLabelText('Reason for design change'), { target: { value: 'Correct emblem' } });
    fireEvent.change(screen.getByLabelText('Choose replacement file'), { target: { files: [new File(['new'], 'new.png', { type: 'image/png' })] } });
    fireEvent.click(screen.getByRole('button', { name: 'Save new version' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/Reopen the approved design/);
    expect(screen.getByRole('button', { name: 'Save new version' })).toBeDisabled();
    expect(calls.save).toHaveBeenCalledTimes(1);
  });
  it('does not close a new scope when a previous order refresh completes', async () => {
    let finish!: () => void; const refresh = vi.fn(() => new Promise<void>(resolve => { finish = resolve; })); const close = vi.fn();
    const page = render(<DesignRevisionDialog orderId="CK-1" file={first} draft={false} onClose={close} onSaved={refresh} />);
    fireEvent.change(await screen.findByLabelText('Reason for design change'), { target: { value: 'Correct emblem' } });
    fireEvent.change(screen.getByLabelText('Choose replacement file'), { target: { files: [new File(['new'], 'new.png', { type: 'image/png' })] } });
    fireEvent.click(screen.getByRole('button', { name: 'Save new version' })); await waitFor(() => expect(refresh).toHaveBeenCalled());
    page.unmount(); finish(); await Promise.resolve(); expect(close).not.toHaveBeenCalled();
  });
  it('reports a confirmed save separately from a failed refresh and does not offer another upload', async () => {
    render(<DesignRevisionDialog orderId="CK-1" file={first} draft={false} onClose={vi.fn()} onSaved={async () => { throw new Error('read unavailable'); }} />);
    fireEvent.change(await screen.findByLabelText('Reason for design change'), { target: { value: 'Correct emblem' } });
    fireEvent.change(screen.getByLabelText('Choose replacement file'), { target: { files: [new File(['new'], 'new.png', { type: 'image/png' })] } });
    fireEvent.click(screen.getByRole('button', { name: 'Save new version' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('The design was saved');
    expect(screen.getByRole('button', { name: /^Design saved$/ })).toBeDisabled(); expect(calls.save).toHaveBeenCalledTimes(1);
  });
});
