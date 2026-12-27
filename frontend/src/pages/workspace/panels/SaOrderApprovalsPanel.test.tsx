import { render, screen, cleanup, within, waitFor } from '@testing-library/react';
import { describe, it, expect, vi, afterEach } from 'vitest';
import { SaOrderApprovalsPanel } from './SaOrderApprovalsPanel';
import api from '../../../services/api';

vi.mock('../../../services/api');
vi.mock('../../../contexts/AuthContext', () => ({ useAuth: () => ({ user: { role: 'OPERATOR_SUPERADMIN', permissions: ['order:read', 'order:approve', 'order:reject'] } }) }));

const NOOP = {
  loading: false, notice: null, savingId: '',
  rejectModalOrderId: null, rejectReason: '',
  onRefresh: () => {}, onApprove: () => {}, onOpenRejectModal: () => {},
  onCloseRejectModal: () => {}, onSetRejectReason: () => {}, onReject: () => {},
};

/** The catalogue is the only source of a category's human label. */
function catalogue() {
  vi.mocked(api.get).mockResolvedValue({ data: [
    { code: 'NOTEBOOKS', label: 'Notebooks', emoji: '', description: '', orderType: 'Recurring',
      formEnabled: true, active: true, sortOrder: 1 },
  ] });
}

function rowFor(overrides: Record<string, unknown> = {}) {
  return {
    id: 'CK-1042', schoolName: 'Green Valley School', category: 'REPORT_CARDS',
    totalAmount: 14000000, status: 'PENDING_APPROVAL', pricingStatus: 'QUOTED',
    createdAt: '2026-09-21T10:00:00Z', placedAt: null, ...overrides,
  };
}

describe('SaOrderApprovalsPanel table', () => {
  afterEach(cleanup);

  it('reads the category as words, never as the stored constant', async () => {
    catalogue();
    render(<SaOrderApprovalsPanel orders={[rowFor()]} {...NOOP} />);
    const row = await screen.findByRole('row', { name: /CK-1042/ });
    expect(within(row).queryByText('REPORT_CARDS')).toBeNull();
    expect(within(row).getByText('Report cards')).toBeInTheDocument();
  });

  it('prefers the catalogue label over humanising the code', async () => {
    catalogue();
    render(<SaOrderApprovalsPanel orders={[rowFor({ category: 'NOTEBOOKS' })]} {...NOOP} />);
    await waitFor(() => expect(screen.getByText('Notebooks')).toBeInTheDocument());
  });

  it('dates an order by when it was created when it has not been placed yet', async () => {
    catalogue();
    render(<SaOrderApprovalsPanel orders={[rowFor()]} {...NOOP} />);
    const row = await screen.findByRole('row', { name: /CK-1042/ });
    // placedAt is null on an order still awaiting pricing, and createdAt always exists;
    // falling through to an em dash hid the age of every such order.
    expect(within(row).getByText('21 September 2026')).toBeInTheDocument();
  });

  it('does not print the category twice in one row', async () => {
    catalogue();
    render(<SaOrderApprovalsPanel orders={[rowFor({ category: 'NOTEBOOKS' })]} {...NOOP} />);
    const row = await screen.findByRole('row', { name: /CK-1042/ });
    expect(within(row).getAllByText('Notebooks')).toHaveLength(1);
  });

  it('shows the agreed total of a notebook order whose quotation was accepted', async () => {
    catalogue();
    render(<SaOrderApprovalsPanel orders={[rowFor({ category: 'NOTEBOOKS', trackerManaged: true, pricingStatus: 'QUOTED', totalAmount: 320810 })]} {...NOOP} />);
    const row = await screen.findByRole('row', { name: /CK-1042/ });
    expect(within(row).getByText('₹3,208.10')).toBeInTheDocument();
  });

  it('leaves the secondary line out rather than filling it with a dash', async () => {
    catalogue();
    render(<SaOrderApprovalsPanel orders={[rowFor({ estimatedDelivery: null })]} {...NOOP} />);
    const row = await screen.findByRole('row', { name: /CK-1042/ });
    expect(within(row).queryByText('—')).toBeNull();
  });
});

describe('returning an order is not dressed as approving one', () => {
  afterEach(cleanup);

  it('confirms the return in the danger variant, not the affirmative one', async () => {
    // Approve and Return are opposite outcomes; the modal that confirms a return wore the same
    // green as the button that approves, so the two read identically at a glance.
    catalogue();
    render(<SaOrderApprovalsPanel orders={[rowFor()]} {...NOOP} rejectModalOrderId="CK-1042" />);
    const dialog = await screen.findByRole('dialog');
    const confirm = within(dialog).getByRole('button', { name: /return to admin/i });
    expect(confirm.className).not.toMatch(/\bck-btn-g\b/);
    expect(confirm.className).toMatch(/\bck-btn-re\b/);
  });

  it('names the reason field, so it can be found and filled by its label', async () => {
    // The label was a bare <label> beside the textarea and named nothing.
    catalogue();
    render(<SaOrderApprovalsPanel orders={[rowFor()]} {...NOOP} rejectModalOrderId="CK-1042" />);
    const dialog = await screen.findByRole('dialog', { name: 'Return order for revision' });
    expect(within(dialog).getByRole('textbox', { name: 'Reason for returning (shown to school admin)' })).toBeInTheDocument();
  });
});

describe('order numbers in approvals (section 4.8)', () => {
  afterEach(cleanup);

  it('heads an order with its number and keeps the CK id beneath it', async () => {
    catalogue();
    render(<SaOrderApprovalsPanel orders={[rowFor({ orderNumber: 'RC-GVS_PUN-26-11-13-0007' })]} {...NOOP} />);
    const row = await screen.findByRole('row', { name: /RC-GVS_PUN-2611130007/ });
    expect(within(row).getByText('RC-GVS_PUN-2611130007')).toHaveClass('tb');
    expect(within(row).getByText('Ref CK-1042')).toBeInTheDocument();
  });

  it('names the order by its number when returning it', async () => {
    catalogue();
    render(<SaOrderApprovalsPanel orders={[rowFor({ orderNumber: 'RC-GVS_PUN-26-11-13-0007' })]} {...NOOP} rejectModalOrderId="CK-1042" />);
    const dialog = await screen.findByRole('dialog', { name: 'Return order for revision' });
    expect(within(dialog).getByText('RC-GVS_PUN-2611130007')).toBeInTheDocument();
  });
});
