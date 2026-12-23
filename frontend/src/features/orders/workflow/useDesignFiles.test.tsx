import { act, renderHook, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import { useDesignFiles } from './context';
import type { DesignFile } from './types';
import { workflowApi } from './api';
vi.mock('./api', () => ({ workflowApi: { designFiles: vi.fn() }, workflowError: () => 'Asset read failed' }));
const file = (id: number): DesignFile => ({ id, assetKind: 'DESIGN_DRAFT', contentType: 'image/png', sizeBytes: 5, uploadedAt: '2026-12-13T12:00:00Z' });
const pending = () => { let resolve!: (value: DesignFile[]) => void;const promise = new Promise<DesignFile[]>(done => { resolve = done; });return { promise, resolve }; };
beforeEach(() => vi.resetAllMocks());

it('keeps the newer refresh when an earlier request for the same order finishes last', async () => {
  vi.mocked(workflowApi.designFiles).mockResolvedValueOnce([file(1)]);
  const page = renderHook(() => useDesignFiles('A'));await waitFor(() => expect(page.result.current.files?.[0].id).toBe(1));
  const old = pending(),fresh = pending();vi.mocked(workflowApi.designFiles).mockReturnValueOnce(old.promise).mockReturnValueOnce(fresh.promise);
  act(() => {void page.result.current.reload();void page.result.current.reload();});
  await act(async () => fresh.resolve([file(3)]));expect(page.result.current.files?.[0].id).toBe(3);
  await act(async () => old.resolve([file(2)]));expect(page.result.current.files?.[0].id).toBe(3);
});
it('does not adopt an old A response after switching A to B and back to A', async () => {
  const old = pending(),other = pending(),fresh = pending();
  vi.mocked(workflowApi.designFiles).mockReturnValueOnce(old.promise).mockReturnValueOnce(other.promise).mockReturnValueOnce(fresh.promise);
  const page = renderHook(({id}) => useDesignFiles(id), { initialProps: { id: 'A' } });page.rerender({id:'B'});page.rerender({id:'A'});
  await act(async () => fresh.resolve([file(3)]));expect(page.result.current.files?.[0].id).toBe(3);
  await act(async () => old.resolve([file(1)]));expect(page.result.current.files?.[0].id).toBe(3);
});
it('makes a reload captured by an old order scope inert', async () => {
  vi.mocked(workflowApi.designFiles).mockImplementation(async id => [file(id === 'A' ? 1 : 2)]);
  const page = renderHook(({id}) => useDesignFiles(id), { initialProps: { id:'A' } });await waitFor(() => expect(page.result.current.files?.[0].id).toBe(1));
  const oldReload = page.result.current.reload;page.rerender({id:'B'});await waitFor(() => expect(page.result.current.files?.[0].id).toBe(2));
  await act(async () => oldReload());expect(workflowApi.designFiles).toHaveBeenCalledTimes(2);expect(page.result.current.files?.[0].id).toBe(2);
});
it('keeps an injected gallery reader scoped when the reader changes during an outstanding request', async () => {
  const old = pending(), fresh = pending();
  const first = vi.fn(() => old.promise), second = vi.fn(() => fresh.promise);
  const page = renderHook(({read}) => useDesignFiles('A', read), { initialProps: { read: first } });
  const oldReload = page.result.current.reload;
  page.rerender({ read: second });
  await act(async () => fresh.resolve([file(2)]));
  await act(async () => old.resolve([file(1)]));
  await act(async () => oldReload());
  expect(page.result.current.files?.[0].id).toBe(2);expect(first).toHaveBeenCalledTimes(1);expect(second).toHaveBeenCalledTimes(1);
  expect(workflowApi.designFiles).not.toHaveBeenCalled();
});
it('refreshes an injected gallery ledger after a draft refresh and rejects a stale gallery response', async () => {
  const old = pending(), fresh = pending();
  const read = vi.fn().mockReturnValueOnce(old.promise).mockReturnValueOnce(fresh.promise);
  const page = renderHook(({version}) => useDesignFiles('A', read, version), { initialProps: { version: 1 } });
  page.rerender({version: 2});
  await act(async () => fresh.resolve([file(2)]));await act(async () => old.resolve([file(1)]));
  expect(page.result.current.files?.[0].id).toBe(2);expect(read).toHaveBeenCalledTimes(2);
});
it('does not read any service with a disabled reader for layout preview', async () => {
  const page = renderHook(() => useDesignFiles('PREVIEW', null));
  await act(async () => page.result.current.reload());
  expect(workflowApi.designFiles).not.toHaveBeenCalled();
});
