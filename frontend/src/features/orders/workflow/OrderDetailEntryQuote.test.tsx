import tieTemplate from '../../../../e2e/fixtures/print-order-templates/TIES.json';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import api from '../../../services/api';
import { savedNotebook, tieDefinition } from '../../catalog/catalogTestFixtures';
import { clearWorkflowCaches } from './api';
import { OrderDetailEntry } from './OrderDetailEntry';
import { makeRuntime, makeProductSummary, makeView, normaliseTemplate } from './testFixtures';

vi.mock('../../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() } }));
const auth = vi.hoisted(() => ({ user: { userId: 1, fullName: 'Owner', role: 'SUPERADMIN', permissions: ['catalog:quote'] } }));
vi.mock('../../../contexts/AuthContext', () => ({ useAuth: () => auth }));
const template = normaliseTemplate(tieTemplate);

beforeEach(() => { vi.clearAllMocks(); clearWorkflowCaches(); auth.user.role = 'SUPERADMIN'; auth.user.permissions = ['catalog:quote']; });
afterEach(cleanup);

function setup(category = 'TIES', orderId = 'CK-TIES') {
  const summary = makeProductSummary('TIES', { orderId });
  const view = makeView(template, { active: 5, orderId, categoryCode: category, itemCode: 'TI', itemNoun: 'tie',
    superadmin: true, view: { schoolName: 'River School' } });
  const detail = { ...savedNotebook('PRODUCTION_PLANNING', false), formDefinition: tieDefinition,
    order: { ...savedNotebook('PRODUCTION_PLANNING', false).order, id: orderId, trackerManaged: true }, orderSelections: {},
    lines: [{ ...savedNotebook().lines[0], optionSelections: { TIE_TYPE: { code: 'SATIN', label: 'Satin Tie' }, LENGTH: { code: 'LONG_TIE', label: 'Long Tie', spec: '48 inch' } }, pageCount: 1 }],
  };
  vi.mocked(api.get).mockImplementation(async (url) => { if(url.startsWith('/workflows/production-orders/')) throw {response:{status:404}}; return ({ data: url.endsWith('/form') ? detail
    : url.endsWith('/tracker-summary') ? summary : url.includes('/templates/') ? template
      : url === `/workflows/item-orders/${orderId}/runtime` ? makeRuntime(template,view) : url.endsWith('/activity') ? { entries: [], nextBefore: null } : [] }); });
  vi.mocked(api.put).mockResolvedValue({ data: {} });
  return { view, detail };
}

describe('managed tie commercial access', () => {
  it.each(['SUPERADMIN', 'OPERATOR_SUPERADMIN'])('keeps the existing quote screen reachable for authorized %s and returns to its workflow', async (role) => {
    auth.user.role = role;
    setup();
    const onBack = vi.fn();
    render(<OrderDetailEntry orderId="CK-TIES" trackerManaged onBack={onBack} />);
    await screen.findByRole('heading', { name: 'Step 5: Production Planning' });
    fireEvent.click(await screen.findByRole('button', { name: 'View tie quote' }));
    fireEvent.change(await screen.findByLabelText('Unit price for sub item 1'), { target: { value: '45.50' } });
    fireEvent.change(screen.getByLabelText('GST amount in rupees'), { target: { value: '120' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save quote' }));
    await waitFor(() => expect(api.put).toHaveBeenCalledWith('/supply/orders/CK-TIES/quote', {
      version: 0, lines: [{ id: 101, unitPricePaise: 4550 }], gstPaise: 12000,
    }));
    expect(await screen.findByText('Quote saved.')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /Open order workflow/ }));
    expect(await screen.findByRole('heading', { name: 'Step 5: Production Planning' })).toBeInTheDocument();
    expect(onBack).not.toHaveBeenCalled();
    fireEvent.click(screen.getAllByRole('button', { name: 'Back to orders' })[0]);
    expect(onBack).toHaveBeenCalledTimes(1);
  });

  it.each([
    ['SUPERADMIN', [], 'TIES'], ['OPERATOR_SUPERADMIN', [], 'TIES'],
    ['OPERATIONS', ['catalog:quote'], 'TIES'], ['SUPERADMIN', ['catalog:quote'], 'NOTEBOOKS'],
    ['OPERATOR_SUPERADMIN', ['catalog:quote'], 'NOTEBOOKS'],
  ])('offers no tie quote entry for %s with %j on %s', async (role, permissions, category) => {
    auth.user.role = role as string;
    auth.user.permissions = permissions as string[];
    setup(category as string);
    render(<OrderDetailEntry orderId="CK-TIES" trackerManaged onBack={vi.fn()} />);
    await screen.findByRole('heading', { name: 'Step 5: Production Planning' });
    expect(screen.queryByRole('button', { name: 'View tie quote' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Save quote' })).not.toBeInTheDocument();
  });

  it.each([
    ['SUPERADMIN', 'permission'], ['SUPERADMIN', 'role'],
    ['OPERATOR_SUPERADMIN', 'permission'], ['OPERATOR_SUPERADMIN', 'role'],
  ])('closes the commercial screen when %s loses its %s', async (role, loss) => {
    auth.user.role = role;
    setup();
    const { rerender } = render(<OrderDetailEntry orderId="CK-TIES" trackerManaged onBack={vi.fn()} />);
    await screen.findByRole('heading', { name: 'Step 5: Production Planning' });
    fireEvent.click(await screen.findByRole('button', { name: 'View tie quote' }));
    await screen.findByLabelText('Unit price for sub item 1');
    if (loss === 'permission') auth.user.permissions = []; else auth.user.role = 'OPERATIONS';
    rerender(<OrderDetailEntry orderId="CK-TIES" trackerManaged onBack={vi.fn()} />);
    await screen.findByRole('heading', { name: 'Step 5: Production Planning' });
    expect(screen.queryByLabelText('Unit price for sub item 1')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'View tie quote' })).not.toBeInTheDocument();
  });

  it('does not carry a selected tie quote screen into another order', async () => {
    setup();
    const { rerender } = render(<OrderDetailEntry orderId="CK-TIES" trackerManaged onBack={vi.fn()} />);
    await screen.findByRole('heading', { name: 'Step 5: Production Planning' });
    fireEvent.click(await screen.findByRole('button', { name: 'View tie quote' }));
    await screen.findByLabelText('Unit price for sub item 1');
    setup('NOTEBOOKS', 'CK-NOTEBOOKS');
    rerender(<OrderDetailEntry orderId="CK-NOTEBOOKS" trackerManaged onBack={vi.fn()} />);
    await screen.findByRole('heading', { name: 'Step 5: Production Planning' });
    expect(screen.queryByLabelText('Unit price for sub item 1')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'View tie quote' })).not.toBeInTheDocument();
    expect(api.get).toHaveBeenCalledWith('/workflows/item-orders/CK-NOTEBOOKS/runtime');
  });
});
