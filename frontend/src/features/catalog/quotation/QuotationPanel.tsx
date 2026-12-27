import { useCallback, useEffect, useId, useMemo, useRef, useState } from 'react';
import { BadgeCheck, Banknote, Download, FileText, PencilLine, Plus, Save, Send, Undo2, X } from 'lucide-react';
import type { OrderInvoiceSummary, OrderQuotation, OrderQuotationRecord } from '../../../generated/catalogClient';
import { Modal } from '../../../components/Modal';
import { Alert } from '../../../shared/components/Alert';
import { Field } from '../../../pages/workspace/ui';
import { errorMessage } from '../api';
import { IntakeOrderEditor } from './IntakeOrderEditor';
import { invoiceFileName, isQuotationCategory, isVersionConflict, quotationApi, type PaymentStatus } from './api';
import { checkForm, emptyForm, formFrom, GST_RATES, lineField, MAX_LINES, newLine, snapshot, type LineForm, type QuotationForm } from './form';
import { formatRupees, type GstMode, type QuotationTotals } from './money';
import './quotation.css';

const STALE = 'Someone else changed this quotation. Reload to see the latest version.';
const GST_MODES: { value: GstMode; label: string }[] = [
  { value: 'NONE', label: 'No GST' }, { value: 'CGST_SGST', label: 'CGST + SGST (intra-state)' }, { value: 'IGST', label: 'IGST (inter-state)' },
];
const STATUS: Record<OrderQuotationRecord['status'], { label: string; tone: string }> = {
  DRAFT: { label: 'Draft', tone: 'sgr' }, SENT: { label: 'Sent to school', tone: 'sb2' }, ACCEPTED: { label: 'Accepted', tone: 'sg' }, INVOICED: { label: 'Invoiced', tone: 'sg' },
};
const PAYMENT: Record<PaymentStatus, { label: string; tone: string }> = {
  AWAITING_PAYMENT: { label: 'Awaiting payment', tone: 'sam' }, PAID: { label: 'Paid', tone: 'sg' },
};
const dayFormat = new Intl.DateTimeFormat('en-IN', { timeZone: 'Asia/Kolkata', day: 'numeric', month: 'long', year: 'numeric' });
// An invoice's dates are calendar dates (2026-12-26) already in India's calendar, so they are read and shown as UTC midnight.
const calendarFormat = new Intl.DateTimeFormat('en-IN', { timeZone: 'UTC', day: 'numeric', month: 'long', year: 'numeric' });
const count = new Intl.NumberFormat('en-IN');

/** An instant as its India date ("26 December 2026"), or null. */
function day(instant: string | null | undefined): string | null {
  if (!instant) return null;
  const date = new Date(instant);
  return Number.isFinite(date.getTime()) ? dayFormat.format(date) : null;
}
const on = (instant: string | null | undefined) => { const text = day(instant); return text ? ` on ${text}` : ''; };
/** A calendar date ("2026-12-26") as "26 December 2026"; the raw text if it is not one. */
function calendarDay(date: string): string {
  const parsed = /^\d{4}-\d{2}-\d{2}$/.test(date) ? new Date(`${date}T00:00:00Z`) : null;
  return parsed && Number.isFinite(parsed.getTime()) ? calendarFormat.format(parsed) : date;
}

interface Props {
  orderId: string;
  categoryCode: string;
  orderDetailsBilling?: boolean;
  onInvoiceSent?: (sent: boolean) => void;
  /** Called after every accepted write, so the host can reload what the quotation changes (the order's total and pricing). */
  onChanged?: () => void;
  /** Called with the quotation's status each time it is shown (null while none is saved), for the host's own labels. */
  onStatus?: (status: OrderQuotationRecord['status'] | null) => void;
  /**
   * Why the order no longer takes quotation changes, when it does not (the server refuses every write on a cancelled order;
   * `CatalogOrderQuotationService.writable`). Shown beside the read-only quotation, since capabilities alone cannot say why.
   */
  orderLockedReason?: string;
  /** The level of the panel's "Quotation" heading, so it sits under its host's own headings (2 on the order screen). */
  headingLevel?: 2 | 3 | 4 | 5;
}

/**
 * An order's quotation: staff edit, send, accept on the school's behalf and reopen it; the school reads a sent one and its
 * admin accepts it. What the caller may do comes from the server's `capabilities`; totals shown while editing are a preview
 * of the server's formula, and every write renders the quotation the server returns.
 */
export function QuotationPanel(props: Props) {
  return props.orderDetailsBilling || isQuotationCategory(props.categoryCode) ? <QuotationPanelBody {...props} /> : null;
}

function QuotationPanelBody({ orderId, onChanged, onStatus, onInvoiceSent, orderLockedReason, headingLevel = 2 }: Props) {
  const uid = useId();
  const Heading = `h${headingLevel}` as const;
  const Subheading = `h${headingLevel + 1}` as 'h3' | 'h4' | 'h5' | 'h6';
  const [view, setView] = useState<OrderQuotation | null>(null);
  const [loadError, setLoadError] = useState('');
  const [form, setForm] = useState<QuotationForm | null>(null);
  const [baseline, setBaseline] = useState('');
  const [touched, setTouched] = useState<ReadonlySet<string>>(new Set());
  const [busy, setBusy] = useState(false);
  const [downloading, setDownloading] = useState<'quotation' | 'invoice' | null>(null);
  const [failure, setFailure] = useState<{ stale: boolean; message: string } | null>(null);
  const [notice, setNotice] = useState('');
  const [dialog, setDialog] = useState<'school' | 'onBehalf' | 'reopen' | 'invoice' | 'invoiceSent' | 'quotationSent' | null>(null);
  const [note, setNote] = useState('');
  const [editingOrder, setEditingOrder] = useState(false);
  const [focusLine, setFocusLine] = useState<number | null>(null);
  const generation = useRef(0);
  const changed = useRef(onChanged);
  changed.current = onChanged;
  const reportStatus = useRef(onStatus);
  reportStatus.current = onStatus;
  const reportInvoiceSent = useRef(onInvoiceSent);
  reportInvoiceSent.current = onInvoiceSent;
  // The last rate chosen while a GST treatment was on, so going to No GST and back does not lose it.
  const lastTaxedRate = useRef<string | null>(null);

  const show = useCallback((next: OrderQuotation) => {
    const content = next.quotation ?? next.prefill;
    const nextForm = content ? formFrom(content, next.quotation === null) : emptyForm();
    setView(next); setForm(nextForm); setBaseline(snapshot(nextForm)); setTouched(new Set());
    lastTaxedRate.current = nextForm.gstMode !== 'NONE' ? nextForm.gstRate : null;
    reportStatus.current?.(next.quotation?.status ?? null);
    reportInvoiceSent.current?.(Boolean(next.invoiceSentAt));
  }, []);

  const load = useCallback(async () => {
    const request = ++generation.current;
    setLoadError(''); setFailure(null); setBusy(false);
    try {
      const next = await quotationApi.get(orderId);
      if (request === generation.current) show(next);
    } catch (e) {
      if (request === generation.current) setLoadError(errorMessage(e, 'The quotation could not be loaded. Please try again.'));
    }
  }, [orderId, show]);

  useEffect(() => {
    setView(null); setForm(null); setNotice(''); setDialog(null); setEditingOrder(false);
    void load();
    return () => { ++generation.current; };
  }, [load]);

  useEffect(() => {
    if (focusLine === null) return;
    document.getElementById(`${uid}-description-${focusLine}`)?.focus();
    setFocusLine(null);
  }, [focusLine, uid]);

  const checked = useMemo(() => (form ? checkForm(form) : null), [form]);

  const write = async (operation: () => Promise<OrderQuotation>, success: string | ((next: OrderQuotation) => string),
    fallback = 'The quotation could not be saved. Please try again.') => {
    const request = ++generation.current;
    setBusy(true); setFailure(null); setNotice('');
    try {
      const next = await operation();
      if (request !== generation.current) return;
      show(next); setNotice(typeof success === 'function' ? success(next) : success); changed.current?.();
    } catch (e) {
      if (request !== generation.current) return;
      setFailure(isVersionConflict(e) ? { stale: true, message: STALE } : { stale: false, message: errorMessage(e, fallback) });
    } finally {
      if (request === generation.current) setBusy(false);
    }
  };

  // The payment answer is the invoice's, not the quotation's, so only the summary's status changes.
  const setPayment = async (invoice: OrderInvoiceSummary, paymentStatus: PaymentStatus) => {
    const request = ++generation.current;
    setBusy(true); setFailure(null); setNotice('');
    try {
      const status = await quotationApi.setPaymentStatus(invoice.id, paymentStatus);
      if (request !== generation.current) return;
      setView((current) => (current?.invoice?.id === invoice.id ? { ...current, invoice: { ...current.invoice, paymentStatus: status } } : current));
      setNotice(status === 'PAID' ? 'Marked as paid.' : 'Marked as awaiting payment.'); changed.current?.();
    } catch (e) {
      if (request !== generation.current) return;
      setFailure({ stale: false, message: errorMessage(e, 'The payment status could not be changed. Please try again.') });
    } finally {
      if (request === generation.current) setBusy(false);
    }
  };

  const savePdf = async (kind: 'quotation' | 'invoice', fetch: () => Promise<Blob>, name: string) => {
    setDownloading(kind); setFailure(null);
    try {
      const data = await fetch();
      const url = URL.createObjectURL(new Blob([data], { type: 'application/pdf' }));
      const anchor = document.createElement('a');
      anchor.href = url;
      anchor.download = name;
      document.body.append(anchor); anchor.click(); anchor.remove();
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch {
      setFailure({ stale: false, message: kind === 'invoice' ? 'The invoice could not be downloaded. Please try again.' : 'The PDF could not be downloaded. Please try again.' });
    } finally {
      setDownloading(null);
    }
  };
  const download = () => {
    if (!view) return;
    void savePdf('quotation', () => quotationApi.download(orderId), `Quotation-${(view.orderNumber || orderId).replace(/[^A-Za-z0-9._-]/g, '_')}.pdf`);
  };
  const downloadInvoice = () => {
    if (!view?.invoice) return;
    void savePdf('invoice', () => quotationApi.downloadInvoice(orderId), invoiceFileName(view.invoice.invoiceNumber));
  };

  if (loadError) {
    return <section className="ck-quotation" aria-labelledby={`${uid}-heading`}>
      <div className="ck-quotation-head"><Heading id={`${uid}-heading`}>Quotation</Heading></div>
      <Alert tone="danger" action={<button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" onClick={() => void load()}>Retry</button>}>{loadError}</Alert>
    </section>;
  }
  if (!view || !form || !checked) {
    return <section className="ck-quotation" aria-labelledby={`${uid}-heading`}>
      <div className="ck-quotation-head"><Heading id={`${uid}-heading`}>Quotation</Heading></div>
      <p className="ck-product-muted" role="status">Loading quotation…</p>
    </section>;
  }

  const { capabilities } = view;
  const quotation = view.quotation;
  const editing = capabilities.edit;
  const dirty = snapshot(form) !== baseline;
  const version = quotation?.version ?? null;
  const grandTotal = quotation?.totals.grandTotalPaise ?? 0;
  const shownError = (key: string, value: string) => {
    const message = checked.errors.get(key);
    return message && (touched.has(key) || value.trim() !== '') ? message : undefined;
  };
  const touch = (key: string) => setTouched((current) => (current.has(key) ? current : new Set(current).add(key)));
  const update = (patch: Partial<QuotationForm>, key?: string) => {
    setForm((current) => current && { ...current, ...patch });
    if (key) touch(key);
    setNotice('');
  };
  const updateLine = (line: LineForm, field: 'description' | 'quantity' | 'rate', value: string) => {
    setForm((current) => current && { ...current, lines: current.lines.map((entry) => (entry.key === line.key ? { ...entry, [field]: value } : entry)) });
    touch(lineField(line, field));
    setNotice('');
  };
  const addLine = () => {
    const line = newLine();
    setForm((current) => current && { ...current, lines: [...current.lines, line] });
    setFocusLine(line.key);
  };
  const removeLine = (index: number) => {
    const rest = form.lines.filter((_, at) => at !== index);
    setForm({ ...form, lines: rest });
    setFocusLine(rest[Math.min(index, rest.length - 1)]?.key ?? null);
  };
  const save = () => {
    if (!checked.body) return;
    const body = { version, ...checked.body };
    void write(() => quotationApi.save(orderId, body), 'Draft saved.');
  };
  // The accepted alert that follows is the confirmation, so acceptance adds no second notice.
  const accept = () => {
    if (version === null) return;
    const text = note.trim();
    setDialog(null);
    void write(() => quotationApi.accept(orderId, version, text || undefined), '');
  };
  const reopen = () => {
    if (version === null) return;
    setDialog(null);
    void write(() => quotationApi.reopen(orderId, version), 'Reopened for editing.');
  };
  const issueInvoice = () => {
    if (version === null) return;
    setDialog(null);
    void write(() => quotationApi.issueInvoice(orderId, version),
      (next) => (next.invoice ? `Invoice ${next.invoice.invoiceNumber} generated.` : 'Invoice generated.'), 'The invoice could not be generated. Please try again.');
  };
  const openDialog = (kind: NonNullable<typeof dialog>) => { setNote(''); setDialog(kind); };

  const status = quotation ? STATUS[quotation.status] : null;
  const meta = !quotation ? null
    : quotation.status === 'SENT' ? `Sent to the school${on(quotation.sentAt)}.${editing ? ' Saving a change returns it to draft.' : ''}`
      : quotation.status === 'DRAFT' ? 'Not sent to the school yet.' : null;
  const accepted = quotation?.status === 'ACCEPTED'
    ? `${quotation.acceptedVia === 'ON_BEHALF' ? "Accepted on the school's behalf" : 'Accepted by the school'}${on(quotation.acceptedAt)}.` : null;
  const hint = editing && !checked.body ? checked.blocked
    : editing && dirty && (capabilities.send || capabilities.acceptOnBehalf) ? 'Save your changes before sending or accepting.'
      : capabilities.accept ? 'Accepting confirms this price. Only Custoking can reopen it afterwards.' : '';
  const invoice = view.invoice;
  // Once invoiced the quotation is frozen for good: nothing reopens it, whatever a capability says.
  const invoiced = quotation?.status === 'INVOICED' || invoice !== null;
  const reopenable = capabilities.reopen && !editing && !invoiced;
  const issuable = capabilities.issueInvoice && quotation?.status === 'ACCEPTED' && !invoice;
  const actions = capabilities.download || capabilities.accept || editing || reopenable || issuable;
  const payment = invoice ? PAYMENT[invoice.paymentStatus] : null;

  return <section className="ck-quotation" aria-labelledby={`${uid}-heading`}>
    <div className="ck-quotation-head">
      <Heading id={`${uid}-heading`}>Quotation</Heading>
      {status && <span className={`ck-status ${status.tone}`}>{status.label}</span>}
    </div>
    {headingLevel > 2 && capabilities.editOrderDetails && <button type="button" className="ck-btn ck-btn-ghost"
      disabled={busy || dirty} onClick={() => setEditingOrder(true)}><PencilLine size={16} aria-hidden="true" />Edit order details</button>}
    {editingOrder && <IntakeOrderEditor orderId={orderId} onClose={() => setEditingOrder(false)} onSaved={next => {
      show(next); setEditingOrder(false); setNotice('Order details saved. Review and resend the updated quotation.'); changed.current?.();
    }}/>}
    {view.quotationReviewRequired && <Alert tone="info">Operator Superadmin needs to review and save the quotation after the order details changed.</Alert>}
    {meta && <p className="ck-product-muted ck-quotation-meta">{meta}</p>}
    {notice && <Alert tone="success">{notice}</Alert>}
    {failure && <Alert tone="danger" action={failure.stale ? <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" onClick={() => { setNotice(''); void load(); }}>Reload</button> : undefined}>{failure.message}</Alert>}
    {editing && !quotation && view.prefill && <Alert tone="info">These lines were filled in from the order. Check each description and quantity, add the rates, then save the draft.</Alert>}
    {accepted && <Alert tone="success">
      <p className="ck-quotation-alert-line">{accepted} The quotation is locked.{capabilities.reopen ? ' Reopen it for editing to make changes.' : ''}</p>
      {quotation?.acceptNote && <p className="ck-quotation-alert-line">Note: {quotation.acceptNote}</p>}
    </Alert>}
    {quotation?.status === 'INVOICED' && <Alert tone="info">This quotation has been invoiced, so it can no longer change.</Alert>}
    {orderLockedReason && <Alert tone="info">{orderLockedReason}</Alert>}

    {invoice && payment && <section className="ck-quotation-invoice" aria-labelledby={`${uid}-invoice`}>
      <div className="ck-quotation-head">
        <Subheading id={`${uid}-invoice`} className="ck-quotation-subhead">Invoice</Subheading>
        <span className={`ck-status ${payment.tone}`}>{payment.label}</span>
      </div>
      <dl className="ck-quotation-buyer">
        <div><dt>Invoice number</dt><dd>{invoice.invoiceNumber}</dd></div>
        <div><dt>Issued on</dt><dd>{calendarDay(invoice.issuedOn)}</dd></div>
        <div><dt>Due on</dt><dd>{calendarDay(invoice.dueOn)}</dd></div>
        <div><dt>Invoice total</dt><dd>{formatRupees(invoice.grandTotalPaise)}</dd></div>
      </dl>
      {(capabilities.downloadInvoice || capabilities.markInvoiceSent || capabilities.markPaid || view.invoiceSentAt) && <div className="ck-quotation-invoice-actions">
        {capabilities.downloadInvoice && <button type="button" className="ck-btn ck-btn-ghost" disabled={downloading === 'invoice'} onClick={downloadInvoice}><Download size={16} aria-hidden="true" />Download invoice</button>}
        {capabilities.markInvoiceSent && <button type="button" className="ck-btn ck-btn-g" disabled={busy}
          onClick={() => openDialog('invoiceSent')}><Send size={16} aria-hidden="true" />Mark invoice PDF sent</button>}
        {view.invoiceSentAt && <span className="ck-product-muted">Invoice PDF marked sent in WhatsApp{on(view.invoiceSentAt)}.</span>}
        {capabilities.markPaid && (invoice.paymentStatus === 'PAID'
          ? <button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={() => void setPayment(invoice, 'AWAITING_PAYMENT')}><Undo2 size={16} aria-hidden="true" />Mark awaiting payment</button>
          : <button type="button" className="ck-btn ck-btn-g" disabled={busy} onClick={() => void setPayment(invoice, 'PAID')}><Banknote size={16} aria-hidden="true" />Mark paid</button>)}
      </div>}
    </section>}

    {editing ? <>
      <fieldset className="ck-quotation-group">
        <legend>Quotation for</legend>
        <div className="ck-quotation-fields">
          <Field label="Buyer name" error={shownError('buyerName', form.buyerName)}>
            <input value={form.buyerName} maxLength={200} disabled={busy} autoComplete="off" onChange={(event) => update({ buyerName: event.target.value }, 'buyerName')} />
          </Field>
          <Field label="Buyer code" error={shownError('buyerCode', form.buyerCode)}>
            <input value={form.buyerCode} maxLength={50} disabled={busy} autoComplete="off" onChange={(event) => update({ buyerCode: event.target.value }, 'buyerCode')} />
          </Field>
          <Field label="Billing address" error={shownError('billingAddress', form.billingAddress)}>
            <textarea value={form.billingAddress} rows={2} maxLength={500} disabled={busy} onChange={(event) => update({ billingAddress: event.target.value }, 'billingAddress')} />
          </Field>
          <Field label="GSTIN" hint="Optional." error={shownError('buyerGstin', form.buyerGstin)}>
            <input value={form.buyerGstin} maxLength={15} disabled={busy} autoComplete="off" spellCheck={false} autoCapitalize="characters"
              onChange={(event) => update({ buyerGstin: event.target.value.toUpperCase() }, 'buyerGstin')} />
          </Field>
        </div>
      </fieldset>

      <fieldset className="ck-quotation-group">
        <legend>Lines</legend>
        <div className="ck-table-wrap"><table className="ck-table ck-quotation-lines is-editing">
          <thead><tr>
            <th scope="col" className="ck-num">Line</th><th scope="col">Description</th><th scope="col" className="ck-num">Quantity</th>
            <th scope="col" className="ck-num">Rate (₹)</th><th scope="col" className="ck-num">Amount</th>
            <th scope="col" className="ck-quotation-remove"><span className="ck-quotation-vh">Remove</span></th>
          </tr></thead>
          <tbody>{form.lines.map((line, index) => {
            const number = index + 1;
            const cell = (field: 'description' | 'quantity' | 'rate', label: string, extra: { inputMode?: 'numeric' | 'decimal'; maxLength?: number }) => {
              const error = shownError(lineField(line, field), line[field]);
              const errorId = `${uid}-${field}-${line.key}-error`;
              return <>
                <input id={`${uid}-${field}-${line.key}`} aria-label={`${label} for line ${number}`} value={line[field]} disabled={busy} autoComplete="off"
                  aria-invalid={error ? true : undefined} aria-describedby={error ? errorId : undefined} {...extra}
                  onChange={(event) => updateLine(line, field, event.target.value)} />
                {error && <span id={errorId} className="ck-quotation-error">{error}</span>}
              </>;
            };
            const amount = checked.amounts[index];
            return <tr key={line.key}>
              <td className="ck-num" data-label="Line">{number}</td>
              <td className="ck-quotation-description" data-label="Description">{cell('description', 'Description', { maxLength: 300 })}</td>
              <td className="ck-num" data-label="Quantity">{cell('quantity', 'Quantity', { inputMode: 'numeric' })}</td>
              <td className="ck-num" data-label="Rate (₹)">{cell('rate', 'Rate', { inputMode: 'decimal' })}</td>
              <td className="ck-num ck-quotation-amount" data-label="Amount">{amount === null ? '—' : formatRupees(amount)}</td>
              <td className="ck-quotation-remove">
                <button type="button" className="ck-btn ck-btn-ghost ck-product-icon" aria-label={`Remove line ${number}`}
                  title={form.lines.length === 1 ? 'A quotation needs at least one line' : `Remove line ${number}`}
                  disabled={busy || form.lines.length === 1} onClick={() => removeLine(index)}><X size={16} aria-hidden="true" /></button>
              </td>
            </tr>;
          })}</tbody>
        </table></div>
        <div className="ck-quotation-lines-foot">
          <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={busy || form.lines.length >= MAX_LINES} onClick={addLine}><Plus size={14} aria-hidden="true" />Add line</button>
          {form.lines.length >= MAX_LINES && <span className="ck-product-muted">A quotation holds at most {MAX_LINES} lines.</span>}
        </div>
      </fieldset>

      <div className="ck-quotation-summary">
        <div>
          <fieldset className="ck-quotation-group">
            <legend>Discount, shipping and GST</legend>
            <div className="ck-quotation-fields ck-quotation-charges">
              <Field label="Discount (%)" error={shownError('discountPercent', form.discountPercent)}>
                <input value={form.discountPercent} inputMode="decimal" disabled={busy} autoComplete="off" onChange={(event) => update({ discountPercent: event.target.value }, 'discountPercent')} />
              </Field>
              <Field label="Discount (₹)" hint="A flat discount replaces the percentage." error={shownError('discountRupees', form.discountRupees)}>
                <input value={form.discountRupees} inputMode="decimal" disabled={busy} autoComplete="off" onChange={(event) => update({ discountRupees: event.target.value }, 'discountRupees')} />
              </Field>
              <Field label="Shipping & handling (₹)" hint="Added after GST. No GST is charged on it." error={shownError('shippingRupees', form.shippingRupees)}>
                <input value={form.shippingRupees} inputMode="decimal" disabled={busy} autoComplete="off" onChange={(event) => update({ shippingRupees: event.target.value }, 'shippingRupees')} />
              </Field>
              <Field label="GST treatment">
                <select value={form.gstMode} disabled={busy} onChange={(event) => {
                  const mode = event.target.value as GstMode;
                  if (mode === 'NONE') {
                    if (form.gstMode !== 'NONE' && form.gstRate !== '') lastTaxedRate.current = form.gstRate;
                    update({ gstMode: mode, gstRate: '0' });
                  } else if (form.gstMode === 'NONE') {
                    update({ gstMode: mode, gstRate: lastTaxedRate.current ?? '' }, 'gstRate');
                  } else {
                    update({ gstMode: mode });
                  }
                }}>{GST_MODES.map((mode) => <option key={mode.value} value={mode.value}>{mode.label}</option>)}</select>
              </Field>
              <Field label="GST rate" error={checked.errors.get('gstRate')}>
                <select value={form.gstRate} disabled={busy || form.gstMode === 'NONE'} onChange={(event) => { lastTaxedRate.current = event.target.value; update({ gstRate: event.target.value }, 'gstRate'); }}>
                  {form.gstRate === '' && <option value="" disabled>Choose a rate</option>}
                  {GST_RATES.map((rate) => <option key={rate} value={String(rate)}>{rate}%</option>)}
                </select>
              </Field>
            </div>
          </fieldset>
          <Field label="Notes" hint="Printed on the quotation." error={shownError('notes', form.notes)}>
            <textarea value={form.notes} rows={3} maxLength={1000} disabled={busy} onChange={(event) => update({ notes: event.target.value }, 'notes')} />
          </Field>
        </div>
        <TotalsList totals={checked.totals} gstMode={form.gstMode} gstRate={form.gstMode === 'NONE' ? 0 : Number(form.gstRate)}
          caption={checked.totals ? 'Preview. The saved quotation uses the totals the server calculates.' : 'Totals appear once every line is complete.'} />
      </div>
    </> : quotation ? <>
      <dl className="ck-quotation-buyer">
        <div><dt>Quotation for</dt><dd>{quotation.buyer.name}</dd></div>
        {quotation.buyer.code && <div><dt>Buyer code</dt><dd>{quotation.buyer.code}</dd></div>}
        {quotation.buyer.billingAddress && <div><dt>Billing address</dt><dd>{quotation.buyer.billingAddress}</dd></div>}
        <div><dt>GSTIN</dt><dd>{quotation.buyer.gstin || '—'}</dd></div>
      </dl>
      <div className="ck-table-wrap"><table className="ck-table ck-quotation-lines">
        <thead><tr>
          <th scope="col" className="ck-num">Line</th><th scope="col">Description</th><th scope="col" className="ck-num">Quantity</th>
          <th scope="col" className="ck-num">Rate</th><th scope="col" className="ck-num">Amount</th>
        </tr></thead>
        <tbody>{quotation.lines.map((line) => <tr key={line.lineNo}>
          <td className="ck-num" data-label="Line">{line.lineNo}</td>
          <td className="ck-quotation-description" data-label="Description">{line.description}</td>
          <td className="ck-num" data-label="Quantity">{count.format(line.quantity)}</td>
          <td className="ck-num" data-label="Rate">{formatRupees(line.ratePaise)}</td>
          <td className="ck-num" data-label="Amount">{formatRupees(line.amountPaise)}</td>
        </tr>)}</tbody>
      </table></div>
      <div className="ck-quotation-summary">
        <div>{quotation.notes && <><Subheading className="ck-quotation-subhead">Notes</Subheading><p className="ck-quotation-notes">{quotation.notes}</p></>}</div>
        <TotalsList totals={quotation.totals} gstMode={quotation.gstMode} gstRate={quotation.gstRate} />
      </div>
    </> : <p className="ck-product-muted ck-quotation-empty">{view.prefill ? 'No quotation has been saved for this order.' : 'Custoking has not sent a quotation for this order yet.'}</p>}

    {actions && <div className="ck-product-actions ck-quotation-actions">
      {hint && <span className="ck-product-muted">{hint}</span>}
      {capabilities.download && <button type="button" className="ck-btn ck-btn-ghost" disabled={downloading === 'quotation'} onClick={download}><Download size={16} aria-hidden="true" />Download PDF</button>}
      {reopenable && <button type="button" className="ck-btn ck-btn-ghost" disabled={busy || version === null}
        onClick={() => { if (version === null) return; if (quotation?.status === 'ACCEPTED') openDialog('reopen'); else void reopen(); }}><PencilLine size={16} aria-hidden="true" />Reopen for editing</button>}
      {capabilities.acceptOnBehalf && <button type="button" className="ck-btn ck-btn-ghost" disabled={busy || dirty || version === null} onClick={() => openDialog('onBehalf')}><BadgeCheck size={16} aria-hidden="true" />Mark accepted on school's behalf</button>}
      {capabilities.send && <button type="button" className="ck-btn ck-btn-ghost" disabled={busy || dirty || version === null}
        onClick={() => {
          if (view.orderDetailsBilling) openDialog('quotationSent');
          else if (version !== null) void write(() => quotationApi.send(orderId, version), 'Marked as sent to the school.');
        }}><Send size={16} aria-hidden="true" />{view.orderDetailsBilling ? 'Mark quotation PDF sent' : 'Mark sent to school'}</button>}
      {editing && <button type="button" className="ck-btn ck-btn-g" disabled={busy || !checked.body} onClick={save}><Save size={16} aria-hidden="true" />Save draft</button>}
      {capabilities.accept && <button type="button" className="ck-btn ck-btn-g" disabled={busy || version === null} onClick={() => openDialog('school')}><BadgeCheck size={16} aria-hidden="true" />Accept quotation</button>}
      {issuable && <button type="button" className="ck-btn ck-btn-g" disabled={busy || version === null} onClick={() => openDialog('invoice')}><FileText size={16} aria-hidden="true" />{view.orderDetailsBilling ? 'Lock order and generate invoice' : 'Generate invoice'}</button>}
    </div>}

    {(dialog === 'quotationSent' || dialog === 'invoiceSent') && <Modal
      title={dialog === 'invoiceSent' ? 'Mark invoice PDF sent' : 'Mark quotation PDF sent'}
      onClose={() => setDialog(null)} disabled={busy} footer={<>
        <button type="button" className="ck-btn ck-btn-ghost" onClick={() => setDialog(null)}>Cancel</button>
        <button type="button" className="ck-btn ck-btn-g" disabled={busy} onClick={() => {
          const isInvoice = dialog === 'invoiceSent';
          setDialog(null);
          if (isInvoice && invoice) void write(() => quotationApi.markInvoiceSent(orderId, invoice.id), 'Invoice share recorded.');
          else if (version !== null) void write(() => quotationApi.send(orderId, version), 'Quotation share recorded.');
        }}>Confirm PDF sent</button>
      </>}>
      <p>Confirm after you attach and send this PDF in the school?s WhatsApp chat.</p>
    </Modal>}
    {dialog === 'school' && <Modal title="Accept quotation" onClose={() => setDialog(null)} disabled={busy} footer={<>
      <button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={() => setDialog(null)}>Cancel</button>
      <button type="button" className="ck-btn ck-btn-g" disabled={busy} onClick={accept}><BadgeCheck size={16} aria-hidden="true" />Accept quotation</button>
    </>}>
      <p className="ck-quotation-dialog-text">You are accepting this quotation for a grand total of {formatRupees(grandTotal)}. Once accepted it is locked, and only Custoking can reopen it.</p>
    </Modal>}
    {dialog === 'invoice' && <Modal title="Generate invoice" onClose={() => setDialog(null)} disabled={busy} footer={<>
      <button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={() => setDialog(null)}>Cancel</button>
      <button type="button" className="ck-btn ck-btn-g" disabled={busy} onClick={issueInvoice}><FileText size={16} aria-hidden="true" />Generate invoice</button>
    </>}>
      <p className="ck-quotation-dialog-text">Generate the invoice? It gets the next number for this financial year, and the quotation can no longer be changed after this.</p>
    </Modal>}
    {dialog === 'reopen' && <Modal title="Reopen for editing" onClose={() => setDialog(null)} disabled={busy} footer={<>
      <button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={() => setDialog(null)}>Cancel</button>
      <button type="button" className="ck-btn ck-btn-g" disabled={busy} onClick={reopen}><PencilLine size={16} aria-hidden="true" />Reopen for editing</button>
    </>}>
      <p className="ck-quotation-dialog-text">Reopening clears the school's acceptance. The order goes back to awaiting pricing until the quotation is accepted again.</p>
    </Modal>}
    {dialog === 'onBehalf' && <Modal title="Mark accepted on the school's behalf" subtitle="Record that the school accepted this quotation outside IMS." onClose={() => setDialog(null)} disabled={busy} footer={<>
      <button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={() => setDialog(null)}>Cancel</button>
      <button type="button" className="ck-btn ck-btn-g" disabled={busy || (view.orderDetailsBilling && !note.trim())} onClick={accept}><BadgeCheck size={16} aria-hidden="true" />Mark accepted</button>
    </>}>
      <p className="ck-quotation-dialog-text">Grand total {formatRupees(grandTotal)}. Once accepted the quotation is locked until it is reopened.</p>
      <Field label={view.orderDetailsBilling ? "School confirmation (required)" : "Note (optional)"} hint="Up to 300 characters. Record who confirmed the details, how and when.">
        <textarea value={note} rows={3} maxLength={300} onChange={(event) => setNote(event.target.value)} />
      </Field>
    </Modal>}
  </section>;
}

/** The quotation's totals as a definition list, in the order of the PDF; dashes while a preview cannot be computed. */
function TotalsList({ totals, gstMode, gstRate, caption }: { totals: QuotationTotals | null; gstMode: GstMode; gstRate: number; caption?: string }) {
  const money = (pick: (value: QuotationTotals) => number) => (totals ? formatRupees(pick(totals)) : '—');
  return <div className="ck-quotation-totals">
    <dl className="ck-totals">
      <div><dt>Subtotal</dt><dd>{money((t) => t.subtotalPaise)}</dd></div>
      <div><dt>Discount</dt><dd>{totals && totals.discountValuePaise > 0 ? `-${formatRupees(totals.discountValuePaise)}` : money((t) => t.discountValuePaise)}</dd></div>
      <div><dt>Taxable value</dt><dd>{money((t) => t.taxablePaise)}</dd></div>
      {gstMode === 'CGST_SGST' && <>
        <div><dt>{`CGST @ ${gstRate / 2}%`}</dt><dd>{money((t) => t.cgstPaise)}</dd></div>
        <div><dt>{`SGST @ ${gstRate / 2}%`}</dt><dd>{money((t) => t.sgstPaise)}</dd></div>
      </>}
      {gstMode === 'IGST' && <div><dt>{`IGST @ ${gstRate}%`}</dt><dd>{money((t) => t.igstPaise)}</dd></div>}
      <div><dt>Shipping & handling</dt><dd>{money((t) => t.shippingPaise)}</dd></div>
      <div className="is-total"><dt>Grand total</dt><dd>{money((t) => t.grandTotalPaise)}</dd></div>
    </dl>
    {caption && <p className="ck-product-muted ck-quotation-caption">{caption}</p>}
  </div>;
}
