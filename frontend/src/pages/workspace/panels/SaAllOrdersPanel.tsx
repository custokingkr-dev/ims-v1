import { Plus } from 'lucide-react';
import { catalogClient } from '../../../services/catalogApi';
import { useEffect, useMemo, useState } from 'react';
import api from '../../../services/api';
import { ModuleShell, Field, Info, PanelMessage, Stat, InvoiceTotals } from '../ui';
import { formatIsoDay, formatMoney, prettyOrderStatus, todayIso } from '../utils';
import { getDisplayStatus } from '../../../shared/display/status';
import { useCategoryLabel } from '../../../features/catalog/useCategoryLabel';
import { workflowStepText, type WorkflowStepSummary } from '../../../features/catalog/types';
import { orderLabel } from '../../../features/orders/shared/orderLabel';
import { OrderDetailEntry } from '../../../features/orders/workflow';
import { useAuth } from '../../../contexts/AuthContext';
import { usePermissions } from '../../../hooks/usePermissions';
import { isPlatformRole } from '../../../types/auth';
import { gstOf, orderSubtotalWholeRupees } from './invoiceMoney';
import { isQuotationCategory } from '../../../features/catalog/quotation/api';
import { ORDER_INVOICE_LIMIT, attempt, orderInvoiceRows, orderInvoiceStats, orderListCapped } from './invoiceLedgers';
import { Alert } from '../../../shared/components/Alert';
import { ModalCloseButton } from '../../../components/Modal';

/** How long typing pauses before the search goes to the server. */
const SEARCH_DELAY_MS = 300;

/** Where a workflow order is, for staff (design section 4.2): "5 · Production Planning" over "4 of 12 steps done". */
function WorkflowStepCell({ status, step }: { status: string; step: WorkflowStepSummary | null | undefined }) {
  const text = workflowStepText(status, step, prettyOrderStatus);
  return (
    <div>
      <div className="ts">{text.progress || 'Current step'}</div>
      <div className="tb">{text.stage}</div>
    </div>
  );
}

/** The order number as the headline, with "Ref CK-1015" beneath; an order without a number shows its CK id alone (D14). */
function OrderCell({ id, orderNumber }: { id: string; orderNumber?: string | null }) {
  const label = orderLabel({ orderId: id, orderNumber });
  return <><div className="tb">{label.headline}</div>{label.reference && <div className="ts">{label.reference}</div>}</>;
}

interface Props {
  onNewOrder: () => void;
  canManage?: boolean;
}

export function SaAllOrdersPanel({ onNewOrder, canManage = true }: Props) {
  const { user } = useAuth();
  const { can } = usePermissions();
  const canUpdate = canManage && isPlatformRole(user?.role) && can('order:update');
  const canFulfill = canManage && isPlatformRole(user?.role) && (can('order:fulfill') || can('order:update'));
  const canCreate = canManage && user?.role === 'OPERATOR_SUPERADMIN' && can('order:create');
  const canReadInvoice = canManage && user?.role === 'OPERATOR_SUPERADMIN' && can('invoice:read');
  const canInvoice = canReadInvoice && can('invoice:create');
  // A placed form order opens in its own screen; an order an order workflow runs opens as that workflow there.
  // `quotation` opens a quotation-category order on its quotation, where its invoice is (design: one way to issue order invoices).
  const [formOrder, setFormOrder] = useState<{ id: string; trackerManaged: boolean; quotation?: boolean } | null>(null);
  const categoryLabel = useCategoryLabel();

  const [orders, setOrders] = useState<any[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [stats, setStats] = useState<any>(null);
  const [truncated, setTruncated] = useState(false);
  const [filter, setFilter] = useState({ cat: '', status: '', search: '' });
  // The search the list was last loaded with: order number, CK id or school name, matched by the server (D14).
  const [query, setQuery] = useState('');

  const [detailOpen, setDetailOpen] = useState(false);
  const [detailOrder, setDetailOrder] = useState<any | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState('');
  const [newStatus, setNewStatus] = useState('');
  const [statusSaving, setStatusSaving] = useState(false);

  const [invOpen, setInvOpen] = useState(false);
  const [invData, setInvData] = useState<any>({});
  const [invEditing, setInvEditing] = useState(false);
  const [invSaving, setInvSaving] = useState(false);
  const [invError, setInvError] = useState('');
  const [invExistingId, setInvExistingId] = useState<string | null>(null);

  const [toast, setToast] = useState<string | null>(null);
  // An order priced by quotation is invoiced from its accepted quotation; its number is looked up here by order id.
  const [orderInvoiceNumbers, setOrderInvoiceNumbers] = useState<Record<string, string>>({});
  // The statistics' count, when it is more than the list returned: older numbers are then not shown.
  const [orderInvoicesBeyondList, setOrderInvoicesBeyondList] = useState<{ loaded: number; total: number } | null>(null);

  useEffect(() => {
    if (!toast) return;
    const t = setTimeout(() => setToast(null), 3500);
    return () => clearTimeout(t);
  }, [toast]);

  const loadOrderInvoiceNumbers = async () => {
    if (!canReadInvoice) return;
    const [list, stats] = await Promise.allSettled([
      attempt(() => catalogClient.listOrderInvoices({ limit: ORDER_INVOICE_LIMIT })), attempt(() => catalogClient.getOrderInvoiceStats()),
    ]);
    // Without the list an eligible order still links to its quotation, where the invoice is shown.
    const rows = list.status === 'fulfilled' ? orderInvoiceRows(list.value) : [];
    setOrderInvoiceNumbers(Object.fromEntries(rows.map((r) => [r.orderId, r.invoiceNumber])));
    const counted = stats.status === 'fulfilled' ? orderInvoiceStats(stats.value) : null;
    setOrderInvoicesBeyondList(list.status === 'fulfilled' && counted && orderListCapped(rows.length, counted)
      ? { loaded: rows.length, total: counted.count } : null);
  };
  useEffect(() => { void loadOrderInvoiceNumbers(); }, [canReadInvoice]);

  const load = async (q = query) => {
    setLoading(true); setError('');
    try {
      const size = 200;
      let page = 0; let all: any[] = []; let totalPages = 1; let totalElements = 0;
      do {
        const res = await catalogClient.getOrderPage({ page, size, q: q || undefined }).then(data => ({ data }));
        const d = res.data;
        const content = Array.isArray(d) ? d : (d?.content ?? []);
        totalPages = Array.isArray(d) ? 1 : (d?.totalPages ?? 1);
        totalElements = Array.isArray(d) ? content.length : (d?.totalElements ?? all.length + content.length);
        all = all.concat(content);
        page += 1;
      } while (page < totalPages && page < 25); // hard cap 25 pages (5000 orders) to avoid runaway
      setTruncated(all.length < totalElements);
      const statsRes = await catalogClient.getOrderSummary().then(data => ({ data }));
      setOrders(all);
      setStats(statsRes.data || null);
    } catch (e: any) {
      setError(e?.response?.data?.message || 'Failed to load orders.');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => { void load(query); }, [query]);
  useEffect(() => {
    const next = filter.search.trim();
    if (next === query) return undefined;
    const timer = setTimeout(() => setQuery(next), SEARCH_DELAY_MS);
    return () => clearTimeout(timer);
  }, [filter.search, query]);

  const categoryOptions = useMemo(
    () => Array.from(new Set(orders.map((r: any) => String(r.category || '')).filter(Boolean))).sort(),
    [orders],
  );
  const statusOptions = useMemo(
    () => Array.from(new Set(orders.map((r: any) => String(r.status || '')).filter(Boolean))).sort(),
    [orders],
  );
  // The search is the server's; category and status narrow what it returned.
  const filtered = useMemo(() => orders.filter((r: any) => (!filter.cat || r.category === filter.cat) && (!filter.status || r.status === filter.status)),
    [orders, filter.cat, filter.status]);

  const openDetail = async (orderId: string) => {
    setDetailLoading(true); setDetailError(''); setDetailOpen(true); setDetailOrder(null);
    try {
      const res = await api.get(`/catalog/orders/${orderId}`);
      if (Number(res.data?.formVersion) === 2) { setDetailOpen(false); setFormOrder({ id: orderId, trackerManaged: res.data?.trackerManaged === true }); return; }
      setDetailOrder(res.data); setNewStatus(res.data?.status || '');
    } catch (e: any) {
      setDetailError(e?.response?.data?.message || 'Failed to load order.');
    } finally {
      setDetailLoading(false);
    }
  };

  const saveStatus = async () => {
    if (!canUpdate || !detailOrder) return;
    setStatusSaving(true); setDetailError('');
    try {
      await catalogClient.updateOrderStatus({ id: detailOrder.id }, { status: newStatus });
      setDetailOpen(false); await load();
    } catch (e: any) {
      setDetailError(e?.response?.data?.message || 'Save failed.');
    } finally {
      setStatusSaving(false);
    }
  };

  const acceptOrder = async (orderId: string) => {
    if (!canUpdate) return;
    try {
      await catalogClient.updateOrderStatus({ id: orderId }, { status: 'IN_PROGRESS' });
      await load();
    } catch (e: any) {
      setError(e?.response?.data?.message || 'Failed to accept order. Please try again.');
    }
  };

  const markDelivered = async (orderId: string) => {
    if (!canFulfill) return;
    try {
      await catalogClient.markDelivered({ id: orderId });
      await load();
    } catch (e: any) {
      setToast(e?.response?.data?.message || 'Could not mark delivered.');
    }
  };

  // The invoice describes the order by its number; orderRef stays the CK id, the key billing joins on (design section 4.8).
  const openInvoiceFromOrder = async (orderId: string, school: string, schoolId: number | null, order: { subtotal?: unknown; gst?: unknown; totalAmount?: unknown }, orderNumber?: string | null) => {
    // Orders are priced in paise; billing's invoice ledger is whole rupees (DF-01). Billing adds its GST on top,
    // so the seed is the order's pre-GST subtotal, not its GST-inclusive total.
    const rate = orderSubtotalWholeRupees(order);
    if (!canInvoice) return;
    const description = orderLabel({ orderId, orderNumber }).headline;
    setInvError(''); setInvEditing(false); setInvSaving(false);
    try {
      const res = await api.get(`/billing/sa/invoices/by-order/${orderId}`);
      if (res.data) {
        setInvData({ ...res.data }); setInvExistingId(res.data.id);
      } else {
        const today = todayIso();
        const due = new Date(Date.now() + 14 * 864e5).toISOString().slice(0, 10);
        const gstAmount = gstOf(rate);
        setInvData({ orderRef: orderId, school, schoolId, description, qty: 1, rate, amount: rate, gstAmount, total: rate + gstAmount, status: 'Awaiting payment', issuedAt: today, dueAt: due });
        setInvExistingId(null);
      }
    } catch (e: any) {
      if (e?.response?.status === 404) {
        // No existing invoice — open new-invoice form
        const today = todayIso();
        const due = new Date(Date.now() + 14 * 864e5).toISOString().slice(0, 10);
        const gstAmount = gstOf(rate);
        setInvData({ orderRef: orderId, school, schoolId, description, qty: 1, rate, amount: rate, gstAmount, total: rate + gstAmount, status: 'Awaiting payment', issuedAt: today, dueAt: due });
        setInvExistingId(null);
      } else {
        // Non-404 error (network failure, 500, etc.) — abort to avoid duplicate-invoice risk
        setError(e?.response?.data?.message || 'Failed to check for existing invoice. Please try again to avoid creating a duplicate.');
        return;
      }
    }
    setInvOpen(true);
  };

  const sendInvoice = async () => {
    if (!canInvoice) return;
    // Note: resend is not wired here — there is no resend endpoint. This only
    // handles first-time invoice creation (invExistingId is falsy); the button
    // is disabled once an invoice already exists (see "Resend" below).
    setInvSaving(true); setInvError('');
    try {
      const amount = Number(invData.qty || 0) * Number(invData.rate || 0);
      const res = await api.post('/billing/sa/invoices', { orderRef: invData.orderRef, school: invData.school, schoolId: invData.schoolId ?? null, description: invData.description, qty: Number(invData.qty || 0), rate: Number(invData.rate || 0), amount, notes: invData.notes || '' });
      setInvExistingId(res.data.id); setInvData({ ...res.data });
      setToast(`Invoice ${res.data.id} sent to ${invData.school}`);
    } catch (e: any) {
      setInvError(e?.response?.data?.message || 'Save failed. Please try again.');
    } finally {
      setInvSaving(false);
    }
  };

  const saveInvEdit = async () => {
    if (!canInvoice || !invExistingId) return;
    setInvSaving(true); setInvError('');
    try {
      await api.patch(`/billing/sa/invoices/${invExistingId}`, { description: invData.description, qty: Number(invData.qty || 0), rate: Number(invData.rate || 0), school: invData.school, status: invData.status });
      setInvEditing(false);
    } catch (e: any) {
      setInvError(e?.response?.data?.message || 'Save failed. Please try again.');
    } finally {
      setInvSaving(false);
    }
  };

  // The order screen is where an eligible order's invoice is issued, so its number is looked up again on the way back.
  if (formOrder) return <OrderDetailEntry orderId={formOrder.id} trackerManaged={formOrder.trackerManaged} initialView={formOrder.quotation ? 'quotation' : undefined} onBack={() => { setFormOrder(null); void loadOrderInvoiceNumbers(); }} onChanged={() => { void load(); void loadOrderInvoiceNumbers(); }} />;
  return (
    <>
      <ModuleShell title="All orders" subtitle="All catalog orders across all schools" actions={canCreate ? <button className="ck-btn ck-btn-g" onClick={onNewOrder}><Plus size={15} strokeWidth={2} aria-hidden />New order request</button> : undefined}>
        <div className="ck-grid ck-grid-4 ck-block-gap">
          <Stat label="Total orders" value={stats?.totalOrders ?? 0} sub="Across all schools" pill="Live" tone="blue" />
          <Stat label="New requests" value={stats?.pendingApproval ?? 0} sub="Awaiting approval" pill="Needs review" tone="orange" />
          <Stat label="In progress" value={stats?.approved ?? 0} sub="Approved or processing" pill="Active" tone="green" />
          <Stat label="Order Value" value={`₹${formatMoney(Number(stats?.gmv || 0) / 100)}`} sub="Total platform order value" tone="blue" />
        </div>
        <div className="ck-form-card ck-block-gap">
          <div className="ck-form-body">
            <div className="ck-form-grid ck-fg-3">
              <Field label="Category">
                <select value={filter.cat} onChange={(e) => setFilter({ ...filter, cat: e.target.value })}>
                  <option value="">All</option>
                  {categoryOptions.map((cat) => <option key={cat} value={cat}>{categoryLabel(cat)}</option>)}
                </select>
              </Field>
              <Field label="Status">
                <select value={filter.status} onChange={(e) => setFilter({ ...filter, status: e.target.value })}>
                  <option value="">All</option>
                  {statusOptions.map((s) => <option key={s} value={s}>{getDisplayStatus(s)}</option>)}
                </select>
              </Field>
              <Field label="Search">
                <input type="search" value={filter.search} onChange={(e) => setFilter({ ...filter, search: e.target.value })} placeholder="Order number, school or old order ID" />
              </Field>
            </div>
          </div>
        </div>
        {truncated && (
          <Alert tone="warning">Showing the first {orders.length} orders — some older orders are not displayed. Refine the filters to narrow the list.</Alert>
        )}
        {orderInvoicesBeyondList && (
          <Alert tone="info">Invoice numbers are shown for the latest {orderInvoicesBeyondList.loaded} of {orderInvoicesBeyondList.total} order invoices. An older one may show Quotation instead, which still opens the order and its invoice.</Alert>
        )}
        <div className="ck-card">
          {loading ? <PanelMessage>Loading orders…</PanelMessage>
          : error ? (
            <Alert tone="danger" action={<button className="ck-btn ck-btn-ghost" onClick={() => void load(query)}>Retry</button>}>{error}</Alert>
          )
          : (
            <div className="ck-table-wrap"><table className="ck-table">
              <thead><tr><th>Order</th><th>School</th><th>Category</th><th className="ck-num">Amount</th><th>Status</th><th>Placed</th><th /></tr></thead>
              <tbody>
                {filtered.length === 0
                  ? <tr><td colSpan={7}><PanelMessage>{query ? `No orders match “${query}”.` : 'No orders found.'}</PanelMessage></td></tr>
                  : filtered.map((row: any) => (
                    <tr key={row.id}>
                      {/* description and title are not fields on a catalog order row; the secondary line is the CK
                          reference beneath an order number, never a repeat of the Category column. */}
                      <td><OrderCell id={row.id} orderNumber={row.orderNumber} /></td>
                      <td>{row.schoolName || row.school || '—'}</td>
                      <td className="ck-whole">{categoryLabel(row.category)}</td>
                      {/* A notebook on a workflow has no price until its quotation is accepted (QUOTED, with the agreed
                          total); other workflow items keep their quote (design D5). */}
                      <td className="ck-num">{row.trackerManaged === true && row.pricingStatus !== 'QUOTED' && (row.pricingStatus === 'NOT_APPLICABLE' || row.category === 'NOTEBOOKS') ? '—' : row.pricingStatus === 'PENDING_PRICING'
                        ? <span className="ck-muted">Pending pricing</span>
                        : `₹${formatMoney(Number(row.totalAmount ?? 0) / 100)}`}</td>
                      <td>{row.trackerManaged === true ? <WorkflowStepCell status={row.status} step={row.workflowStep} /> : <span className={`ck-status ${String(row.status).includes('DELIVER') ? 'sg' : String(row.status).includes('APPROV') || String(row.status).includes('PROGRESS') ? 'sb2' : 'sam'}`}>{getDisplayStatus(row.status)}</span>}</td>
                      <td className="ck-whole">{formatIsoDay(row.placedAt || row.createdAt)}</td>
                      <td><div className="ck-row-actions">
                        <button className="ck-btn ck-btn-ghost" onClick={() => Number(row.formVersion) === 2 ? setFormOrder({ id: row.id, trackerManaged: row.trackerManaged === true }) : void openDetail(row.id)}>View</button>
                        {Number(row.formVersion) !== 2 && (String(row.status).toUpperCase() === 'AWAITING_APPROVAL'
                          ? canUpdate && <button className="ck-btn ck-btn-g" onClick={() => acceptOrder(row.id)}>Accept</button>
                          : (
                            <>
                              {canFulfill && String(row.status).toUpperCase() === 'APPROVED' && (
                                <button className="ck-btn ck-btn-g" onClick={() => markDelivered(row.id)}>Mark delivered</button>
                              )}
                              {/* A legacy-form order has no quotation (its screen is the legacy detail), so whatever its
                                  category it keeps the manual invoice. */}
                              {canInvoice && <button className="ck-btn ck-btn-ghost" onClick={() => openInvoiceFromOrder(row.id, row.schoolName || row.school || '—', row.schoolId ?? null, row, row.orderNumber)}>Invoice</button>}
                            </>
                          ))}
                        {/* A form order of a quotation category is invoiced only from its accepted quotation: its number once
                            issued, else the way there; both open the order on its quotation. */}
                        {canReadInvoice && Number(row.formVersion) === 2 && isQuotationCategory(row.category) && (orderInvoiceNumbers[row.id]
                          ? <button className="ck-btn ck-btn-ghost" aria-label={`Invoice ${orderInvoiceNumbers[row.id]}`} onClick={() => setFormOrder({ id: row.id, trackerManaged: row.trackerManaged === true, quotation: true })}>{orderInvoiceNumbers[row.id]}</button>
                          : <button className="ck-btn ck-btn-ghost" onClick={() => setFormOrder({ id: row.id, trackerManaged: row.trackerManaged === true, quotation: true })}>Quotation</button>)}
                      </div></td>
                    </tr>
                  ))}
              </tbody>
            </table></div>
          )}
        </div>
      </ModuleShell>

      {detailOpen && (
        <div className="ck-modal-bg" onClick={() => setDetailOpen(false)}>
          <div className="ck-modal" role="dialog" aria-modal="true" aria-label="Order detail" onClick={(e) => e.stopPropagation()}>
            <div className="ck-modal-h">
              <div className="ck-modal-title">Order detail</div>
              <ModalCloseButton label="Close order details" onClick={() => setDetailOpen(false)} />
            </div>
            <div className="ck-modal-body">
              {detailLoading ? <div className="ts">Loading order…</div>
              : detailError ? <div className="ts">{detailError}</div>
              : !detailOrder ? <div className="ts">Record not found.</div>
              : (
                <>
                  <div className="ck-student-modal-info ck-block-gap">
                    {detailOrder.orderNumber && <Info label="Order number" value={orderLabel({ orderId: detailOrder.id, orderNumber: detailOrder.orderNumber }).headline} />}
                    <Info label="Order ID" value={String(detailOrder.id || '—')} />
                    <Info label="School" value={String(detailOrder.schoolName || detailOrder.school || '—')} />
                    <Info label="Category" value={String(detailOrder.category || '—')} />
                    <Info label="Amount" value={`₹${formatMoney(Number(detailOrder.totalAmount || 0) / 100)}`} />
                    <Info label="Delivery" value={String(detailOrder.estimatedDelivery || detailOrder.requiredByDate || '—')} />
                    <Info label="Status" value={getDisplayStatus(String(detailOrder.status || '—'))} />
                  </div>
                  {canUpdate && (
                    <div className="ck-form-card">
                      <div className="ck-form-head">Update status</div>
                      <div className="ck-form-body">
                        <Field label="Status">
                          <select value={newStatus} onChange={(e) => setNewStatus(e.target.value)}>
                            <option>AWAITING_APPROVAL</option>
                            <option>IN_PROGRESS</option>
                            <option>APPROVED</option>
                            <option>PROCESSING</option>
                            <option>DELIVERED</option>
                          </select>
                        </Field>
                      </div>
                    </div>
                  )}
                </>
              )}
            </div>
            <div className="ck-modal-foot">
              {/* Only a legacy-form order reaches this dialog (a form order opens its own screen), so it keeps the manual invoice. */}
              {canInvoice && <button className="ck-btn ck-btn-ghost" onClick={() => detailOrder && openInvoiceFromOrder(detailOrder.id, detailOrder.schoolName || '—', detailOrder.schoolId ?? null, detailOrder, detailOrder.orderNumber)}>Generate invoice</button>}
              {canUpdate && <button className="ck-btn ck-btn-g" disabled={statusSaving} onClick={saveStatus}>{statusSaving ? 'Saving…' : 'Update status'}</button>}
            </div>
          </div>
        </div>
      )}

      {invOpen && canReadInvoice && (
        <div className="ck-modal-bg" onClick={() => setInvOpen(false)}>
          <div className="ck-modal" role="dialog" aria-modal="true" aria-label="Invoice" onClick={(e) => e.stopPropagation()}>
            <div className="ck-modal-h">
              <div className="ck-modal-title">Invoice</div>
              <ModalCloseButton label="Close invoice" onClick={() => setInvOpen(false)} />
            </div>
            <div className="ck-modal-body">
              {invError && <Alert tone="danger">{invError}</Alert>}
              <div className="ck-form-grid ck-fg-2">
                <Field label="Invoice number"><input value={invExistingId || 'Draft'} disabled /></Field>
                <Field label="Bill to"><input value={invData.school || ''} disabled={!canInvoice || (!invEditing && !!invExistingId)} onChange={(e) => setInvData({ ...invData, school: e.target.value })} /></Field>
                <Field label="Order ref"><input value={invData.orderRef || ''} disabled={!canInvoice || (!invEditing && !!invExistingId)} onChange={(e) => setInvData({ ...invData, orderRef: e.target.value })} /></Field>
                <Field label="Description"><input value={invData.description || ''} disabled={!canInvoice || (!invEditing && !!invExistingId)} onChange={(e) => setInvData({ ...invData, description: e.target.value })} /></Field>
                <Field label="Qty">
                  <input type="number" min="1" value={invData.qty || 1} disabled={!canInvoice || (!invEditing && !!invExistingId)} onChange={(e) => { const qty = Number(e.target.value || 0); const rate = Number(invData.rate || 0); const amount = qty * rate; const gstAmount = gstOf(amount); setInvData({ ...invData, qty, amount, gstAmount, total: amount + gstAmount }); }} />
                </Field>
                <Field label="Rate (₹)">
                  <input type="number" min="0" value={invData.rate || 0} disabled={!canInvoice || (!invEditing && !!invExistingId)} onChange={(e) => { const rate = Number(e.target.value || 0); const qty = Number(invData.qty || 0); const amount = qty * rate; const gstAmount = gstOf(amount); setInvData({ ...invData, rate, amount, gstAmount, total: amount + gstAmount }); }} />
                </Field>
                <Field label="Status">
                  <select value={invData.status || 'Awaiting payment'} disabled={!canInvoice || (!invEditing && !!invExistingId)} onChange={(e) => setInvData({ ...invData, status: e.target.value })}>
                    <option>Awaiting payment</option>
                    <option>Paid</option>
                  </select>
                </Field>
                <Field label="Due date"><input type="date" value={invData.dueAt || ''} disabled={!canInvoice || (!invEditing && !!invExistingId)} onChange={(e) => setInvData({ ...invData, dueAt: e.target.value })} /></Field>
              </div>
              <InvoiceTotals subtotal={invData.amount} gst={invData.gstAmount} total={invData.total} />
            </div>
            <div className="ck-modal-foot">
              {canInvoice && invExistingId && !invEditing ? <button className="ck-btn ck-btn-ghost" onClick={() => setInvEditing(true)}>Edit invoice</button> : null}
              {canInvoice && invExistingId && invEditing ? <button className="ck-btn ck-btn-ghost" disabled={invSaving} onClick={saveInvEdit}>{invSaving ? 'Saving…' : 'Save changes'}</button> : null}
              {invExistingId
                ? null
                : canInvoice && <button className="ck-btn ck-btn-g" disabled={invSaving} onClick={sendInvoice}>{invSaving ? 'Sending…' : 'Send to school'}</button>}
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
