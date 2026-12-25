import { cleanup, render, screen, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { AdminOrdersPanel } from './AdminOrdersPanel';

vi.mock('../../../services/api');

const STAGES = ['Draft', 'Submitted', 'Approval', 'Processing', 'Delivered'];

const PROPS = {
  stats: { activeOrders: 3, termSpend: 1250000, activeServices: 0, deliveredCount: 0 },
  loading: false, notice: null,
  onNewOrder: vi.fn(), onMarkDesignApproved: vi.fn(), onReorder: vi.fn(),
};

function rowFor(overrides: Record<string, unknown>) {
  return {
    id: 'CK-1', category: 'NOTEBOOKS', orderData: '{"items":[{"name":"Long / 198 printed pages","qty":400}]}',
    totalAmount: 0, pricingStatus: 'NOT_APPLICABLE', status: 'HEAD_APPROVAL', formVersion: 2, trackerManaged: true,
    placedAt: '2026-10-20', ...overrides,
  };
}

/** Amount and Workflow are the fourth and fifth columns of the school's order list. */
function cellsOf(id: string) {
  const row = screen.getByRole('row', { name: new RegExp(id) });
  const cells = within(row).getAllByRole('cell');
  return { amount: cells[3], workflow: cells[4] };
}

describe('AdminOrdersPanel, the school admin\'s order list', () => {
  afterEach(cleanup);

  // Design D5: a school sees only Processing while an order's workflow runs and Delivered once it completes.
  it('shows a notebook order on a workflow without a price, the old pipeline or its internal step, only Processing or Delivered', () => {
    render(<AdminOrdersPanel {...PROPS} orders={[rowFor({}), rowFor({ id: 'CK-2', status: 'COMPLETED' })]} />);
    const { amount, workflow } = cellsOf('CK-1');
    expect(amount).toHaveTextContent(/^—$/);
    expect(amount).not.toHaveTextContent('₹');
    expect(workflow).toHaveTextContent('Order statusProcessing');
    for (const stage of STAGES.filter((stage) => stage !== 'Processing')) expect(within(workflow).queryByText(stage)).toBeNull();
    expect(within(workflow).queryByText('✓')).toBeNull();
    const row = screen.getByRole('row', { name: /CK-1/ });
    expect(row).not.toHaveTextContent(/Head approval/i);
    expect(within(row).getAllByText('Processing')).toHaveLength(2);
    expect(cellsOf('CK-2').workflow).toHaveTextContent('Order statusDelivered');
    expect(cellsOf('CK-2').amount).toHaveTextContent(/^—$/);
  });

  // Quotation & Billing: accepting a notebook's quotation marks the order QUOTED with the agreed total; reopening clears it.
  it('shows the agreed total of a notebook order on a workflow once its quotation is accepted, and a dash before', () => {
    render(<AdminOrdersPanel {...PROPS} orders={[rowFor({ id: 'CK-1', pricingStatus: 'QUOTED', totalAmount: 320810 }),
      rowFor({ id: 'CK-2', pricingStatus: 'PENDING_PRICING', totalAmount: 0 })]} />);
    expect(cellsOf('CK-1').amount).toHaveTextContent('₹3,208.10');
    expect(cellsOf('CK-2').amount).toHaveTextContent(/^—$/);
  });

  it('keeps the quote of a workflow order for a priced item (D5)', () => {
    render(<AdminOrdersPanel {...PROPS} orders={[rowFor({ id: 'CK-9', category: 'FLIERS', pricingStatus: 'QUOTED', totalAmount: 250000, status: 'PRE_PRINT_QUALITY_CHECK' })]} />);
    expect(cellsOf('CK-9').amount).toHaveTextContent('₹2,500.00');
    expect(cellsOf('CK-9').workflow).toHaveTextContent('Processing');
  });

  it('heads an order with its number and the CK id beneath it', () => {
    render(<AdminOrdersPanel {...PROPS} orders={[rowFor({ id: 'CK-1015', orderNumber: 'NB-DPS_GUR-26-11-13-0042' }), rowFor({ id: 'CK-1016', orderNumber: null })]} />);
    const numbered = screen.getByRole('row', { name: /NB-DPS_GUR-2611130042/ });
    expect(within(numbered).getByText('NB-DPS_GUR-2611130042')).toHaveClass('tb');
    expect(within(numbered).getByText('Ref CK-1015')).toBeInTheDocument();
    expect(within(screen.getByRole('row', { name: /CK-1016/ })).getByText('CK-1016')).toHaveClass('tb');
  });

  it('keeps the price and the five-stage pipeline for a notebook order placed before the tracker (D1)', () => {
    render(<AdminOrdersPanel {...PROPS} orders={[rowFor({ id: 'CK-3', status: 'DESIGN_APPROVED_PROCESSING', trackerManaged: false,
      totalAmount: 120000, pricingStatus: 'QUOTED' })]} />);
    const { amount, workflow } = cellsOf('CK-3');
    expect(amount).toHaveTextContent('₹1,200.00');
    for (const stage of STAGES) expect(within(workflow).getByText(stage)).toBeInTheDocument();
    expect(within(workflow).getAllByText('✓')).toHaveLength(2);
  });

  // Quotation & Billing (PR 3): the new step code is one of the Processing codes for a row without its tracker flag.
  it('places a row at the Quotation & Billing step under Processing', () => {
    render(<AdminOrdersPanel {...PROPS} orders={[rowFor({ id: 'CK-6', category: 'FLIERS', status: 'QUOTATION_BILLING', trackerManaged: undefined })]} />);
    const { workflow } = cellsOf('CK-6');
    for (const stage of STAGES) expect(within(workflow).getByText(stage)).toBeInTheDocument();
    expect(within(workflow).getAllByText('✓')).toHaveLength(3);
  });

  it('keeps the price and the five-stage pipeline for every other category', () => {
    render(<AdminOrdersPanel {...PROPS} orders={[rowFor({ id: 'ORD-4', category: 'UNIFORMS', status: 'PROCESSING', formVersion: 1,
      trackerManaged: false, totalAmount: 5000, pricingStatus: undefined, orderData: '{"items":[{"name":"Shirt","qty":5}]}' }),
    rowFor({ id: 'ORD-5', category: 'TIES', status: 'PROCESSING', trackerManaged: undefined, totalAmount: 0, pricingStatus: 'PENDING_PRICING' })]} />);
    expect(cellsOf('ORD-4').amount).toHaveTextContent('₹50.00');
    for (const stage of STAGES) expect(within(cellsOf('ORD-4').workflow).getByText(stage)).toBeInTheDocument();
    expect(cellsOf('ORD-5').amount).toHaveTextContent('Pending pricing');
    for (const stage of STAGES) expect(within(cellsOf('ORD-5').workflow).getByText(stage)).toBeInTheDocument();
  });

  it('leaves the term spend as the server sums it: a tracker order carries no amount, so it adds nothing', () => {
    render(<AdminOrdersPanel {...PROPS} orders={[rowFor({})]} />);
    expect(screen.getByText('Term spend').closest('.ck-stat')).toHaveTextContent('₹12,500.00');
  });
});
