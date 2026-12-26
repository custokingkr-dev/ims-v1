import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import api from '../../../services/api';
import { catalogClient } from '../../../services/catalogApi';
import { SaInvoicesPanel } from './SaInvoicesPanel';
import { SaRevenuePanel } from './SaRevenuePanel';

// The Invoices screen reads two ledgers: billing's manual invoices (whole rupees) and school-core's
// order invoices issued from accepted quotations (paise). Each loads on its own.

const auth = vi.hoisted(() => ({ user: { role: 'OPERATOR_SUPERADMIN', permissions: ['invoice:read', 'invoice:create', 'order:read'] } }));
vi.mock('../../../contexts/AuthContext', () => ({ useAuth: () => auth }));
vi.mock('../../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), patch: vi.fn(), put: vi.fn() } }));
vi.mock('../../../services/catalogApi', () => ({ catalogClient: {
  listOrderInvoices: vi.fn(), getOrderInvoiceStats: vi.fn(), getInvoiceSellerProfile: vi.fn(), updateInvoiceSellerProfile: vi.fn(),
} }));
vi.mock('../../../features/orders/workflow', () => ({
  OrderDetailEntry: ({ orderId, backLabel, initialView }: { orderId: string; backLabel?: string; initialView?: string }) =>
    <p>order {orderId} detail ({backLabel}, view: {initialView ?? 'default'})</p>,
}));

const manual = { id: 'INV-1', school: 'School Seven', description: '', orderRef: 'CK-7', qty: 1, rate: 1000, amount: 1000,
  gstAmount: 120, total: 1120, status: 'Awaiting payment', issuedAt: '2026-12-01', dueAt: '2026-12-15' };
const manualStats = { sentThisMonth: 2, paid: 1, pending: 1, totalInvoiced: 1120, periodStart: '2026-12-01', periodEndExclusive: '2027-01-01', reportingTimeZone: 'Asia/Kolkata' };
const orderInvoice = { id: 'oi-1', invoiceNumber: 'CK/2026-27/0001', orderId: 'CK-9', orderNumber: null, schoolId: 9, schoolName: 'School Nine',
  issuedOn: '2026-12-20', dueOn: '2027-01-19', grandTotalPaise: 320810, gstTotalPaise: 48936, paymentStatus: 'AWAITING_PAYMENT', paidAt: null };
const orderStats = { count: 1, totalPaise: 320810, paidPaise: 0, awaitingPaise: 320810, issuedThisMonth: 1 };
const failure = (message: string) => ({ response: { status: 503, data: { message } } });

const profile = { name: 'Custoking', addressLine1: '', addressLine2: '', gstin: '', pan: '', stateName: '', stateCode: '', contactPhone: '',
  contactEmail: '', bankName: '', bankAccountNumber: '', bankIfsc: '', defaultDueDays: 15, terms: '', version: 3, updatedBy: null, updatedAt: null };

function manualLedger(ok = true) {
  vi.mocked(api.get).mockImplementation(async (url) => {
    if (!ok) throw failure('Billing is unavailable.');
    return { data: String(url) === '/billing/sa/invoices' ? [manual] : String(url) === '/billing/sa/invoices/stats' ? manualStats : [] };
  });
}

const stat = (label: string) => screen.getByText(label).closest('.ck-stat') as HTMLElement;

beforeEach(() => {
  vi.clearAllMocks();
  auth.user.role = 'OPERATOR_SUPERADMIN';
  manualLedger();
  vi.mocked(catalogClient.listOrderInvoices).mockResolvedValue([orderInvoice] as never);
  vi.mocked(catalogClient.getOrderInvoiceStats).mockResolvedValue(orderStats as never);
});
afterEach(cleanup);

describe('Invoices screen with order invoices', () => {
  it('listsBothLedgers', async () => {
    render(<SaInvoicesPanel />);
    const orderRow = await screen.findByRole('row', { name: /CK\/2026-27\/0001/ });
    expect(within(orderRow).getByText('Order invoice')).toBeInTheDocument();
    expect(within(orderRow).getByText('₹3,208.10')).toBeInTheDocument();
    expect(within(orderRow).getByText('School Nine')).toBeInTheDocument();
    expect(within(orderRow).getByText('Awaiting payment')).toBeInTheDocument();
    const manualRow = screen.getByRole('row', { name: /INV-1/ });
    expect(within(manualRow).getByText('Manual')).toBeInTheDocument();
    expect(within(manualRow).getByText('₹1,120.00')).toBeInTheDocument();
    // Newest issue date first across both ledgers.
    const bodyRows = screen.getAllByRole('row').slice(1);
    expect(bodyRows[0]).toBe(orderRow);
    expect(bodyRows[1]).toBe(manualRow);

    expect(catalogClient.listOrderInvoices).toHaveBeenCalledWith({ limit: 500 });
  });

  it('viewOrderOpensTheQuotation', async () => {
    // An order invoice opens on its order's quotation, where the quotation panel downloads it and marks it paid.
    render(<SaInvoicesPanel />);
    const orderRow = await screen.findByRole('row', { name: /CK\/2026-27\/0001/ });
    fireEvent.click(within(orderRow).getByRole('button', { name: 'View order' }));
    expect(await screen.findByText('order CK-9 detail (Back to invoices, view: quotation)')).toBeInTheDocument();
  });

  it('bothLedgersFailingShowsEachAlert', async () => {
    manualLedger(false);
    vi.mocked(catalogClient.listOrderInvoices).mockRejectedValueOnce(failure('Order invoices are unavailable.'));
    render(<SaInvoicesPanel />);
    const alerts = await screen.findAllByRole('alert');
    expect(alerts).toHaveLength(2);
    expect(alerts[0]).toHaveTextContent('Manual invoices did not load: Billing is unavailable.');
    expect(alerts[1]).toHaveTextContent('Order invoices did not load: Order invoices are unavailable.');
    expect(screen.queryByRole('table')).toBeNull();
    // Each Retry reloads its own ledger.
    fireEvent.click(within(alerts[1]).getByRole('button', { name: 'Retry' }));
    expect(await screen.findByRole('row', { name: /CK\/2026-27\/0001/ })).toBeInTheDocument();
    expect(screen.getAllByRole('alert')).toHaveLength(1);
  });

  it('orderCountsSayWhenCapped', async () => {
    // The list holds the latest 500 order invoices; past that Paid and Pending count only those and say so.
    vi.mocked(catalogClient.getOrderInvoiceStats).mockResolvedValue({ ...orderStats, count: 612 } as never);
    render(<SaInvoicesPanel />);
    await screen.findByRole('row', { name: /CK\/2026-27\/0001/ });
    expect(within(stat('Paid')).getByText('Partial: latest 1 of 612 order invoices counted')).toBeInTheDocument();
    expect(within(stat('Pending')).getByText('Partial: latest 1 of 612 order invoices counted')).toBeInTheDocument();
    expect(screen.getByText('Showing the latest 1 of 612 order invoices.')).toBeInTheDocument();
    cleanup();

    render(<SaRevenuePanel />);
    await screen.findByText('Total invoiced (GMV)');
    expect(within(stat('Paid')).getByText('Partial: latest 1 of 612 order invoices counted')).toBeInTheDocument();
    expect(catalogClient.listOrderInvoices).toHaveBeenLastCalledWith({ limit: 500 });
  });

  it('revenueAsksOrderLedgerOnlyForOperatorSuperadmin', async () => {
    auth.user.role = 'SUPERADMIN';
    render(<SaRevenuePanel />);
    expect(await screen.findByText('₹1,120.00')).toBeInTheDocument();
    expect(catalogClient.getOrderInvoiceStats).not.toHaveBeenCalled();
    expect(catalogClient.listOrderInvoices).not.toHaveBeenCalled();
    expect(screen.queryByText(/These totals are partial/)).toBeNull();
    expect(screen.queryByText(/Partial:/)).toBeNull();
    cleanup();

    // Billing failing is then the whole story: one alert with its reason and a Retry.
    manualLedger(false);
    render(<SaRevenuePanel />);
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Billing is unavailable.');
    expect(within(alert).getByRole('button', { name: 'Retry' })).toBeInTheDocument();
    expect(catalogClient.getOrderInvoiceStats).not.toHaveBeenCalled();
  });

  it('oneLedgerFailingStillShowsTheOther', async () => {
    vi.mocked(catalogClient.listOrderInvoices).mockRejectedValueOnce(failure('Order invoices are unavailable.'));
    render(<SaInvoicesPanel />);
    expect(await screen.findByRole('row', { name: /INV-1/ })).toBeInTheDocument();
    const alert = await screen.findByRole('alert');
    expect(within(alert).getByText(/Order invoices are unavailable\./)).toBeInTheDocument();
    fireEvent.click(within(alert).getByRole('button', { name: 'Retry' }));
    expect(await screen.findByRole('row', { name: /CK\/2026-27\/0001/ })).toBeInTheDocument();
    expect(catalogClient.listOrderInvoices).toHaveBeenCalledTimes(2);
    await waitFor(() => expect(screen.queryByRole('alert')).toBeNull());
    cleanup();

    manualLedger(false);
    render(<SaInvoicesPanel />);
    expect(await screen.findByRole('row', { name: /CK\/2026-27\/0001/ })).toBeInTheDocument();
    const billingAlert = await screen.findByRole('alert');
    expect(within(billingAlert).getByText(/Billing is unavailable\./)).toBeInTheDocument();
    expect(within(billingAlert).getByRole('button', { name: 'Retry' })).toBeInTheDocument();
    expect(screen.queryByRole('row', { name: /INV-1/ })).toBeNull();
    // The figures still show the order ledger and say the total is partial.
    expect(within(stat('Total invoiced')).getByText('₹3,208.10')).toBeInTheDocument();
    expect(within(stat('Total invoiced')).getByText('Partial: manual invoices did not load')).toBeInTheDocument();
  });

  it('statsAddBothLedgers', async () => {
    render(<SaInvoicesPanel />);
    await screen.findByRole('row', { name: /CK\/2026-27\/0001/ });
    // ₹1,120 whole rupees + 3,20,810 paise = ₹4,328.10.
    expect(within(stat('Total invoiced')).getByText('₹4,328.10')).toBeInTheDocument();
    expect(within(stat('Issued this month')).getByText('3')).toBeInTheDocument();
    expect(within(stat('Pending')).getByText('2')).toBeInTheDocument();
    expect(within(stat('Paid')).getByText('1')).toBeInTheDocument();
    cleanup();

    render(<SaRevenuePanel />);
    expect(await screen.findByText('₹4,328.10')).toBeInTheDocument();
    expect(within(stat('Issued this month')).getByText('3')).toBeInTheDocument();
    cleanup();

    // One statistics call failing: the other's figures, named as partial.
    vi.mocked(catalogClient.getOrderInvoiceStats).mockRejectedValue(failure('Order invoice statistics are unavailable.'));
    render(<SaRevenuePanel />);
    expect(await screen.findByText('₹1,120.00')).toBeInTheDocument();
    expect(within(stat('Total invoiced (GMV)')).getByText('Partial: order invoices did not load')).toBeInTheDocument();
    expect(screen.getByText(/These totals are partial\./)).toHaveTextContent('Order invoice statistics are unavailable.');
  });

  it('sellerDetailsSaveAndConflict', async () => {
    vi.mocked(catalogClient.getInvoiceSellerProfile).mockResolvedValue(profile as never);
    vi.mocked(catalogClient.updateInvoiceSellerProfile).mockResolvedValueOnce({ ...profile, gstin: '29ABCDE1234F1Z5', version: 4 } as never);
    render(<SaInvoicesPanel />);
    fireEvent.click(await screen.findByRole('button', { name: 'Invoice details' }));
    const dialog = await screen.findByRole('dialog', { name: 'Invoice details' });
    expect(await within(dialog).findByLabelText('Seller name')).toHaveValue('Custoking');
    // Nothing is invented: empty fields stay empty.
    expect(within(dialog).getByLabelText('PAN')).toHaveValue('');

    // A malformed GSTIN is refused before it reaches the server; it is upper-cased as typed.
    fireEvent.change(within(dialog).getByLabelText('GSTIN'), { target: { value: '29abcde1234f1z' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Save details' }));
    expect(await within(dialog).findByText('Enter a 15-character GSTIN, such as 29ABCDE1234F1Z5.')).toBeInTheDocument();
    expect(catalogClient.updateInvoiceSellerProfile).not.toHaveBeenCalled();

    fireEvent.change(within(dialog).getByLabelText('GSTIN'), { target: { value: '29abcde1234f1z5' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Save details' }));
    await waitFor(() => expect(catalogClient.updateInvoiceSellerProfile).toHaveBeenCalledWith(expect.objectContaining({
      version: 3, name: 'Custoking', gstin: '29ABCDE1234F1Z5', defaultDueDays: 15,
    })));
    expect(await within(dialog).findByText('Invoice details saved.')).toBeInTheDocument();

    // Someone else saved first: the server's message and a Reload, which fetches the current version.
    vi.mocked(catalogClient.updateInvoiceSellerProfile).mockRejectedValueOnce({ response: { status: 409, data: { message: 'The invoice details were changed by someone else.' } } });
    vi.mocked(catalogClient.getInvoiceSellerProfile).mockResolvedValue({ ...profile, name: 'Custoking Pvt Ltd', version: 5 } as never);
    fireEvent.change(within(dialog).getByLabelText('Phone'), { target: { value: '9800000000' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Save details' }));
    await waitFor(() => expect(catalogClient.updateInvoiceSellerProfile).toHaveBeenLastCalledWith(expect.objectContaining({ version: 4, contactPhone: '9800000000' })));
    const conflict = await within(dialog).findByRole('alert');
    expect(conflict).toHaveTextContent('The invoice details were changed by someone else.');
    fireEvent.click(within(conflict).getByRole('button', { name: 'Reload' }));
    expect(await within(dialog).findByDisplayValue('Custoking Pvt Ltd')).toBeInTheDocument();
    expect(within(dialog).queryByRole('alert')).toBeNull();

    // A field the server refuses arrives as its message.
    vi.mocked(catalogClient.updateInvoiceSellerProfile).mockRejectedValueOnce({ response: { status: 400, data: { message: 'contactEmail is not an e-mail address' } } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Save details' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('contactEmail is not an e-mail address');
  });
});
