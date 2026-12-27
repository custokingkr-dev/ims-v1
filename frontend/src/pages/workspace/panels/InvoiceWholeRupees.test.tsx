import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import api from '../../../services/api';
import { catalogClient } from '../../../services/catalogApi';
import { SaAllOrdersPanel } from './SaAllOrdersPanel';
import { SaInvoicesPanel } from './SaInvoicesPanel';
import { SaRevenuePanel } from './SaRevenuePanel';
import { gstOf, orderSubtotalWholeRupees, paiseToWholeRupees } from './invoiceMoney';

// DF-01: billing's invoice ledger is whole rupees (billing V9), while orders are priced in paise.
// These screens used to divide every invoice amount by 100 and label the rate "paise", so a
// stored ₹1,120 invoice showed as ₹11.20 and an order's paise total was sent as rupees.

const auth = vi.hoisted(() => ({ user: { role: 'OPERATOR_SUPERADMIN', permissions: [] as string[] } }));
vi.mock('../../../contexts/AuthContext', () => ({ useAuth: () => auth }));
vi.mock('../../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), patch: vi.fn(), put: vi.fn() } }));
vi.mock('../../../services/catalogApi', () => ({ catalogClient: { getOrderPage: vi.fn(), getOrderSummary: vi.fn(), updateOrderStatus: vi.fn(), markDelivered: vi.fn(), listOrderInvoices: vi.fn(), getOrderInvoiceStats: vi.fn() } }));
vi.mock('../../../features/catalog/useCategoryLabel', () => ({ useCategoryLabel: () => (code: string) => code }));

const stored = { id: 'INV-1', school: 'School Seven', description: 'Fliers', orderRef: 'CK-7', qty: 1, rate: 1000, amount: 1000,
  gstAmount: 120, total: 1120, status: 'Awaiting payment', issuedAt: '2026-12-01', dueAt: '2026-12-15' };
const stats = { sentThisMonth: 1, paid: 0, pending: 1, totalInvoiced: 1120, periodStart: '2026-12-01', periodEndExclusive: '2027-01-01', reportingTimeZone: 'Asia/Kolkata' };

beforeEach(() => {
  vi.clearAllMocks();
  auth.user = { role: 'OPERATOR_SUPERADMIN', permissions: ['order:read', 'order:update', 'order:fulfill', 'order:create', 'invoice:read', 'invoice:create'] };
  vi.mocked(api.get).mockImplementation(async url => ({ data: String(url) === '/billing/sa/invoices' ? [stored]
    : String(url) === '/billing/sa/invoices/stats' ? stats : [] }));
  vi.mocked(api.post).mockImplementation(async (_url, body: any) => ({ data: { ...stored, id: 'INV-2', ...body } }));
});
afterEach(cleanup);

describe('invoice money helpers', () => {
  it('rounds GST half up on whole rupees, as billing does', () => {
    expect(gstOf(1000)).toBe(120);
    expect(gstOf(125)).toBe(15);
    expect(gstOf(1875)).toBe(225);
    expect(gstOf(4)).toBe(0);
    expect(gstOf(5)).toBe(1); // 0.6 rounds up
  });

  it('converts an order paise total to the nearest whole rupee', () => {
    expect(paiseToWholeRupees(50000)).toBe(500);
    expect(paiseToWholeRupees(12349)).toBe(123);
    expect(paiseToWholeRupees(12350)).toBe(124);
    expect(paiseToWholeRupees(0)).toBe(0);
  });

  it('zeroSubtotalFallsBackToTotalLessGst', () => {
    // A row written with only a total stores a zero subtotal; seeding ₹0 would bill nothing.
    expect(orderSubtotalWholeRupees({ subtotal: 0, gst: 18000, totalAmount: 118000 })).toBe(1000);
    expect(orderSubtotalWholeRupees({ subtotal: 0, gst: 0, totalAmount: 50000 })).toBe(500);
    // Never below zero, and a genuinely unpriced order stays at zero.
    expect(orderSubtotalWholeRupees({ subtotal: 0, gst: 90000, totalAmount: 50000 })).toBe(0);
    expect(orderSubtotalWholeRupees({ subtotal: 0, gst: 0, totalAmount: 0 })).toBe(0);
    // A stored subtotal is used as it is; a missing one falls back the same way.
    expect(orderSubtotalWholeRupees({ subtotal: 100000, gst: 18000, totalAmount: 118000 })).toBe(1000);
    expect(orderSubtotalWholeRupees({ gst: 18000, totalAmount: 118000 })).toBe(1000);
  });
});

describe('invoice amounts are whole rupees on every screen', () => {
  it('shows a stored ₹1,120 invoice as ₹1,120 in the list, the total KPI and the invoice', async () => {
    render(<SaInvoicesPanel />);
    const row = await screen.findByRole('row', { name: /INV-1/ });
    expect(within(row).getByText('₹1,120.00')).toBeInTheDocument();
    expect(screen.getAllByText('₹1,120.00')).toHaveLength(2);
    expect(screen.queryByText('₹11.20')).not.toBeInTheDocument();

    fireEvent.click(within(row).getByRole('button', { name: 'View' }));
    const dialog = await screen.findByRole('dialog', { name: 'Invoice' });
    expect(within(dialog).getByLabelText('Rate (₹)')).toHaveValue(1000);
    expect(within(dialog).queryByText(/paise/i)).not.toBeInTheDocument();
    expect(within(dialog).getByText('₹1,000.00')).toBeInTheDocument();
    expect(within(dialog).getByText('₹120.00')).toBeInTheDocument();
    expect(within(dialog).getByText('₹1,120.00')).toBeInTheDocument();
  });

  it('sends a typed rate unchanged and previews the total billing will store', async () => {
    render(<SaInvoicesPanel />);
    fireEvent.click(await screen.findByRole('button', { name: 'Create invoice' }));
    const dialog = await screen.findByRole('dialog', { name: 'Invoice' });
    fireEvent.change(within(dialog).getByLabelText('Bill to'), { target: { value: 'School Seven' } });
    fireEvent.change(within(dialog).getByLabelText('Rate (₹)'), { target: { value: '1000' } });
    expect(within(dialog).getByText('₹1,120.00')).toBeInTheDocument();

    fireEvent.click(within(dialog).getByRole('button', { name: 'Send to school' }));
    await waitFor(() => expect(api.post).toHaveBeenCalledWith('/billing/sa/invoices', expect.objectContaining({ qty: 1, rate: 1000, amount: 1000 })));
  });

  it('turns an order priced at 50,000 paise into a ₹500 invoice, not ₹50,000', async () => {
    vi.mocked(api.get).mockRejectedValue({ response: { status: 404 } });
    vi.mocked(catalogClient.getOrderSummary).mockResolvedValue({ totalOrders: 1 } as never);
    vi.mocked(catalogClient.getOrderPage).mockResolvedValue({ content: [{ id: 'CK-7', schoolId: 7, schoolName: 'School Seven', category: 'FLIERS',
      formVersion: 1, status: 'APPROVED', pricingStatus: 'QUOTED', totalAmount: 50000, placedAt: '2026-12-01' }], page: 0, size: 200, totalElements: 1, totalPages: 1 } as never);
    render(<SaAllOrdersPanel onNewOrder={vi.fn()} />);
    const row = await screen.findByRole('row', { name: /CK-7/ });
    expect(within(row).getByText('₹500.00')).toBeInTheDocument();

    fireEvent.click(within(row).getByRole('button', { name: 'Invoice' }));
    const dialog = await screen.findByRole('dialog', { name: 'Invoice' });
    expect(within(dialog).getByLabelText('Rate (₹)')).toHaveValue(500);
    expect(within(dialog).getByText('₹500.00')).toBeInTheDocument();
    expect(within(dialog).getByText('₹60.00')).toBeInTheDocument();
    expect(within(dialog).getByText('₹560.00')).toBeInTheDocument();

    fireEvent.click(within(dialog).getByRole('button', { name: 'Send to school' }));
    await waitFor(() => expect(api.post).toHaveBeenCalledWith('/billing/sa/invoices', expect.objectContaining({ orderRef: 'CK-7', qty: 1, rate: 500, amount: 500 })));
  });

  it('reports the total invoiced in whole rupees on Invoice analytics', async () => {
    vi.mocked(api.get).mockResolvedValue({ data: { ...stats, totalInvoiced: 125000 } });
    render(<SaRevenuePanel />);
    expect(await screen.findByText('₹1,25,000.00')).toBeInTheDocument();
  });
});
