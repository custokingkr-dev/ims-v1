import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import api from '../../../services/api';
import { clearWorkflowCaches, workflowApi } from './api';

const originalAdapter = api.defaults.adapter;
const requests: string[] = [];
const NB = 'NOTEBOOK_ORDER_TRACKER';

beforeEach(() => {
  clearWorkflowCaches();requests.length = 0;
  api.defaults.adapter = async (config) => {
    requests.push(api.getUri(config));
    return { data: { definitionId: NB, steps: [], fixtureRequest: requests.length }, status: 200, statusText: 'OK', headers: {}, config };
  };
});
afterEach(() => {api.defaults.adapter = originalAdapter;clearWorkflowCaches();});

describe('order workflow template variants over the real Axios transport', () => {
  it('serializes false customization and keeps compact, customized and historical caches separate', async () => {
    const compact = await workflowApi.template(NB, 'NOTEBOOKS', false, false);
    const customized = await workflowApi.template(NB, 'NOTEBOOKS', true, false);
    const historical = await workflowApi.template(NB, 'NOTEBOOKS', false, true);
    expect(await workflowApi.template(NB, 'NOTEBOOKS', false, false)).toBe(compact);
    expect(customized).not.toBe(compact);expect(historical).not.toBe(compact);
    expect(requests.map(url => Object.fromEntries(new URL(url, 'https://fixture.invalid').searchParams))).toEqual([
      { categoryCode: 'NOTEBOOKS', customised: 'false' },
      { categoryCode: 'NOTEBOOKS', customised: 'true' },
      { categoryCode: 'NOTEBOOKS', customised: 'false', legacyNotebookPath: 'true' },
    ]);
  });

  it('preserves the actual belt category query and isolates its template from other GENERAL products', async () => {
    await workflowApi.template('GENERAL_ITEM_ORDER_WORKFLOW', 'BELTS');
    await workflowApi.template('GENERAL_ITEM_ORDER_WORKFLOW', 'TIES');
    expect(requests.map(url => new URL(url, 'https://fixture.invalid').searchParams.get('categoryCode'))).toEqual(['BELTS', 'TIES']);
    expect(requests.every(url => new URL(url, 'https://fixture.invalid').pathname.endsWith('/GENERAL_ITEM_ORDER_WORKFLOW'))).toBe(true);
  });

  it('forces a fresh read of a warmed variant and retains its category and customization query', async () => {
    const old = await workflowApi.template(NB, 'NOTEBOOKS', false, false);
    const current = await workflowApi.template(NB, 'NOTEBOOKS', false, false, true);
    expect(current).not.toBe(old);
    expect(await workflowApi.template(NB, 'NOTEBOOKS', false, false)).toBe(current);
    expect(requests).toHaveLength(2);
    expect(Object.fromEntries(new URL(requests[1], 'https://fixture.invalid').searchParams)).toEqual({ categoryCode: 'NOTEBOOKS', customised: 'false' });
  });

  it('does not let a rejected older request evict a newer forced response', async () => {
    let rejectOld: (error: Error) => void = () => undefined;
    api.defaults.adapter = async config => {
      requests.push(api.getUri(config));
      if (requests.length === 1) return new Promise<never>((_resolve, reject) => { rejectOld = reject; });
      return { data: { definitionId: NB, steps: [] }, status: 200, statusText: 'OK', headers: {}, config };
    };
    const old = workflowApi.template(NB, 'NOTEBOOKS', false, false).catch(() => undefined);
    await vi.waitFor(() => expect(requests).toHaveLength(1));
    const refreshed = workflowApi.template(NB, 'NOTEBOOKS', false, false, true);
    await vi.waitFor(() => expect(requests).toHaveLength(2));
    const current = await refreshed;
    rejectOld(new Error('Older request failed'));
    await old;
    expect(await workflowApi.template(NB, 'NOTEBOOKS', false, false)).toBe(current);
    expect(requests).toHaveLength(2);
  });
});
