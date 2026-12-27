import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import api from '../../../services/api';
import type { OrderQuotation, OrderQuotationCapabilities, OrderQuotationPrefill, OrderQuotationRecord } from '../../../generated/catalogClient';
import { parseOrderQuotation, QUOTATION_CATEGORIES } from './api';
import { QuotationPanel } from './QuotationPanel';

vi.mock('../../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), patch: vi.fn() } }));
beforeEach(() => { vi.clearAllMocks(); });
afterEach(cleanup);

const NOTHING: OrderQuotationCapabilities = { edit: false, send: false, accept: false, acceptOnBehalf: false, reopen: false, download: false,
  issueInvoice: false, downloadInvoice: false, markPaid: false };
const ZERO = { subtotalPaise: 0, discountValuePaise: 0, taxablePaise: 0, cgstPaise: 0, sgstPaise: 0, igstPaise: 0, gstTotalPaise: 0, shippingPaise: 0, grandTotalPaise: 0 };
// Shared vector 1 (contracts/fixtures/quotation-math-vectors.json): 100 x Rs 25.50, 10 %, CGST + SGST 18 %, Rs 500 shipping.
const VECTOR_1 = { subtotalPaise: 255000, discountValuePaise: 25500, taxablePaise: 229500, cgstPaise: 20655, sgstPaise: 20655, igstPaise: 0, gstTotalPaise: 41310, shippingPaise: 50000, grandTotalPaise: 320810 };
const BUYER = { name: 'Delhi Public School', code: 'DPS_GUR', billingAddress: 'Gurugram, Haryana', gstin: '' };

const prefill: OrderQuotationPrefill = { buyer: BUYER, lines: [{ lineNo: 1, description: 'A5 fliers, 4 colour', quantity: 100, ratePaise: 0, amountPaise: 0 }],
  discountBasisPoints: 0, discountPaise: 0, shippingPaise: 0, gstMode: 'NONE', gstRate: 0, notes: '', totals: ZERO };

function record(overrides: Partial<OrderQuotationRecord> = {}): OrderQuotationRecord {
  return { status: 'DRAFT', version: 3, buyer: BUYER, lines: [{ lineNo: 1, description: 'A5 fliers, 4 colour', quantity: 100, ratePaise: 2550, amountPaise: 255000 }],
    discountBasisPoints: 1000, discountPaise: 0, shippingPaise: 50000, gstMode: 'CGST_SGST', gstRate: 18, notes: '', totals: VECTOR_1,
    sentAt: null, sentBy: null, acceptedAt: null, acceptedBy: null, acceptedVia: null, acceptNote: null, updatedAt: '2026-12-26T05:00:00Z', ...overrides };
}

function view(overrides: Partial<OrderQuotation> = {}, capabilities: Partial<OrderQuotationCapabilities> = {}): OrderQuotation {
  return { orderId: 'CK-1015', orderNumber: 'FE-DPS_GUR-2611130042', categoryCode: 'FLIERS', applicable: true, quotation: null, prefill: null, invoice: null,
    ...overrides, capabilities: { ...NOTHING, ...capabilities } };
}

function serve(...responses: OrderQuotation[]) {
  const queue = [...responses];
  vi.mocked(api.get).mockImplementation(async () => ({ data: queue.length > 1 ? queue.shift() : queue[0] }));
}

const panel = (onChanged = vi.fn()) => render(<QuotationPanel orderId="CK-1015" categoryCode="FLIERS" onChanged={onChanged} />);
const row = (label: string) => screen.getByText(label, { selector: 'dt' }).closest('div') as HTMLElement;
const change = (label: string, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });

it('exports the quotation categories of the plan', () => {
  expect([...QUOTATION_CATEGORIES]).toEqual(['NOTEBOOKS', 'FLIERS', 'FLEX', 'BILLBOOKS', 'BILL_BOOKS', 'STANDEES', 'CERTIFICATES']);
});

it('staffEditsAndSavesPaise', async () => {
  serve(view({ prefill }, { edit: true }));
  vi.mocked(api.put).mockResolvedValue({ data: view({ quotation: record({ version: 0 }) }, { edit: true, send: true, acceptOnBehalf: true, download: true }) });
  const onChanged = vi.fn();
  panel(onChanged);
  expect(await screen.findByText(/These lines were filled in from the order/)).toBeInTheDocument();
  expect(api.get).toHaveBeenCalledWith('/supply/orders/CK-1015/quotation');
  expect(screen.getByLabelText('Buyer name')).toHaveValue('Delhi Public School');
  expect(screen.getByLabelText('Description for line 1')).toHaveValue('A5 fliers, 4 colour');
  expect(screen.getByLabelText('Quantity for line 1')).toHaveValue('100');
  // The prefill's unpriced line is left blank, never shown as a price of zero.
  expect(screen.getByLabelText('Rate for line 1')).toHaveValue('');
  expect(screen.getByRole('button', { name: 'Save draft' })).toBeDisabled();
  expect(screen.getByLabelText('GST rate')).toBeDisabled();

  change('Rate for line 1', '25.50');
  change('Discount (%)', '10');
  change('GST treatment', 'CGST_SGST');
  expect(screen.getByLabelText('GST rate')).toBeEnabled();
  change('GST rate', '18');
  change('Shipping & handling (₹)', '500');

  expect(row('Subtotal')).toHaveTextContent('₹2,550.00');
  expect(row('Discount')).toHaveTextContent('-₹255.00');
  expect(row('Taxable value')).toHaveTextContent('₹2,295.00');
  expect(row('CGST @ 9%')).toHaveTextContent('₹206.55');
  expect(row('SGST @ 9%')).toHaveTextContent('₹206.55');
  expect(row('Shipping & handling')).toHaveTextContent('₹500.00');
  expect(row('Grand total')).toHaveTextContent('₹3,208.10');

  fireEvent.click(screen.getByRole('button', { name: 'Save draft' }));
  await waitFor(() => expect(api.put).toHaveBeenCalledWith('/supply/orders/CK-1015/quotation', {
    version: null, buyerName: 'Delhi Public School', buyerCode: 'DPS_GUR', billingAddress: 'Gurugram, Haryana', buyerGstin: '',
    lines: [{ description: 'A5 fliers, 4 colour', quantity: 100, ratePaise: 2550 }],
    discountBasisPoints: 1000, discountPaise: 0, shippingPaise: 50000, gstMode: 'CGST_SGST', gstRate: 18, notes: '',
  }));
  expect(await screen.findByText('Draft saved.')).toBeInTheDocument();
  expect(screen.getByText('Draft', { selector: '.ck-status' })).toBeInTheDocument();
  expect(screen.queryByText(/These lines were filled in from the order/)).not.toBeInTheDocument();
  expect(screen.getByLabelText('Rate for line 1')).toHaveValue('25.50');
  expect(screen.getByRole('button', { name: 'Mark sent to school' })).toBeEnabled();
  expect(onChanged).toHaveBeenCalledTimes(1);
});

it('rejectsInvalidRupeeInput', async () => {
  serve(view({ quotation: record() }, { edit: true }));
  panel();
  const rate = await screen.findByLabelText('Rate for line 1');
  expect(screen.getByRole('button', { name: 'Save draft' })).toBeEnabled();
  for (const typed of ['12.345', '1,200', '-5', 'abc']) {
    change('Rate for line 1', typed);
    expect(screen.getByText('Enter rupees, such as 25 or 25.50.')).toBeInTheDocument();
    expect(rate).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByRole('button', { name: 'Save draft' })).toBeDisabled();
  }
  expect(row('Grand total')).toHaveTextContent('—');
  change('Discount (%)', '100.5');
  expect(screen.getByText('Enter a percentage from 0 to 100, with at most two decimals.')).toBeInTheDocument();
  change('Discount (%)', '12.5');
  change('Quantity for line 1', '2.5');
  expect(screen.getByText('Enter a whole number from 1 to 10,00,000.')).toBeInTheDocument();
  change('Quantity for line 1', '100');
  change('Rate for line 1', '12.34');
  expect(screen.queryByText('Enter rupees, such as 25 or 25.50.')).not.toBeInTheDocument();
  expect(rate).not.toHaveAttribute('aria-invalid', 'true');
  expect(screen.getByRole('button', { name: 'Save draft' })).toBeEnabled();
  change('GSTIN', '22aaaaa0000a1z');
  expect(screen.getByLabelText('GSTIN')).toHaveValue('22AAAAA0000A1Z');
  expect(screen.getByText('Enter a valid 15-character GSTIN, or leave it blank.')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Save draft' })).toBeDisabled();
  change('GSTIN', '22aaaaa0000a1z5');
  expect(screen.getByRole('button', { name: 'Save draft' })).toBeEnabled();
  expect(api.put).not.toHaveBeenCalled();
});

it('addAndRemoveLines', async () => {
  serve(view({ quotation: record() }, { edit: true }));
  vi.mocked(api.put).mockResolvedValue({ data: view({ quotation: record({ version: 4, lines: [{ lineNo: 1, description: 'Envelopes', quantity: 50, ratePaise: 200, amountPaise: 10000 }] }) }, { edit: true }) });
  panel();
  expect(await screen.findByRole('button', { name: 'Remove line 1' })).toBeDisabled();
  fireEvent.click(screen.getByRole('button', { name: 'Add line' }));
  expect(screen.getByRole('button', { name: 'Remove line 1' })).toBeEnabled();
  expect(screen.getByLabelText('Description for line 2')).toHaveValue('');
  // A new line is not complete yet, so the draft cannot be saved with it.
  expect(screen.getByRole('button', { name: 'Save draft' })).toBeDisabled();
  change('Description for line 2', 'Envelopes');
  change('Quantity for line 2', '50');
  change('Rate for line 2', '2');
  expect(screen.getByRole('button', { name: 'Save draft' })).toBeEnabled();
  fireEvent.click(screen.getByRole('button', { name: 'Remove line 1' }));
  expect(screen.queryByLabelText('Description for line 2')).not.toBeInTheDocument();
  expect(screen.getByLabelText('Description for line 1')).toHaveValue('Envelopes');
  fireEvent.click(screen.getByRole('button', { name: 'Save draft' }));
  await waitFor(() => expect(api.put).toHaveBeenCalledWith('/supply/orders/CK-1015/quotation', expect.objectContaining({
    version: 3, lines: [{ description: 'Envelopes', quantity: 50, ratePaise: 200 }],
  })));
  cleanup();

  const full = Array.from({ length: 200 }, (_, index) => ({ lineNo: index + 1, description: `Line ${index + 1}`, quantity: 1, ratePaise: 100, amountPaise: 100 }));
  serve(view({ quotation: record({ lines: full }) }, { edit: true }));
  panel();
  expect(await screen.findByRole('button', { name: 'Add line' })).toBeDisabled();
  expect(screen.getByText('A quotation holds at most 200 lines.')).toBeInTheDocument();
});

it('schoolAdminSeesAcceptWhenSent', async () => {
  const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined);
  URL.createObjectURL = vi.fn(() => 'blob:quotation');
  URL.revokeObjectURL = vi.fn();
  const sent = view({ quotation: record({ status: 'SENT', sentAt: '2026-12-26T05:30:00Z' }) }, { accept: true, download: true });
  vi.mocked(api.get).mockImplementation(async (url) => ({ data: String(url).endsWith('/download') ? new Blob(['%PDF']) : sent }));
  vi.mocked(api.post).mockResolvedValue({ data: view({ quotation: record({ status: 'ACCEPTED', version: 4, acceptedAt: '2026-12-26T06:00:00Z', acceptedVia: 'SCHOOL' }) }, { download: true }) });
  const onChanged = vi.fn();
  panel(onChanged);
  expect(await screen.findByText('Sent to school', { selector: '.ck-status' })).toBeInTheDocument();
  expect(screen.queryByRole('textbox')).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Save draft' })).not.toBeInTheDocument();
  expect(screen.getByRole('cell', { name: 'A5 fliers, 4 colour' })).toBeInTheDocument();
  expect(screen.getByRole('cell', { name: '₹25.50' })).toBeInTheDocument();
  expect(row('Grand total')).toHaveTextContent('₹3,208.10');
  expect(screen.getByText('Delhi Public School')).toBeInTheDocument();

  fireEvent.click(screen.getByRole('button', { name: 'Download PDF' }));
  await waitFor(() => expect(api.get).toHaveBeenCalledWith('/supply/orders/CK-1015/quotation/download', { responseType: 'blob' }));
  await waitFor(() => expect(click).toHaveBeenCalled());

  fireEvent.click(screen.getByRole('button', { name: 'Accept quotation' }));
  const dialog = screen.getByRole('dialog', { name: 'Accept quotation' });
  expect(dialog).toHaveTextContent('₹3,208.10');
  fireEvent.click(within(dialog).getByRole('button', { name: 'Accept quotation' }));
  await waitFor(() => expect(api.post).toHaveBeenCalledWith('/supply/orders/CK-1015/quotation/accept', { version: 3 }));
  // The accepted alert is the confirmation; no second success notice repeats it.
  expect(await screen.findByText(/Accepted by the school on 26 December 2026/)).toHaveTextContent('The quotation is locked.');
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  expect(screen.getByText('Accepted', { selector: '.ck-status' })).toBeInTheDocument();
  expect(screen.queryByText('Quotation accepted.')).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Accept quotation' })).not.toBeInTheDocument();
  expect(onChanged).toHaveBeenCalledTimes(1);
  click.mockRestore();
});

it('accountantSeesNoAccept', async () => {
  serve(view({ quotation: record({ status: 'SENT', sentAt: '2026-12-26T05:30:00Z' }) }, { download: true }));
  panel();
  expect(await screen.findByRole('button', { name: 'Download PDF' })).toBeEnabled();
  expect(screen.getByRole('cell', { name: 'A5 fliers, 4 colour' })).toBeInTheDocument();
  for (const name of ['Accept quotation', "Mark accepted on school's behalf", 'Save draft', 'Mark sent to school', 'Reopen for editing']) {
    expect(screen.queryByRole('button', { name })).not.toBeInTheDocument();
  }
  expect(screen.queryByRole('textbox')).not.toBeInTheDocument();
});

it('tells a school user when no quotation has been sent yet', async () => {
  serve(view());
  panel();
  expect(await screen.findByText('Custoking has not sent a quotation for this order yet.')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Download PDF' })).not.toBeInTheDocument();
});

it('lockedAfterAcceptanceShowsReopen', async () => {
  serve(view({ quotation: record({ status: 'ACCEPTED', acceptedAt: '2026-12-26T06:00:00Z', acceptedVia: 'ON_BEHALF', acceptNote: 'Confirmed by phone with the principal' }) },
    { reopen: true, download: true }));
  vi.mocked(api.post).mockResolvedValue({ data: view({ quotation: record({ version: 4 }) }, { edit: true, send: true, acceptOnBehalf: true, download: true }) });
  panel();
  expect(await screen.findByText(/Accepted on the school's behalf on 26 December 2026/)).toHaveTextContent(/locked/);
  expect(screen.getByText(/Confirmed by phone with the principal/)).toBeInTheDocument();
  expect(screen.queryByRole('textbox')).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Save draft' })).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'Reopen for editing' }));
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Reopen for editing' }));
  await waitFor(() => expect(api.post).toHaveBeenCalledWith('/supply/orders/CK-1015/quotation/reopen', { version: 3 }));
  expect(await screen.findByText('Reopened for editing.')).toBeInTheDocument();
  expect(screen.getByLabelText('Rate for line 1')).toHaveValue('25.50');
  expect(screen.queryByRole('button', { name: 'Reopen for editing' })).not.toBeInTheDocument();

  cleanup();
  serve(view({ quotation: record({ status: 'INVOICED' }) }, { download: true }));
  panel();
  expect(await screen.findByText('This quotation has been invoiced, so it can no longer change.')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Reopen for editing' })).not.toBeInTheDocument();
});

it('staff marks a saved draft sent, then accepted on the school\'s behalf with a note', async () => {
  serve(view({ quotation: record() }, { edit: true, send: true, acceptOnBehalf: true, download: true }));
  vi.mocked(api.post).mockImplementation(async (url) => ({ data: String(url).endsWith('/send')
    ? view({ quotation: record({ status: 'SENT', version: 4, sentAt: '2026-12-26T05:30:00Z' }) }, { edit: true, send: true, acceptOnBehalf: true, reopen: true, download: true })
    : view({ quotation: record({ status: 'ACCEPTED', version: 5, acceptedAt: '2026-12-26T06:00:00Z', acceptedVia: 'ON_BEHALF', acceptNote: 'By phone' }) }, { reopen: true, download: true }) }));
  panel();
  expect(await screen.findByRole('button', { name: 'Mark sent to school' })).toBeEnabled();
  // Unsaved changes must be saved first: the server sends and accepts only what it has stored.
  change('Notes', 'Delivery in two lots');
  expect(screen.getByRole('button', { name: 'Mark sent to school' })).toBeDisabled();
  expect(screen.getByRole('button', { name: "Mark accepted on school's behalf" })).toBeDisabled();
  expect(screen.getByText('Save your changes before sending or accepting.')).toBeInTheDocument();
  change('Notes', '');
  fireEvent.click(screen.getByRole('button', { name: 'Mark sent to school' }));
  await waitFor(() => expect(api.post).toHaveBeenCalledWith('/supply/orders/CK-1015/quotation/send', { version: 3 }));
  expect(await screen.findByText('Marked as sent to the school.')).toBeInTheDocument();
  expect(screen.getByText('Sent to school', { selector: '.ck-status' })).toBeInTheDocument();

  fireEvent.click(screen.getByRole('button', { name: "Mark accepted on school's behalf" }));
  const dialog = screen.getByRole('dialog', { name: "Mark accepted on the school's behalf" });
  fireEvent.change(within(dialog).getByLabelText('Note (optional)'), { target: { value: '  By phone ' } });
  fireEvent.click(within(dialog).getByRole('button', { name: 'Mark accepted' }));
  await waitFor(() => expect(api.post).toHaveBeenCalledWith('/supply/orders/CK-1015/quotation/accept', { version: 4, note: 'By phone' }));
  expect(await screen.findByText(/Accepted on the school's behalf on 26 December 2026/)).toBeInTheDocument();
  expect(screen.getByText('Note: By phone')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Reopen for editing' })).toBeInTheDocument();
});

it('staleSaveShowsReloadMessage', async () => {
  serve(view({ quotation: record() }, { edit: true }), view({ quotation: record({ version: 4, lines: [{ lineNo: 1, description: 'Changed elsewhere', quantity: 100, ratePaise: 2550, amountPaise: 255000 }] }) }, { edit: true }));
  vi.mocked(api.put).mockRejectedValue({ response: { status: 409, data: { message: 'This quotation changed; reload and try again', code: 'QUOTATION_VERSION_CONFLICT' } } });
  panel();
  await screen.findByLabelText('Description for line 1');
  change('Description for line 1', 'My edit');
  fireEvent.click(screen.getByRole('button', { name: 'Save draft' }));
  await waitFor(() => expect(api.put).toHaveBeenCalledWith('/supply/orders/CK-1015/quotation', expect.objectContaining({ version: 3 })));
  const alert = await screen.findByRole('alert');
  expect(alert).toHaveTextContent('Someone else changed this quotation. Reload to see the latest version.');
  // Nothing is overwritten: the typed edit stays until the user reloads.
  expect(screen.getByLabelText('Description for line 1')).toHaveValue('My edit');
  fireEvent.click(within(alert).getByRole('button', { name: 'Reload' }));
  await waitFor(() => expect(screen.getByLabelText('Description for line 1')).toHaveValue('Changed elsewhere'));
  expect(api.get).toHaveBeenCalledTimes(2);
  expect(screen.queryByText(/Someone else changed this quotation/)).not.toBeInTheDocument();
});

it('shows the server\'s field message for a refused save, and a read failure with Retry', async () => {
  serve(view({ quotation: record() }, { edit: true }));
  vi.mocked(api.put).mockRejectedValue({ response: { status: 400, data: { message: 'buyerGstin is not a valid GSTIN' } } });
  panel();
  fireEvent.click(await screen.findByRole('button', { name: 'Save draft' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('buyerGstin is not a valid GSTIN');
  cleanup();

  vi.mocked(api.get).mockRejectedValueOnce({ response: { status: 403, data: { message: 'Forbidden' } } }).mockResolvedValue({ data: view({ quotation: record({ status: 'SENT' }) }, { download: true }) });
  panel();
  const failure = await screen.findByRole('alert');
  expect(failure).toHaveTextContent('Forbidden');
  fireEvent.click(within(failure).getByRole('button', { name: 'Retry' }));
  expect(await screen.findByRole('button', { name: 'Download PDF' })).toBeInTheDocument();
});

it('explains an order lock its host passes, beside the read-only quotation', async () => {
  serve(view({ quotation: record({ status: 'SENT', sentAt: '2026-12-26T05:30:00Z' }) }, { download: true }));
  render(<QuotationPanel orderId="CK-1015" categoryCode="FLIERS" orderLockedReason="This order is cancelled, so its quotation can no longer change." />);
  expect(await screen.findByText('This order is cancelled, so its quotation can no longer change.')).toBeInTheDocument();
  expect(screen.getByRole('cell', { name: 'A5 fliers, 4 colour' })).toBeInTheDocument();
  expect(screen.queryByRole('textbox')).not.toBeInTheDocument();
});

it('renders nothing and asks for nothing for a category priced by the old quote', () => {
  const { container } = render(<QuotationPanel orderId="CK-1" categoryCode="TROPHIES" />);
  expect(container).toBeEmptyDOMElement();
  expect(api.get).not.toHaveBeenCalled();
});

it('taxedModeNeedsAChosenRate', async () => {
  serve(view({ prefill }, { edit: true }));
  vi.mocked(api.put).mockResolvedValue({ data: view({ quotation: record() }, { edit: true }) });
  panel();
  await screen.findByLabelText('Rate for line 1');
  change('Rate for line 1', '25.50');
  expect(screen.getByRole('button', { name: 'Save draft' })).toBeEnabled();

  // Moving off No GST leaves the rate unchosen rather than quietly at 0 %, and nothing can be saved until one is picked.
  change('GST treatment', 'CGST_SGST');
  const rate = screen.getByLabelText('GST rate');
  expect(rate).toHaveValue('');
  expect(within(rate).getByRole('option', { name: 'Choose a rate' })).toBeInTheDocument();
  expect(screen.getByText('Choose a GST rate.')).toBeInTheDocument();
  expect(screen.getByText('Choose a GST rate to save.')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Save draft' })).toBeDisabled();
  change('GST treatment', 'IGST');
  expect(screen.getByLabelText('GST rate')).toHaveValue('');
  expect(screen.getByRole('button', { name: 'Save draft' })).toBeDisabled();

  // 0 % stays available as a deliberate choice.
  change('GST rate', '0');
  expect(screen.queryByText('Choose a GST rate.')).not.toBeInTheDocument();
  expect(screen.queryByRole('option', { name: 'Choose a rate' })).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'Save draft' }));
  await waitFor(() => expect(api.put).toHaveBeenCalledWith('/supply/orders/CK-1015/quotation', expect.objectContaining({ gstMode: 'IGST', gstRate: 0 })));
});

it('restoresLastTaxedRate', async () => {
  serve(view({ quotation: record({ gstMode: 'CGST_SGST', gstRate: 18 }) }, { edit: true }));
  panel();
  await screen.findByLabelText('GST rate');
  expect(screen.getByLabelText('GST rate')).toHaveValue('18');
  change('GST treatment', 'NONE');
  expect(screen.getByLabelText('GST rate')).toBeDisabled();
  change('GST treatment', 'IGST');
  expect(screen.getByLabelText('GST rate')).toHaveValue('18');
  change('GST rate', '12');
  change('GST treatment', 'CGST_SGST');
  expect(screen.getByLabelText('GST rate')).toHaveValue('12');
  change('GST treatment', 'NONE');
  change('GST treatment', 'IGST');
  expect(screen.getByLabelText('GST rate')).toHaveValue('12');
});

it('reopenAcceptedAsksFirst', async () => {
  serve(view({ quotation: record({ status: 'ACCEPTED', acceptedAt: '2026-12-26T06:00:00Z', acceptedVia: 'SCHOOL' }) }, { reopen: true }));
  vi.mocked(api.post).mockResolvedValue({ data: view({ quotation: record({ version: 4 }) }, { edit: true }) });
  panel();
  fireEvent.click(await screen.findByRole('button', { name: 'Reopen for editing' }));
  const dialog = screen.getByRole('dialog');
  expect(dialog).toHaveTextContent(/clears the school's acceptance/);
  expect(dialog).toHaveTextContent(/awaiting pricing until the quotation is accepted again/);
  expect(api.post).not.toHaveBeenCalled();
  fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  expect(api.post).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: 'Reopen for editing' }));
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Reopen for editing' }));
  await waitFor(() => expect(api.post).toHaveBeenCalledWith('/supply/orders/CK-1015/quotation/reopen', { version: 3 }));
  expect(await screen.findByText('Reopened for editing.')).toBeInTheDocument();
});

it('shows the Reload prompt only for a stale version, and the server\'s reason for any other conflict', async () => {
  serve(view({ quotation: record() }, { edit: true }));
  vi.mocked(api.put).mockRejectedValueOnce({ response: { status: 409, data: { message: 'The quotation cannot change while the order is CANCELLED' } } });
  panel();
  fireEvent.click(await screen.findByRole('button', { name: 'Save draft' }));
  const other = await screen.findByRole('alert');
  expect(other).toHaveTextContent('The quotation cannot change while the order is CANCELLED');
  expect(within(other).queryByRole('button', { name: 'Reload' })).not.toBeInTheDocument();

  vi.mocked(api.put).mockRejectedValueOnce({ response: { status: 409, data: { message: 'This quotation changed; reload and try again', code: 'QUOTATION_VERSION_CONFLICT' } } });
  fireEvent.click(screen.getByRole('button', { name: 'Save draft' }));
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('Someone else changed this quotation. Reload to see the latest version.'));
  expect(within(screen.getByRole('alert')).getByRole('button', { name: 'Reload' })).toBeInTheDocument();

  // A 409 that arrives with no reason at all keeps the reload prompt.
  vi.mocked(api.put).mockRejectedValueOnce({ response: { status: 409, data: {} } });
  fireEvent.click(screen.getByRole('button', { name: 'Save draft' }));
  await waitFor(() => expect(within(screen.getByRole('alert')).getByRole('button', { name: 'Reload' })).toBeInTheDocument());
});

const INVOICE = { id: 'inv-7', invoiceNumber: 'CK/2026-27/0007', issuedOn: '2026-12-26', dueOn: '2027-01-10', grandTotalPaise: 320810, paymentStatus: 'AWAITING_PAYMENT' as const };
const ACCEPTED = () => record({ status: 'ACCEPTED', acceptedAt: '2026-12-26T06:00:00Z', acceptedVia: 'SCHOOL' });
const deferred = <T,>() => {
  let resolve!: (value: T) => void; let reject!: (reason: unknown) => void;
  const promise = new Promise<T>((done, fail) => { resolve = done; reject = fail; });
  return { promise, resolve, reject };
};

it('generatesInvoiceAfterConfirm', async () => {
  serve(view({ quotation: ACCEPTED() }, { issueInvoice: true, reopen: true, download: true }));
  vi.mocked(api.post).mockResolvedValue({ data: view({ quotation: record({ status: 'INVOICED', version: 4, acceptedAt: '2026-12-26T06:00:00Z', acceptedVia: 'SCHOOL' }), invoice: INVOICE },
    { download: true, downloadInvoice: true, markPaid: true }) });
  const onChanged = vi.fn();
  panel(onChanged);
  fireEvent.click(await screen.findByRole('button', { name: 'Generate invoice' }));
  const dialog = screen.getByRole('dialog', { name: 'Generate invoice' });
  expect(dialog).toHaveTextContent('Generate the invoice? It gets the next number for this financial year, and the quotation can no longer be changed after this.');
  // No number is promised up front: another operator may take the next one first.
  expect(dialog).not.toHaveTextContent(/CK\/\d{4}-\d{2}\//);
  expect(api.post).not.toHaveBeenCalled();
  fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  expect(api.post).not.toHaveBeenCalled();

  fireEvent.click(screen.getByRole('button', { name: 'Generate invoice' }));
  fireEvent.click(within(screen.getByRole('dialog', { name: 'Generate invoice' })).getByRole('button', { name: 'Generate invoice' }));
  await waitFor(() => expect(api.post).toHaveBeenCalledWith('/supply/orders/CK-1015/quotation/invoice', { version: 3 }));
  expect(await screen.findByText('Invoice CK/2026-27/0007 generated.')).toBeInTheDocument();
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  expect(screen.getByText('Invoiced', { selector: '.ck-status' })).toBeInTheDocument();
  expect(row('Invoice number')).toHaveTextContent('CK/2026-27/0007');
  expect(row('Issued on')).toHaveTextContent('26 December 2026');
  expect(row('Due on')).toHaveTextContent('10 January 2027');
  expect(row('Invoice total')).toHaveTextContent('₹3,208.10');
  expect(screen.getByText('Awaiting payment', { selector: '.ck-status' })).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Download invoice' })).toBeEnabled();
  expect(screen.getByRole('button', { name: 'Mark paid' })).toBeEnabled();
  expect(screen.queryByRole('button', { name: 'Generate invoice' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Reopen for editing' })).not.toBeInTheDocument();
  expect(onChanged).toHaveBeenCalledTimes(1);
});

it('shows the server\'s reason when an invoice is refused, and Reload for a stale version', async () => {
  serve(view({ quotation: ACCEPTED() }, { issueInvoice: true }));
  vi.mocked(api.post).mockRejectedValueOnce({ response: { status: 409, data: { message: 'Set up the seller GSTIN before issuing an invoice' } } });
  panel();
  fireEvent.click(await screen.findByRole('button', { name: 'Generate invoice' }));
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Generate invoice' }));
  const refused = await screen.findByRole('alert');
  expect(refused).toHaveTextContent('Set up the seller GSTIN before issuing an invoice');
  expect(within(refused).queryByRole('button', { name: 'Reload' })).not.toBeInTheDocument();

  vi.mocked(api.post).mockRejectedValueOnce({ response: { status: 409, data: { message: 'This quotation changed; reload and try again', code: 'QUOTATION_VERSION_CONFLICT' } } });
  fireEvent.click(screen.getByRole('button', { name: 'Generate invoice' }));
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Generate invoice' }));
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('Someone else changed this quotation. Reload to see the latest version.'));
  expect(within(screen.getByRole('alert')).getByRole('button', { name: 'Reload' })).toBeInTheDocument();
});

it('schoolDownloadsInvoice', async () => {
  let saved = '';
  const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) { saved = this.download; });
  URL.createObjectURL = vi.fn(() => 'blob:invoice');
  URL.revokeObjectURL = vi.fn();
  const invoiced = view({ quotation: record({ status: 'INVOICED' }), invoice: { ...INVOICE, paymentStatus: 'PAID' } }, { download: true, downloadInvoice: true });
  vi.mocked(api.get).mockImplementation(async (url) => ({ data: String(url).endsWith('/invoice/download') ? new Blob(['%PDF']) : invoiced }));
  panel();
  expect(await screen.findByText('CK/2026-27/0007')).toBeInTheDocument();
  expect(row('Issued on')).toHaveTextContent('26 December 2026');
  expect(row('Due on')).toHaveTextContent('10 January 2027');
  expect(row('Invoice total')).toHaveTextContent('₹3,208.10');
  expect(screen.getByText('Paid', { selector: '.ck-status' })).toBeInTheDocument();
  for (const name of ['Generate invoice', 'Mark paid', 'Mark awaiting payment', 'Reopen for editing']) {
    expect(screen.queryByRole('button', { name })).not.toBeInTheDocument();
  }
  fireEvent.click(screen.getByRole('button', { name: 'Download invoice' }));
  await waitFor(() => expect(api.get).toHaveBeenCalledWith('/supply/orders/CK-1015/invoice/download', { responseType: 'blob' }));
  await waitFor(() => expect(click).toHaveBeenCalled());
  // The server's own name for the file: Invoice- and the number with anything unsafe replaced.
  expect(saved).toBe('Invoice-CK_2026-27_0007.pdf');
  click.mockRestore();
  cleanup();

  // Without the download capability the summary still shows, but offers no download.
  serve(view({ quotation: record({ status: 'INVOICED' }), invoice: INVOICE }, { download: true }));
  panel();
  expect(await screen.findByText('CK/2026-27/0007')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Download invoice' })).not.toBeInTheDocument();
});

it('markPaidToggles', async () => {
  serve(view({ quotation: record({ status: 'INVOICED' }), invoice: INVOICE }, { download: true, downloadInvoice: true, markPaid: true }));
  const paying = deferred<{ data: unknown }>();
  vi.mocked(api.put).mockReturnValueOnce(paying.promise as never);
  const onChanged = vi.fn();
  panel(onChanged);
  fireEvent.click(await screen.findByRole('button', { name: 'Mark paid' }));
  await waitFor(() => expect(api.put).toHaveBeenCalledWith('/supply/order-invoices/inv-7/payment-status', { paymentStatus: 'PAID' }));
  expect(screen.getByRole('button', { name: 'Mark paid' })).toBeDisabled();
  paying.resolve({ data: { ...INVOICE, paymentStatus: 'PAID', orderId: 'CK-1015', paidAt: '2026-12-27T05:00:00Z', paidBy: 9 } });
  expect(await screen.findByText('Paid', { selector: '.ck-status' })).toBeInTheDocument();
  expect(screen.getByText('Marked as paid.')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Mark paid' })).not.toBeInTheDocument();
  expect(onChanged).toHaveBeenCalledTimes(1);

  vi.mocked(api.put).mockResolvedValueOnce({ data: { ...INVOICE, orderId: 'CK-1015', paidAt: null, paidBy: null } });
  fireEvent.click(screen.getByRole('button', { name: 'Mark awaiting payment' }));
  await waitFor(() => expect(api.put).toHaveBeenLastCalledWith('/supply/order-invoices/inv-7/payment-status', { paymentStatus: 'AWAITING_PAYMENT' }));
  expect(await screen.findByText('Awaiting payment', { selector: '.ck-status' })).toBeInTheDocument();
  expect(screen.getByText('Marked as awaiting payment.')).toBeInTheDocument();

  vi.mocked(api.put).mockRejectedValueOnce({ response: { status: 409, data: { message: 'The invoice is already paid' } } });
  fireEvent.click(screen.getByRole('button', { name: 'Mark paid' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('The invoice is already paid');
  expect(within(screen.getByRole('alert')).queryByRole('button', { name: 'Reload' })).not.toBeInTheDocument();
  expect(screen.getByText('Awaiting payment', { selector: '.ck-status' })).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Mark paid' })).toBeEnabled();
});

it('nests the invoice heading under the panel heading at any level', async () => {
  serve(view({ quotation: record({ status: 'INVOICED' }), invoice: INVOICE }, { download: true, downloadInvoice: true }));
  render(<QuotationPanel orderId="CK-1015" categoryCode="FLIERS" headingLevel={5} />);
  expect(await screen.findByRole('heading', { level: 6, name: 'Invoice' })).toBeInTheDocument();
  expect(screen.getByRole('heading', { level: 5, name: 'Quotation' })).toBeInTheDocument();
  cleanup();
  panel();
  expect(await screen.findByRole('heading', { level: 3, name: 'Invoice' })).toBeInTheDocument();
  expect(screen.getByRole('heading', { level: 2, name: 'Quotation' })).toBeInTheDocument();
});

it('noReopenOnceInvoiced', async () => {
  // Even if a capability said otherwise, an invoiced quotation is frozen: no reopen, no second invoice, no editing.
  serve(view({ quotation: record({ status: 'INVOICED' }), invoice: INVOICE }, { reopen: true, issueInvoice: true, download: true, downloadInvoice: true }));
  panel();
  expect(await screen.findByText('This quotation has been invoiced, so it can no longer change.')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Reopen for editing' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Generate invoice' })).not.toBeInTheDocument();
  expect(screen.queryByRole('textbox')).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Download invoice' })).toBeEnabled();
});

it('parsesTheInvoiceSummaryStrictly', () => {
  const good = view({ quotation: record({ status: 'INVOICED' }), invoice: INVOICE }, { downloadInvoice: true });
  expect(parseOrderQuotation(good).invoice).toEqual(INVOICE);
  expect(parseOrderQuotation(view()).invoice).toBeNull();
  const bad: unknown[] = [
    { ...good, invoice: { ...INVOICE, grandTotalPaise: '320810' } },
    { ...good, invoice: { ...INVOICE, grandTotalPaise: 3208.1 } },
    { ...good, invoice: { ...INVOICE, paymentStatus: 'UNPAID' } },
    { ...good, invoice: { ...INVOICE, invoiceNumber: null } },
    { ...good, invoice: { ...INVOICE, id: 7 } },
    { ...good, invoice: { ...INVOICE, issuedOn: '26/12/2026' } },
    { ...good, invoice: { ...INVOICE, dueOn: null } },
    { ...good, invoice: 'none' },
    { ...good, capabilities: { ...good.capabilities, markPaid: null } },
    { ...good, capabilities: { ...good.capabilities, issueInvoice: 'yes' } },
  ];
  for (const value of bad) expect(() => parseOrderQuotation(value)).toThrow('The quotation could not be read. Please reload.');
});

/** A quotation as a school-core from before invoices sends it: no `invoice` and none of the three invoice capabilities. */
function beforeInvoices(current: OrderQuotation): Record<string, unknown> {
  const capabilities: Record<string, unknown> = { ...current.capabilities };
  for (const key of ['issueInvoice', 'downloadInvoice', 'markPaid']) delete capabilities[key];
  const older: Record<string, unknown> = { ...current, capabilities };
  delete older.invoice;
  return older;
}

it('readsAQuotationFromBeforeInvoices', async () => {
  // The frontend is released before school-core, so for a while it reads quotations from before invoices.
  const older = beforeInvoices(view({ quotation: ACCEPTED() }, { reopen: true, download: true }));
  expect(older).not.toHaveProperty('invoice');
  expect(older.capabilities).not.toHaveProperty('issueInvoice');
  const parsed = parseOrderQuotation(older);
  expect(parsed.invoice).toBeNull();
  expect(parsed.capabilities).toEqual({ ...NOTHING, reopen: true, download: true });
  expect(parsed.quotation?.status).toBe('ACCEPTED');

  // Absent is allowed; a malformed value, and a missing capability from before invoices, are still refused.
  const capabilities = older.capabilities as Record<string, unknown>;
  const bad: unknown[] = [
    { ...older, invoice: { ...INVOICE, paymentStatus: 'UNPAID' } },
    { ...older, capabilities: { ...capabilities, downloadInvoice: 'no' } },
    { ...older, capabilities: { ...capabilities, markPaid: null } },
    { ...older, capabilities: { ...capabilities, reopen: undefined } },
  ];
  for (const value of bad) expect(() => parseOrderQuotation(value)).toThrow('The quotation could not be read. Please reload.');

  // The panel shows it as an accepted quotation, not an invoiced one: Reopen is offered, Generate invoice is not.
  serve(older as unknown as OrderQuotation);
  panel();
  expect(await screen.findByText(/Accepted by the school on 26 December 2026/)).toHaveTextContent(/locked/);
  expect(screen.getByRole('button', { name: 'Reopen for editing' })).toBeEnabled();
  expect(screen.queryByRole('button', { name: 'Generate invoice' })).not.toBeInTheDocument();
  expect(screen.queryByText('This quotation has been invoiced, so it can no longer change.')).not.toBeInTheDocument();
});

it('records a Tie invoice share only after confirming the manual WhatsApp send', async () => {
  const quotation = record({ status: 'INVOICED' });
  serve(view({ orderDetailsBilling: true, quotation, invoice: INVOICE }, { downloadInvoice: true, markInvoiceSent: true }));
  vi.mocked(api.post).mockResolvedValue({ data: view({
    orderDetailsBilling: true, quotation, invoice: INVOICE, invoiceSentAt: '2026-12-27T10:00:00Z',
  }, { downloadInvoice: true }) });
  const onInvoiceSent = vi.fn();
  render(<QuotationPanel orderId="CK-1015" categoryCode="TIES" orderDetailsBilling onInvoiceSent={onInvoiceSent} />);
  fireEvent.click(await screen.findByRole('button', { name: 'Mark invoice PDF sent' }));
  const dialog = screen.getByRole('dialog', { name: 'Mark invoice PDF sent' });
  expect(api.post).not.toHaveBeenCalled();
  expect(onInvoiceSent).toHaveBeenLastCalledWith(false);
  fireEvent.click(within(dialog).getByRole('button', { name: 'Confirm PDF sent' }));
  await waitFor(() => expect(onInvoiceSent).toHaveBeenLastCalledWith(true));
  expect(api.post).toHaveBeenCalledOnce();
  expect(api.post).toHaveBeenCalledWith('/supply/orders/CK-1015/invoice/send', { invoiceId: INVOICE.id });
  expect(await screen.findByText(/Invoice PDF marked sent in WhatsApp/)).toBeInTheDocument();
});
