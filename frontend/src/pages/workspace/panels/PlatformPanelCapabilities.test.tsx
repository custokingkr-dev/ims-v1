import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import api from '../../../services/api';
import { catalogClient } from '../../../services/catalogApi';
import { markFirefightingVendorPaid } from '../../../api/dashboardCommandCenterApi';
import { SaAllOrdersPanel } from './SaAllOrdersPanel';
import { SaInvoicesPanel } from './SaInvoicesPanel';
import { SaSchoolsPanel } from './SaSchoolsPanel';
import { FirefightingOrdersPanel } from './FirefightingOrdersPanel';
import { SaOrderApprovalsPanel } from './SaOrderApprovalsPanel';

const auth = vi.hoisted(() => ({ user: { role: 'OPERATOR_SUPERADMIN', permissions: [] as string[] } }));
vi.mock('../../../contexts/AuthContext', () => ({ useAuth: () => auth }));
vi.mock('../../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), patch: vi.fn(), put: vi.fn() } }));
vi.mock('../../../services/catalogApi', () => ({ catalogClient: { getOrderPage: vi.fn(), getOrderSummary: vi.fn(), updateOrderStatus: vi.fn(), markDelivered: vi.fn(), listOrderInvoices: vi.fn(), getOrderInvoiceStats: vi.fn() } }));
vi.mock('../../../api/dashboardCommandCenterApi', () => ({ markFirefightingVendorPaid: vi.fn() }));
vi.mock('../../../features/catalog/useCategoryLabel', () => ({ useCategoryLabel: () => (code: string) => code }));
const order = { id: 'CK-7', schoolId: 7, schoolName: 'School Seven', category: 'TROPHIES', formVersion: 1, status: 'APPROVED', totalAmount: 50000 };
const invoice = { id: 'INV-7', school: 'School Seven', description: 'Fliers', orderRef: 'CK-7', qty: 1, rate: 50000, total: 50000, status: 'Awaiting payment' };
const school = { id: 7, name: 'School Seven', shortCode: 'SS', active: true, configuredClassCount: 12, configuredSectionCount: 2, photoImportFolder: { status: 'FAILED' } };
const ff = ['APPROVED', 'CUSTOKING_APPROVED', 'FULFILLED'].map((status, index) => ({ code: `FF-${index + 1}`, title: 'Paper', status, category: 'Stationery', createdAt: '2026-12-01', amount: 500 }));
const grants = ['order:read', 'order:update', 'order:fulfill', 'order:approve', 'order:reject', 'order:create', 'invoice:read', 'invoice:create', 'school:read', 'school:create', 'school:update', 'student:photo-import', 'firefighting:read', 'firefighting:fulfill', 'firefighting:update'];
beforeEach(() => {
  vi.clearAllMocks();
  auth.user = { role: 'OPERATOR_SUPERADMIN', permissions: [...grants] };
  vi.mocked(api.get).mockImplementation(async url => ({ data: String(url) === '/sa/schools' ? [school]
    : String(url) === '/billing/sa/invoices' ? [invoice] : String(url).startsWith('/billing/sa/invoices/by-order') ? invoice
      : String(url) === '/catalog/orders/CK-7' ? order : String(url) === '/ff/requests' ? ff : [] }));
  vi.mocked(api.post).mockResolvedValue({ data: invoice });
  vi.mocked(api.patch).mockResolvedValue({ data: invoice });
  vi.mocked(catalogClient.getOrderPage).mockResolvedValue({ content: [order], page: 0, size: 200, totalElements: 1, totalPages: 1 } as never);
  vi.mocked(catalogClient.getOrderSummary).mockResolvedValue({ totalOrders: 1 } as never);
});
afterEach(() => { cleanup(); vi.restoreAllMocks(); });

describe('platform panel mutation capabilities', () => {
  it.each(['SUPERADMIN', 'OPERATOR_SUPERADMIN'])('keeps existing-order views read-only for %s without write grants', async role => {
    auth.user = { role, permissions: ['order:read', 'invoice:read'] };
    vi.mocked(catalogClient.getOrderPage).mockResolvedValue({ content: [order, { ...order, id: 'CK-8', status: 'AWAITING_APPROVAL' }], totalPages: 1 } as never);
    render(<SaAllOrdersPanel onNewOrder={vi.fn()} />);
    const row = await screen.findByRole('row', { name: /CK-7/ });
    expect(screen.queryAllByRole('button', { name: /Accept|Mark delivered|Invoice|New order request/ })).toHaveLength(0);
    fireEvent.click(within(row).getByRole('button', { name: 'View' }));
    const detail = await screen.findByRole('dialog', { name: 'Order detail' });
    expect(within(detail).queryByRole('button', { name: 'Update status' })).not.toBeInTheDocument();
    expect(within(detail).queryByRole('combobox')).not.toBeInTheDocument();
    expect(catalogClient.updateOrderStatus).not.toHaveBeenCalled();
    expect(catalogClient.markDelivered).not.toHaveBeenCalled();
  });
  it('lets an order fulfiller mark delivery without allowing general status changes', async () => {
    auth.user.permissions = ['order:read', 'order:fulfill'];
    render(<SaAllOrdersPanel onNewOrder={vi.fn()} />);
    fireEvent.click(await screen.findByRole('button', { name: 'Mark delivered' }));
    await waitFor(() => expect(catalogClient.markDelivered).toHaveBeenCalledWith({ id: 'CK-7' }));
    fireEvent.click(screen.getByRole('button', { name: 'View' }));
    expect(within(await screen.findByRole('dialog', { name: 'Order detail' })).queryByRole('button', { name: 'Update status' })).not.toBeInTheDocument();
  });
  it('keeps invoice readers from creating or editing invoices', async () => {
    auth.user.permissions = ['invoice:read'];
    render(<SaInvoicesPanel />);
    fireEvent.click(within(await screen.findByRole('row', { name: /INV-7/ })).getByRole('button', { name: 'View' }));
    expect(screen.queryAllByRole('button', { name: /Create invoice|Edit invoice|Send to school/ })).toHaveLength(0);
    expect(screen.getByRole('textbox', { name: 'Description' })).toBeDisabled();
    expect(api.post).not.toHaveBeenCalled();
    expect(api.patch).not.toHaveBeenCalled();
  });
  it('disables an invoice edit if its create capability is revoked', async () => {
    const view = render(<SaInvoicesPanel />);
    fireEvent.click(within(await screen.findByRole('row', { name: /INV-7/ })).getByRole('button', { name: 'View' }));
    fireEvent.click(screen.getByRole('button', { name: 'Edit invoice' }));
    expect(screen.getByRole('textbox', { name: 'Description' })).toBeEnabled();
    auth.user.permissions = ['invoice:read'];
    view.rerender(<SaInvoicesPanel />);
    expect(screen.getByRole('textbox', { name: 'Description' })).toBeDisabled();
    expect(screen.queryByRole('button', { name: 'Save changes' })).not.toBeInTheDocument();
    expect(api.patch).not.toHaveBeenCalled();
  });
  it('closes an All orders invoice when the same account changes to restricted Superadmin', async () => {
    const view = render(<SaAllOrdersPanel onNewOrder={vi.fn()} />);
    fireEvent.click(await screen.findByRole('button', { name: 'Invoice' }));
    expect(await screen.findByRole('dialog', { name: 'Invoice' })).toBeInTheDocument();
    auth.user.role = 'SUPERADMIN';
    view.rerender(<SaAllOrdersPanel onNewOrder={vi.fn()} />);
    expect(screen.queryByRole('dialog', { name: 'Invoice' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Invoice' })).not.toBeInTheDocument();
    expect(api.post).not.toHaveBeenCalled();
    expect(api.patch).not.toHaveBeenCalled();
  });
  it('separately gates school creation, structure changes and Drive provisioning', async () => {
    auth.user.permissions = ['school:read'];
    const view = render(<SaSchoolsPanel />);
    await screen.findByRole('row', { name: /School Seven/ });
    expect(screen.queryAllByRole('button', { name: /Onboard school|Edit structure|Retry Drive/ })).toHaveLength(0);
    auth.user.permissions = ['school:read', 'school:create'];
    view.rerender(<SaSchoolsPanel />);
    expect(screen.getByRole('button', { name: 'Onboard school' })).toBeInTheDocument();
    expect(screen.queryAllByRole('button', { name: /Edit structure|Retry Drive/ })).toHaveLength(0);
    auth.user.permissions = ['school:read', 'school:update'];
    view.rerender(<SaSchoolsPanel />);
    expect(screen.getByRole('button', { name: 'Edit structure' })).toBeInTheDocument();
    expect(screen.queryAllByRole('button', { name: /Onboard school|Retry Drive/ })).toHaveLength(0);
    fireEvent.click(screen.getByRole('button', { name: 'Edit structure' }));
    auth.user.permissions = ['school:read', 'student:photo-import'];
    view.rerender(<SaSchoolsPanel />);
    expect(screen.queryByRole('dialog', { name: 'Edit structure' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Retry Drive' })).toBeInTheDocument();
    expect(api.post).not.toHaveBeenCalled();
    expect(api.patch).not.toHaveBeenCalled();
    expect(api.put).not.toHaveBeenCalled();
  });
  it.each(['SUPERADMIN', 'OPERATOR_SUPERADMIN'])('does not offer procurement mutations to %s based only on the platform flag', async role => {
    auth.user = { role, permissions: role === 'SUPERADMIN' ? [...grants] : ['firefighting:read'] };
    render(<FirefightingOrdersPanel isSuperAdmin onRefresh={vi.fn()} />);
    await screen.findByRole('row', { name: /FF-1/ });
    expect(screen.queryAllByRole('button', { name: /Move to Fulfilment|Mark as Delivered|Mark Vendor Paid/ })).toHaveLength(0);
    expect(api.post).not.toHaveBeenCalled();
    expect(api.patch).not.toHaveBeenCalled();
    expect(markFirefightingVendorPaid).not.toHaveBeenCalled();
  });
  it.each(['firefighting:fulfill', 'firefighting:update'])('uses %s for its corresponding procurement actions', async permission => {
    auth.user.permissions = ['firefighting:read', permission];
    render(<FirefightingOrdersPanel isSuperAdmin onRefresh={vi.fn()} />);
    await screen.findByRole('row', { name: /FF-1/ });
    if (permission === 'firefighting:fulfill') {
      fireEvent.click(screen.getByRole('button', { name: 'Move to Fulfilment' }));
      await waitFor(() => expect(api.post).toHaveBeenCalledWith('/ff/requests/FF-1/approve-custoking', {}));
      expect(screen.queryByRole('button', { name: 'Mark Vendor Paid' })).not.toBeInTheDocument();
    } else {
      expect(screen.queryByRole('button', { name: 'Move to Fulfilment' })).not.toBeInTheDocument();
      // The payment note is asked for in a dialog, not window.prompt, and is sent trimmed.
      fireEvent.click(screen.getByRole('button', { name: 'Mark Vendor Paid' }));
      const dialog = await screen.findByRole('dialog', { name: 'Record vendor payment' });
      fireEvent.change(within(dialog).getByLabelText('Payment note or paid by (optional)'), { target: { value: '  Paid by NEFT  ' } });
      fireEvent.click(within(dialog).getByRole('button', { name: 'Record payment' }));
      await waitFor(() => expect(markFirefightingVendorPaid).toHaveBeenCalledWith('FF-3', { notes: 'Paid by NEFT' }));
      await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Record vendor payment' })).not.toBeInTheDocument());
    }
    fireEvent.click(screen.getByRole('button', { name: 'Mark as Delivered' }));
    await waitFor(() => expect(api.patch).toHaveBeenCalledWith('/ff/requests/FF-2/fulfill'));
  });
  it('keeps approval and rejection controls out of an order reader view', async () => {
    auth.user.permissions = ['order:read'];
    const onApprove = vi.fn(); const onReject = vi.fn();
    render(<SaOrderApprovalsPanel orders={[{ ...order, status: 'AWAITING_APPROVAL' }]} loading={false} notice={null} savingId=""
      rejectModalOrderId="CK-7" rejectReason="Change quantity" onRefresh={vi.fn()} onApprove={onApprove} onOpenRejectModal={vi.fn()}
      onCloseRejectModal={vi.fn()} onSetRejectReason={vi.fn()} onReject={onReject} />);
    await screen.findByRole('row', { name: /CK-7/ });
    expect(screen.queryAllByRole('button', { name: /Approve|Return|Reject|Confirm rejection/i })).toHaveLength(0);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(onApprove).not.toHaveBeenCalled(); expect(onReject).not.toHaveBeenCalled();
  });
});
