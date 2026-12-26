import { FileText, Plus } from 'lucide-react';
import { billingClient } from '../../../services/billingApi';
import { catalogClient } from '../../../services/catalogApi';
import type { OrderInvoiceListItem, OrderInvoiceStats } from '../../../generated/catalogClient';
import { useEffect, useMemo, useState } from 'react';
import api from '../../../services/api';
import { ModuleShell, Field, PanelMessage, Stat, InvoiceTotals } from '../ui';
import { formatIsoDay, formatMoney, todayIso } from '../utils';
import { gstOf, mergedRupees } from './invoiceMoney';
import { InvoiceDetailsForm } from './InvoiceDetailsForm';
import { orderLabel } from '../../../features/orders/shared/orderLabel';
import { OrderDetailEntry } from '../../../features/orders/workflow';
import { useAuth } from '../../../contexts/AuthContext';
import { usePermissions } from '../../../hooks/usePermissions';
import { Alert } from '../../../shared/components/Alert';
import { ModalCloseButton } from '../../../components/Modal';

interface Props {
  onBadgeChange?: (count: number) => void;
}

/** Runs a request so that even a synchronous throw becomes a rejection, keeping one ledger's failure from stopping the other. */
export const attempt = <T,>(request: () => Promise<T>): Promise<T> => Promise.resolve().then(request);
export const reasonOf = (result: PromiseSettledResult<unknown>, fallback: string): string =>
  result.status === 'rejected' ? ((result.reason as any)?.response?.data?.message || fallback) : '';

/** Order invoices from school-core; a row without its number is not one and is dropped. */
export function orderInvoiceRows(data: unknown): OrderInvoiceListItem[] {
  return Array.isArray(data) ? data.filter((r: any) => typeof r?.invoiceNumber === 'string' && typeof r?.orderId === 'string') : [];
}

export function orderInvoiceStats(data: unknown): OrderInvoiceStats | null {
  return data && typeof data === 'object' && !Array.isArray(data) ? data as OrderInvoiceStats : null;
}

/** The sub-line of a merged figure: which ledger, if any, it is missing. */
export function partialSub(manualFailed: boolean, orderFailed: boolean, sub: string): string {
  if (manualFailed && orderFailed) return 'Did not load';
  if (manualFailed) return 'Partial: manual invoices did not load';
  if (orderFailed) return 'Partial: order invoices did not load';
  return sub;
}

/** One row of the merged list, from either ledger; legacy amounts are whole rupees, order invoice amounts paise. */
interface LedgerRow {
  key: string;
  source: 'Order invoice' | 'Manual';
  number: string;
  description?: string;
  school: string;
  orderRef: string;
  totalRupees: number;
  status: string;
  paid: boolean;
  issued: string;
  legacyId?: string;
  orderId?: string;
}

const PAYMENT_STATUS: Record<string, string> = { AWAITING_PAYMENT: 'Awaiting payment', PAID: 'Paid' };

export function SaInvoicesPanel({ onBadgeChange }: Props) {
  const { user } = useAuth();
  const { can } = usePermissions();
  const canRead = user?.role === 'OPERATOR_SUPERADMIN' && can('invoice:read');
  // Billing uses invoice:create for both creating and patching an invoice.
  const canWrite = canRead && can('invoice:create');
  const [saInvoices, setSaInvoices] = useState<any[]>([]);
  const [saInvoicesLoading, setSaInvoicesLoading] = useState(true);
  const [saInvoicesError, setSaInvoicesError] = useState('');
  const [saInvStats, setSaInvStats] = useState<any>(null);
  const [saInvStatsError, setSaInvStatsError] = useState('');
  const [orderInvoices, setOrderInvoices] = useState<OrderInvoiceListItem[]>([]);
  const [orderInvoicesLoading, setOrderInvoicesLoading] = useState(true);
  const [orderInvoicesError, setOrderInvoicesError] = useState('');
  const [orderStats, setOrderStats] = useState<OrderInvoiceStats | null>(null);
  const [orderStatsError, setOrderStatsError] = useState('');
  const [detailsOpen, setDetailsOpen] = useState(false);
  const [openOrderId, setOpenOrderId] = useState<string | null>(null);
  const [saInvOpen, setSaInvOpen] = useState(false);
  const [saInvData, setSaInvData] = useState<any>({});
  const [saInvEditing, setSaInvEditing] = useState(false);
  const [saInvSaving, setSaInvSaving] = useState(false);
  const [saInvError, setSaInvError] = useState('');
  const [saInvExistingId, setSaInvExistingId] = useState<string | null>(null);
  const [toast, setToast] = useState<string | null>(null);

  useEffect(() => {
    if (!toast) return;
    const t = setTimeout(() => setToast(null), 3500);
    return () => clearTimeout(t);
  }, [toast]);

  // Billing's manual invoices and school-core's order invoices load independently: one failing leaves the other on screen.
  const loadManual = async () => {
    setSaInvoicesLoading(true); setSaInvoicesError(''); setSaInvStatsError('');
    const [list, stats] = await Promise.allSettled([attempt(() => api.get('/billing/sa/invoices')), attempt(() => billingClient.getInvoiceStatistics())]);
    setSaInvoices(list.status === 'fulfilled' && Array.isArray(list.value?.data) ? list.value.data : []);
    setSaInvoicesError(reasonOf(list, 'Failed to load invoices.'));
    setSaInvStats(stats.status === 'fulfilled' ? stats.value || null : null);
    setSaInvStatsError(reasonOf(stats, 'Failed to load invoice statistics.'));
    setSaInvoicesLoading(false);
  };

  const loadOrderInvoices = async () => {
    setOrderInvoicesLoading(true); setOrderInvoicesError(''); setOrderStatsError('');
    const [list, stats] = await Promise.allSettled([attempt(() => catalogClient.listOrderInvoices()), attempt(() => catalogClient.getOrderInvoiceStats())]);
    setOrderInvoices(list.status === 'fulfilled' ? orderInvoiceRows(list.value) : []);
    setOrderInvoicesError(reasonOf(list, 'Failed to load order invoices.'));
    setOrderStats(stats.status === 'fulfilled' ? orderInvoiceStats(stats.value) : null);
    setOrderStatsError(reasonOf(stats, 'Failed to load order invoice statistics.'));
    setOrderInvoicesLoading(false);
  };

  const loadSaInvoices = async () => { await Promise.all([loadManual(), loadOrderInvoices()]); };

  useEffect(() => { void loadSaInvoices(); }, []);

  const orderAwaiting = orderInvoices.filter((r) => r.paymentStatus !== 'PAID').length;
  const orderPaid = orderInvoices.length - orderAwaiting;
  useEffect(() => {
    if (saInvoicesLoading || orderInvoicesLoading) return;
    onBadgeChange?.(Number(saInvStats?.pending || 0) + orderAwaiting);
  }, [saInvoicesLoading, orderInvoicesLoading, saInvStats, orderAwaiting]);

  // Newest issue date first across both ledgers; a tie keeps each ledger's own order.
  const rows = useMemo<LedgerRow[]>(() => [
    ...orderInvoices.map((r): LedgerRow => ({
      key: `order-${r.id}`, source: 'Order invoice', number: r.invoiceNumber, school: r.schoolName || '—',
      orderRef: orderLabel({ orderId: r.orderId, orderNumber: r.orderNumber }).headline,
      totalRupees: Number(r.grandTotalPaise || 0) / 100, status: PAYMENT_STATUS[r.paymentStatus] || String(r.paymentStatus),
      paid: r.paymentStatus === 'PAID', issued: r.issuedOn, orderId: r.orderId,
    })),
    ...saInvoices.map((r: any): LedgerRow => ({
      key: `manual-${r.id}`, source: 'Manual', number: String(r.id), description: r.description || undefined, school: r.school || '—',
      orderRef: r.orderRef || '—', totalRupees: Number(r.total || 0), status: String(r.status ?? ''),
      paid: String(r.status).toLowerCase().includes('paid'), issued: r.issuedAt, legacyId: r.id,
    })),
  ].sort((a, b) => String(b.issued || '').slice(0, 10).localeCompare(String(a.issued || '').slice(0, 10))), [orderInvoices, saInvoices]);

  // Counts add; billing's whole rupees and the order ledger's paise meet as rupees.
  const manualStatsFailed = Boolean(saInvStatsError);
  const orderStatsFailed = Boolean(orderStatsError);
  const orderListFailed = Boolean(orderInvoicesError);
  const issuedThisMonth = Number(saInvStats?.sentThisMonth || 0) + Number(orderStats?.issuedThisMonth || 0);
  const paidCount = Number(saInvStats?.paid || 0) + orderPaid;
  const pendingCount = Number(saInvStats?.pending || 0) + orderAwaiting;
  const totalRupees = mergedRupees(Number(saInvStats?.totalInvoiced || 0), Number(orderStats?.totalPaise || 0));

  const openBlankSaInvoice = () => {
    if (!canWrite) return;
    setSaInvError(''); setSaInvEditing(true); setSaInvSaving(false); setSaInvExistingId(null);
    setSaInvData({ school: '', orderRef: '', description: '', qty: 1, rate: 0, amount: 0, gstAmount: 0, total: 0, status: 'Awaiting payment', issuedAt: todayIso(), dueAt: new Date(Date.now() + 14 * 864e5).toISOString().slice(0, 10), notes: '' });
    setSaInvOpen(true);
  };

  const openSaInvoiceView = async (invoiceId: string) => {
    setSaInvError(''); setSaInvEditing(false); setSaInvSaving(false);
    try {
      const inv = saInvoices.find((i: any) => i.id === invoiceId);
      if (!inv) { setToast('Record not found'); return; }
      setSaInvData({ ...inv }); setSaInvExistingId(invoiceId); setSaInvOpen(true);
    } catch { setToast('Failed to load invoice'); }
  };

  const sendSaInvoice = async () => {
    if (!canWrite) return;
    // Note: resend is not wired here — there is no resend endpoint. This only
    // handles first-time invoice creation (saInvExistingId is falsy); the button
    // is disabled once an invoice already exists (see "Resend" below).
    setSaInvSaving(true); setSaInvError('');
    try {
      const amount = Number(saInvData.qty || 0) * Number(saInvData.rate || 0);
      const res = await api.post('/billing/sa/invoices', { orderRef: saInvData.orderRef, school: saInvData.school, schoolId: saInvData.schoolId ?? null, description: saInvData.description, qty: Number(saInvData.qty || 0), rate: Number(saInvData.rate || 0), amount, notes: saInvData.notes || '' });
      setSaInvExistingId(res.data.id); setSaInvData({ ...res.data });
      setToast(`Invoice ${res.data.id} sent to ${saInvData.school}`);
      await loadManual();
    } catch (e: any) {
      setSaInvError(e?.response?.data?.message || 'Save failed. Please try again.');
    } finally {
      setSaInvSaving(false);
    }
  };

  const saveSaInvoiceEdit = async () => {
    if (!canWrite || !saInvExistingId) return;
    setSaInvSaving(true); setSaInvError('');
    try {
      await api.patch(`/billing/sa/invoices/${saInvExistingId}`, { description: saInvData.description, qty: Number(saInvData.qty || 0), rate: Number(saInvData.rate || 0), school: saInvData.school, status: saInvData.status });
      setSaInvEditing(false);
      await loadManual();
    } catch (e: any) {
      setSaInvError(e?.response?.data?.message || 'Save failed. Please try again.');
    } finally {
      setSaInvSaving(false);
    }
  };

  const closeModal = () => { setSaInvOpen(false); void loadManual(); };

  // An order invoice is shown, downloaded and marked paid on its order, in the quotation panel.
  if (openOrderId) {
    return <OrderDetailEntry orderId={openOrderId} trackerManaged={false} backLabel="Back to invoices" onBack={() => { setOpenOrderId(null); void loadOrderInvoices(); }} onChanged={() => void loadOrderInvoices()} />;
  }

  const bothFailed = Boolean(saInvoicesError && orderInvoicesError);
  const bothReason = saInvoicesError === orderInvoicesError ? saInvoicesError : `Manual invoices: ${saInvoicesError} Order invoices: ${orderInvoicesError}`;

  return (
    <>
      <ModuleShell
        title="Invoices"
        subtitle="All platform invoices across schools"
        actions={canWrite ? (
          <>
            <button className="ck-btn ck-btn-ghost" onClick={() => setDetailsOpen(true)}><FileText size={15} strokeWidth={2} aria-hidden />Invoice details</button>
            <button className="ck-btn ck-btn-g" onClick={openBlankSaInvoice}><Plus size={15} strokeWidth={2} aria-hidden />Create invoice</button>
          </>
        ) : undefined}
      >
        <div className="ck-grid ck-grid-4 ck-block-gap">
          <Stat label="Issued this month" value={manualStatsFailed && orderStatsFailed ? '—' : issuedThisMonth} sub={partialSub(manualStatsFailed, orderStatsFailed, `Invoices issued · ${saInvStats?.reportingTimeZone || 'UTC'}`)} pill="Current" tone="blue" />
          <Stat label="Paid" value={manualStatsFailed && orderListFailed ? '—' : paidCount} sub={partialSub(manualStatsFailed, orderListFailed, 'Settled invoices · all time')} tone="green" />
          <Stat label="Pending" value={manualStatsFailed && orderListFailed ? '—' : pendingCount} sub={partialSub(manualStatsFailed, orderListFailed, 'Awaiting payment · all time')} pill="Action" tone="orange" />
          <Stat label="Total invoiced" value={manualStatsFailed && orderStatsFailed ? '—' : `₹${formatMoney(totalRupees)}`} sub={partialSub(manualStatsFailed, orderStatsFailed, 'Grand total billed · all time')} tone="blue" />
        </div>
        <div className="ck-card">
          {saInvoicesLoading && orderInvoicesLoading ? <PanelMessage>Loading invoices…</PanelMessage>
          : bothFailed ? (
            <Alert tone="danger" action={<button className="ck-btn ck-btn-ghost" onClick={() => void loadSaInvoices()}>Retry</button>}>{bothReason}</Alert>
          )
          : (
            <>
              {saInvoicesError && (
                <Alert tone="danger" action={<button className="ck-btn ck-btn-ghost" onClick={() => void loadManual()}>Retry</button>}>Manual invoices did not load: {saInvoicesError}</Alert>
              )}
              {orderInvoicesError && (
                <Alert tone="danger" action={<button className="ck-btn ck-btn-ghost" onClick={() => void loadOrderInvoices()}>Retry</button>}>Order invoices did not load: {orderInvoicesError}</Alert>
              )}
              <div className="ck-table-wrap"><table className="ck-table">
                <thead><tr><th>Invoice</th><th>Source</th><th>School</th><th>Order ref</th><th className="ck-num">Total</th><th>Status</th><th>Issued</th><th /></tr></thead>
                <tbody>
                  {rows.length === 0
                    ? <tr><td colSpan={8}><PanelMessage>{saInvoicesLoading || orderInvoicesLoading ? 'Loading invoices…' : 'No invoices found.'}</PanelMessage></td></tr>
                    : rows.map((row) => (
                      <tr key={row.key}>
                        {/* An invoice's description is free text and often empty; labelling the
                            blank case "Invoice" under an invoice number told the reader nothing. */}
                        <td>
                          <div className="tb">{row.number}</div>
                          {row.description ? <div className="ts">{row.description}</div> : null}
                        </td>
                        <td>{row.source}</td>
                        <td>{row.school}</td>
                        <td>{row.orderRef}</td>
                        <td className="ck-num">₹{formatMoney(row.totalRupees)}</td>
                        <td><span className={`ck-status ${row.paid ? 'sg' : 'sam'}`}>{row.status}</span></td>
                        <td className="ck-whole">{formatIsoDay(row.issued)}</td>
                        <td>
                          <div className="ck-row-actions">
                            {row.orderId
                              ? <button className="ck-btn ck-btn-ghost" onClick={() => setOpenOrderId(row.orderId!)}>View order</button>
                              : <button className="ck-btn ck-btn-ghost" onClick={() => openSaInvoiceView(row.legacyId!)}>View</button>}
                          </div>
                        </td>
                      </tr>
                    ))}
                </tbody>
              </table></div>
            </>
          )}
        </div>
      </ModuleShell>

      {detailsOpen && canWrite && <InvoiceDetailsForm onClose={() => setDetailsOpen(false)} />}

      {saInvOpen && canRead && (
        <div className="ck-modal-bg" onClick={closeModal}>
          <div className="ck-modal" role="dialog" aria-modal="true" aria-label="Invoice" onClick={(e) => e.stopPropagation()}>
            <div className="ck-modal-h">
              <div className="ck-modal-title">Invoice</div>
              <ModalCloseButton label="Close invoice" onClick={closeModal} />
            </div>
            <div className="ck-modal-body">
              {saInvError && <Alert tone="danger">{saInvError}</Alert>}
              <div className="ck-form-grid ck-fg-2">
                <Field label="Invoice number"><input value={saInvExistingId || 'Draft'} disabled /></Field>
                <Field label="Bill to"><input value={saInvData.school || ''} disabled={!canWrite || (!saInvEditing && !!saInvExistingId)} onChange={(e) => setSaInvData({ ...saInvData, school: e.target.value })} /></Field>
                <Field label="Order ref"><input value={saInvData.orderRef || ''} disabled={!canWrite || (!saInvEditing && !!saInvExistingId)} onChange={(e) => setSaInvData({ ...saInvData, orderRef: e.target.value })} /></Field>
                <Field label="Description"><input value={saInvData.description || ''} disabled={!canWrite || (!saInvEditing && !!saInvExistingId)} onChange={(e) => setSaInvData({ ...saInvData, description: e.target.value })} /></Field>
                <Field label="Qty">
                  <input type="number" min="1" value={saInvData.qty || 1} disabled={!canWrite || (!saInvEditing && !!saInvExistingId)} onChange={(e) => { const qty = Number(e.target.value || 0); const rate = Number(saInvData.rate || 0); const amount = qty * rate; const gstAmount = gstOf(amount); setSaInvData({ ...saInvData, qty, amount, gstAmount, total: amount + gstAmount }); }} />
                </Field>
                <Field label="Rate (₹)">
                  <input type="number" min="0" value={saInvData.rate || 0} disabled={!canWrite || (!saInvEditing && !!saInvExistingId)} onChange={(e) => { const rate = Number(e.target.value || 0); const qty = Number(saInvData.qty || 0); const amount = qty * rate; const gstAmount = gstOf(amount); setSaInvData({ ...saInvData, rate, amount, gstAmount, total: amount + gstAmount }); }} />
                </Field>
                <Field label="Status">
                  <select value={saInvData.status || 'Awaiting payment'} disabled={!canWrite || (!saInvEditing && !!saInvExistingId)} onChange={(e) => setSaInvData({ ...saInvData, status: e.target.value })}>
                    <option>Awaiting payment</option>
                    <option>Paid</option>
                  </select>
                </Field>
                <Field label="Due date"><input type="date" value={saInvData.dueAt || ''} disabled={!canWrite || (!saInvEditing && !!saInvExistingId)} onChange={(e) => setSaInvData({ ...saInvData, dueAt: e.target.value })} /></Field>
              </div>
              <InvoiceTotals subtotal={saInvData.amount} gst={saInvData.gstAmount} total={saInvData.total} />
            </div>
            <div className="ck-modal-foot">
              {canWrite && saInvExistingId && !saInvEditing ? <button className="ck-btn ck-btn-ghost" onClick={() => setSaInvEditing(true)}>Edit invoice</button> : null}
              {canWrite && saInvExistingId && saInvEditing ? <button className="ck-btn ck-btn-ghost" disabled={saInvSaving} onClick={saveSaInvoiceEdit}>{saInvSaving ? 'Saving…' : 'Save changes'}</button> : null}
              {/* There is no resend or PDF endpoint, so these were a primary button and a
                  footer action that could never be taken. An existing invoice is edited. */}
              {saInvExistingId
                ? null
                : canWrite && <button className="ck-btn ck-btn-g" disabled={saInvSaving} onClick={sendSaInvoice}>{saInvSaving ? 'Sending…' : 'Send to school'}</button>}
            </div>
          </div>
        </div>
      )}

      {toast && (
        <div className="ck-command-toast ok">
          {toast}
        </div>
      )}
    </>
  );
}
