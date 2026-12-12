import { afterEach, beforeEach, describe, expect, it } from 'vitest';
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
});
