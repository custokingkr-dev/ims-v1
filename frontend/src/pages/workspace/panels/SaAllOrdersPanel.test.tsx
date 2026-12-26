import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import api from '../../../services/api';
import { catalogClient } from '../../../services/catalogApi';
import { SaAllOrdersPanel } from './SaAllOrdersPanel';

vi.mock('../../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), patch: vi.fn(), delete: vi.fn() } }));
vi.mock('../../../services/catalogApi', () => ({ catalogClient: { getOrderPage: vi.fn(), getOrderSummary: vi.fn(), updateOrderStatus: vi.fn(), markDelivered: vi.fn(), listOrderInvoices: vi.fn(), getOrderInvoiceStats: vi.fn() } }));
vi.mock('../../../features/catalog/useCategoryLabel', () => ({ useCategoryLabel: () => (code?: string | null) => String(code ?? '') }));
vi.mock('../../../features/orders/workflow', () => ({
  OrderDetailEntry: ({ orderId, trackerManaged, initialView }: { orderId: string; trackerManaged: boolean; initialView?: string }) =>
    <p>order {orderId} on a workflow: {String(trackerManaged)}{initialView ? `, view: ${initialView}` : ''}</p>,
}));

const SUMMARY = { totalOrders: 3, pendingApproval: 0, approved: 0, rejected: 0, gmv: 0, activeOrders: 3, termSpend: 0, activeServices: 0, deliveredCount: 0 };
const auth = vi.hoisted(() => ({ user: { role: 'OPERATOR_SUPERADMIN', permissions: ['order:read', 'order:update', 'order:fulfill', 'order:create', 'invoice:read', 'invoice:create'] } }));
vi.mock('../../../contexts/AuthContext', () => ({ useAuth: () => auth }));

function order(id: string, overrides: Record<string, unknown> = {}) {
  return { id, category: 'FLIERS', schoolId: 7, schoolName: 'Delhi Public School', status: 'PROCESSING', totalAmount: 50000, pricingStatus: 'QUOTED',
    formVersion: 2, trackerManaged: false, placedAt: '2026-11-13', ...overrides };
}

const page = (content: unknown[]) => ({ content, page: 0, size: 200, totalElements: content.length, totalPages: 1 }) as never;

beforeEach(() => {
  vi.clearAllMocks();
  auth.user = { role: 'OPERATOR_SUPERADMIN', permissions: ['order:read', 'order:update', 'order:fulfill', 'order:create', 'invoice:read', 'invoice:create'] };
  vi.mocked(catalogClient.getOrderSummary).mockResolvedValue(SUMMARY as never);
});
afterEach(cleanup);

describe('All orders (section 4.8)', () => {
  it('retains order actions without new-order or invoice escape paths for Superadmin with stale grants', async () => {
    auth.user.role = 'SUPERADMIN';
    vi.mocked(catalogClient.getOrderPage).mockResolvedValue(page([order('CK-1015', { formVersion: 1, status: 'APPROVED' })]));
    vi.mocked(api.get).mockResolvedValue({ data: order('CK-1015', { formVersion: 1, status: 'APPROVED' }) });
    render(<SaAllOrdersPanel onNewOrder={vi.fn()} />);
    const row = await screen.findByRole('row', { name: /CK-1015/ });
    expect(within(row).getByRole('button', { name: 'Mark delivered' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /New order request|^Invoice$/ })).not.toBeInTheDocument();
    fireEvent.click(within(row).getByRole('button', { name: 'View' }));
    const detail = await screen.findByRole('dialog', { name: 'Order detail' });
    expect(within(detail).queryByRole('button', { name: 'Generate invoice' })).not.toBeInTheDocument();
    expect(within(detail).getByRole('button', { name: 'Update status' })).toBeInTheDocument();
    expect(vi.mocked(api.get).mock.calls.some(([path]) => String(path).includes('/billing/'))).toBe(false);
  });
  it('heads each order with its number and keeps the CK id beneath, or the CK id alone when there is no number', async () => {
    vi.mocked(catalogClient.getOrderPage).mockResolvedValue(page([
      order('CK-1015', { orderNumber: 'FE-DPS_GUR-26-11-13-0042' }),
      order('CK-1016', { orderNumber: null, status: 'DRAFT' }),
    ]));
    render(<SaAllOrdersPanel onNewOrder={vi.fn()} />);
    const numbered = await screen.findByRole('row', { name: /FE-DPS_GUR-2611130042/ });
    expect(within(numbered).getByText('FE-DPS_GUR-2611130042')).toHaveClass('tb');
    expect(within(numbered).getByText('Ref CK-1015')).toBeInTheDocument();
    const plain = screen.getByRole('row', { name: /CK-1016/ });
    expect(within(plain).getByText('CK-1016')).toHaveClass('tb');
    expect(within(plain).queryByText(/^Ref /)).toBeNull();
  });

  it('searches on the server by order number, CK id or school name once typing pauses', async () => {
    vi.mocked(catalogClient.getOrderPage).mockResolvedValueOnce(page([order('CK-1015'), order('CK-1016')]))
      .mockResolvedValue(page([order('CK-1015', { orderNumber: 'FE-DPS_GUR-26-11-13-0042' })]));
    render(<SaAllOrdersPanel onNewOrder={vi.fn()} />);
    await screen.findByRole('row', { name: /CK-1016/ });
    expect(catalogClient.getOrderPage).toHaveBeenCalledWith({ page: 0, size: 200, q: undefined });
    fireEvent.change(screen.getByRole('searchbox', { name: 'Search' }), { target: { value: '  fe-dps ' } });
    await waitFor(() => expect(catalogClient.getOrderPage).toHaveBeenLastCalledWith({ page: 0, size: 200, q: 'fe-dps' }));
    expect(await screen.findByText('FE-DPS_GUR-2611130042')).toBeInTheDocument();
    expect(screen.queryByRole('row', { name: /CK-1016/ })).toBeNull();
    expect(screen.getByRole('searchbox', { name: 'Search' })).toHaveAttribute('placeholder', 'Order number, school or old order ID');
  });

  it('says when nothing matches the search', async () => {
    vi.mocked(catalogClient.getOrderPage).mockResolvedValueOnce(page([order('CK-1015')])).mockResolvedValue(page([]));
    render(<SaAllOrdersPanel onNewOrder={vi.fn()} />);
    await screen.findByRole('row', { name: /CK-1015/ });
    fireEvent.change(screen.getByRole('searchbox', { name: 'Search' }), { target: { value: 'XYZ' } });
    expect(await screen.findByText('No orders match “XYZ”.')).toBeInTheDocument();
  });

  it('shows where a workflow order is, keeps the quote of a priced item, and hides the amount of a notebook', async () => {
    vi.mocked(catalogClient.getOrderPage).mockResolvedValue(page([
      order('CK-1', { trackerManaged: true, status: 'PRODUCTION_PLANNING', workflowStep: { order: 5, title: 'Production Planning', total: 9, completed: 4 } }),
      order('CK-2', { category: 'NOTEBOOKS', trackerManaged: true, pricingStatus: 'NOT_APPLICABLE', totalAmount: 0, status: 'PRINTING_PRESS', workflowStep: null }),
    ]));
    render(<SaAllOrdersPanel onNewOrder={vi.fn()} />);
    const flier = await screen.findByRole('row', { name: /CK-1/ });
    expect(flier).toHaveTextContent('5 · Production Planning');
    expect(flier).toHaveTextContent('4 of 9 steps done');
    expect(flier).toHaveTextContent('₹500.00');
    const notebook = screen.getByRole('row', { name: /CK-2/ });
    expect(notebook).toHaveTextContent('Printing press');
    expect(within(notebook).getAllByRole('cell')[3]).toHaveTextContent(/^—$/);
  });

  // Quotation & Billing: accepting a notebook's quotation marks the order QUOTED with the agreed total; reopening clears it.
  it('shows the agreed total of a notebook on a workflow once its quotation is accepted, and a dash before', async () => {
    vi.mocked(catalogClient.getOrderPage).mockResolvedValue(page([
      order('CK-3', { category: 'NOTEBOOKS', trackerManaged: true, pricingStatus: 'QUOTED', totalAmount: 320810, status: 'PRINTING_PRESS', workflowStep: null }),
      order('CK-4', { category: 'NOTEBOOKS', trackerManaged: true, pricingStatus: 'PENDING_PRICING', totalAmount: 0, status: 'PRINTING_PRESS', workflowStep: null }),
    ]));
    render(<SaAllOrdersPanel onNewOrder={vi.fn()} />);
    const accepted = await screen.findByRole('row', { name: /CK-3/ });
    expect(within(accepted).getAllByRole('cell')[3]).toHaveTextContent('₹3,208.10');
    expect(within(screen.getByRole('row', { name: /CK-4/ })).getAllByRole('cell')[3]).toHaveTextContent(/^—$/);
  });

  it('opens a workflow order through the workflow entry, and any other placed form order as an ordinary one', async () => {
    vi.mocked(catalogClient.getOrderPage).mockResolvedValue(page([order('CK-7', { trackerManaged: true, status: 'ORDER_DETAILS' })]));
    render(<SaAllOrdersPanel onNewOrder={vi.fn()} />);
    fireEvent.click(within(await screen.findByRole('row', { name: /CK-7/ })).getByRole('button', { name: 'View' }));
    expect(screen.getByText('order CK-7 on a workflow: true')).toBeInTheDocument();
  });

  it('describes an invoice by the order number and keeps the CK id as its order reference', async () => {
    vi.mocked(catalogClient.getOrderPage).mockResolvedValue(page([
      order('CK-1015', { formVersion: 1, status: 'APPROVED', orderNumber: 'NB-DPS_GUR-26-11-13-0042', category: 'NOTEBOOKS' }),
    ]));
    vi.mocked(api.get).mockRejectedValue({ response: { status: 404 } });
    vi.mocked(api.post).mockResolvedValue({ data: { id: 'INV-1', orderRef: 'CK-1015', description: 'NB-DPS_GUR-26-11-13-0042' } });
    render(<SaAllOrdersPanel onNewOrder={vi.fn()} />);
    fireEvent.click(within(await screen.findByRole('row', { name: /NB-DPS_GUR/ })).getByRole('button', { name: 'Invoice' }));
    const dialog = await screen.findByRole('dialog', { name: 'Invoice' });
    expect(api.get).toHaveBeenCalledWith('/billing/sa/invoices/by-order/CK-1015');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Send to school' }));
    await waitFor(() => expect(api.post).toHaveBeenCalledWith('/billing/sa/invoices', expect.objectContaining({
      orderRef: 'CK-1015', description: 'NB-DPS_GUR-2611130042',
    })));
  });
});

describe('All orders and order invoices', () => {
  it('manualInvoiceSeedsFromSubtotal', async () => {
    // Billing adds its GST on top, so the seed is the pre-GST subtotal: ₹1,000, not the ₹1,180 total.
    vi.mocked(catalogClient.getOrderPage).mockResolvedValue(page([
      order('CK-2001', { formVersion: 1, status: 'APPROVED', category: 'TROPHIES', subtotal: 100000, gst: 18000, totalAmount: 118000 }),
    ]));
    vi.mocked(catalogClient.listOrderInvoices).mockResolvedValue([] as never);
    vi.mocked(api.get).mockRejectedValue({ response: { status: 404 } });
    render(<SaAllOrdersPanel onNewOrder={vi.fn()} />);
    fireEvent.click(within(await screen.findByRole('row', { name: /CK-2001/ })).getByRole('button', { name: 'Invoice' }));
    const dialog = await screen.findByRole('dialog', { name: 'Invoice' });
    expect(within(dialog).getByLabelText('Rate (₹)')).toHaveValue(1000);
    expect(within(dialog).getByLabelText('Rate (₹)')).not.toHaveValue(1180);
    expect(within(dialog).getByText('₹1,120.00')).toBeInTheDocument();
  });

  it('eligibleOrderHidesManualInvoice', async () => {
    vi.mocked(catalogClient.getOrderPage).mockResolvedValue(page([
      order('CK-3001', { formVersion: 2, status: 'APPROVED', category: 'FLIERS' }),
      order('CK-3002', { formVersion: 2, status: 'APPROVED', category: 'NOTEBOOKS', trackerManaged: true }),
      order('CK-3003', { formVersion: 1, status: 'APPROVED', category: 'TROPHIES' }),
    ]));
    vi.mocked(catalogClient.listOrderInvoices).mockResolvedValue([{ id: 'oi-1', invoiceNumber: 'CK/2026-27/0007', orderId: 'CK-3002', orderNumber: null,
      schoolId: 7, schoolName: 'Delhi Public School', issuedOn: '2026-12-20', dueOn: '2027-01-04', grandTotalPaise: 59000, gstTotalPaise: 9000,
      paymentStatus: 'AWAITING_PAYMENT', paidAt: null }] as never);
    vi.mocked(catalogClient.getOrderInvoiceStats).mockResolvedValue({ count: 1, totalPaise: 59000, paidPaise: 0, awaitingPaise: 59000, issuedThisMonth: 1 } as never);
    render(<SaAllOrdersPanel onNewOrder={vi.fn()} />);

    // A form order of a quotation category without an invoice yet: the way to its quotation, never the manual invoice.
    const fliers = await screen.findByRole('row', { name: /CK-3001/ });
    expect(within(fliers).queryByRole('button', { name: 'Invoice' })).toBeNull();
    expect(within(fliers).getByRole('button', { name: 'Quotation' })).toBeInTheDocument();
    // Invoiced: its invoice number, looked up by order id.
    const notebooks = screen.getByRole('row', { name: /CK-3002/ });
    expect(await within(notebooks).findByRole('button', { name: 'Invoice CK/2026-27/0007' })).toHaveTextContent('CK/2026-27/0007');
    expect(within(notebooks).queryByRole('button', { name: 'Quotation' })).toBeNull();
    expect(within(notebooks).queryByRole('button', { name: 'Invoice' })).toBeNull();
    // Other categories keep the manual invoice.
    const trophies = screen.getByRole('row', { name: /CK-3003/ });
    expect(within(trophies).getByRole('button', { name: 'Invoice' })).toBeInTheDocument();
    expect(within(trophies).queryByRole('button', { name: 'Quotation' })).toBeNull();
    // Every order invoice was loaded, so there is no note about older numbers.
    expect(screen.queryByText(/Invoice numbers are shown for the latest/)).toBeNull();
    expect(catalogClient.listOrderInvoices).toHaveBeenCalledWith({ limit: 500 });

    // Both open the order on its quotation.
    fireEvent.click(within(notebooks).getByRole('button', { name: 'Invoice CK/2026-27/0007' }));
    expect(await screen.findByText('order CK-3002 on a workflow: true, view: quotation')).toBeInTheDocument();
  });

  it('legacyEligibleOrderKeepsManualInvoice', async () => {
    // A legacy-form order has no quotation (its form route refuses it), so a quotation category keeps the manual invoice.
    const legacy = order('CK-4001', { formVersion: 1, status: 'APPROVED', category: 'FLIERS', subtotal: 100000, gst: 18000, totalAmount: 118000 });
    vi.mocked(catalogClient.getOrderPage).mockResolvedValue(page([legacy]));
    vi.mocked(catalogClient.listOrderInvoices).mockResolvedValue([] as never);
    vi.mocked(api.get).mockImplementation(async (url) => {
      if (String(url) === '/catalog/orders/CK-4001') return { data: legacy };
      throw { response: { status: 404 } };
    });
    render(<SaAllOrdersPanel onNewOrder={vi.fn()} />);
    const row = await screen.findByRole('row', { name: /CK-4001/ });
    expect(within(row).queryByRole('button', { name: 'Quotation' })).toBeNull();
    expect(within(row).getByRole('button', { name: 'Invoice' })).toBeInTheDocument();

    fireEvent.click(within(row).getByRole('button', { name: 'View' }));
    const detail = await screen.findByRole('dialog', { name: 'Order detail' });
    fireEvent.click(await within(detail).findByRole('button', { name: 'Generate invoice' }));
    const dialog = await screen.findByRole('dialog', { name: 'Invoice' });
    expect(within(dialog).getByLabelText('Rate (₹)')).toHaveValue(1000);
    expect(api.get).toHaveBeenCalledWith('/billing/sa/invoices/by-order/CK-4001');
  });

  it('says when older order invoice numbers are not shown', async () => {
    vi.mocked(catalogClient.getOrderPage).mockResolvedValue(page([order('CK-5001', { formVersion: 2, status: 'APPROVED', category: 'FLIERS' })]));
    vi.mocked(catalogClient.listOrderInvoices).mockResolvedValue([] as never);
    vi.mocked(catalogClient.getOrderInvoiceStats).mockResolvedValue({ count: 612, totalPaise: 0, paidPaise: 0, awaitingPaise: 0, issuedThisMonth: 0 } as never);
    render(<SaAllOrdersPanel onNewOrder={vi.fn()} />);
    expect(await screen.findByText(/Invoice numbers are shown for the latest 0 of 612 order invoices\./)).toBeInTheDocument();
  });
});
