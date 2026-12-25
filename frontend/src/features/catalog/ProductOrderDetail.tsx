import { catalogClient } from '../../services/catalogApi';
import { useEffect, useId, useRef, useState } from 'react';
import { Link, useInRouterContext } from 'react-router-dom';
import { ArrowLeft, ArrowRight, Check, RefreshCw, Save, Truck } from 'lucide-react';
import api from '../../services/api';
import { usePermissions } from '../../hooks/usePermissions';
import { useAuth } from '../../contexts/AuthContext';
import { formatMoney, prettyOrderStatus } from '../../pages/workspace/utils';
import { errorMessage, getFormOrder } from './api';
import { ProductFormBuilder } from './ProductFormBuilder';
import { OrderAssetField } from './OrderAssetField';
import { orderLabel } from '../orders/shared/orderLabel';
import {
  schoolWorkflowStatus, selectionCodes, selectionLabel, selectionSpec, workflowStepText, type AssetKind, type FormOrderDetail,
} from './types';
import { matches } from './productFormRules';
import { QuotationPanel } from './quotation/QuotationPanel';
import { isQuotationCategory } from './quotation/api';
import './product-form.css';

/** The deep link to an order's workflow screen (design section 4.1); inside the app it navigates without a reload. */
function OrderWorkflowLink({ orderId, onOpenWorkflow }: { orderId: string; onOpenWorkflow?: () => void }) {
  const inRouter = useInRouterContext();
  const search = `?panel=nb-work&order=${encodeURIComponent(orderId)}`;
  const content = <>Open order workflow <ArrowRight size={16} aria-hidden="true" /></>;
  if (onOpenWorkflow) return <button type="button" className="ck-btn ck-btn-g" onClick={onOpenWorkflow}>{content}</button>;
  return inRouter
    ? <Link className="ck-btn ck-btn-g" to={{ search }}>{content}</Link>
    : <a className="ck-btn ck-btn-g" href={search}>{content}</a>;
}

/**
 * `onTrackerManaged` is called whenever the loaded order says an order workflow runs it, so a host that opened this screen
 * from a stale list row (an order placed after the list loaded, or placed here) can open the workflow instead.
 */
export function ProductOrderDetail({ orderId, onBack, onChanged, onTrackerManaged, onOpenWorkflow }: {
  orderId: string; onBack: () => void; onChanged?: () => void; onTrackerManaged?: () => void; onOpenWorkflow?: () => void;
}) {
  const { can } = usePermissions();
  const { user } = useAuth();
  const superadmin = user?.role === 'SUPERADMIN' || user?.role === 'OPERATOR_SUPERADMIN';
  const canOperate = superadmin || user?.role === 'OPERATIONS';
  const [detail, setDetail] = useState<FormOrderDetail | null>(null);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [prices, setPrices] = useState<Record<number, string>>({});
  const [gst, setGst] = useState('0');
  const workflowHeadingId = useId();
  const reportTracker = useRef(onTrackerManaged);
  reportTracker.current = onTrackerManaged;
  useEffect(() => { if (detail?.order.trackerManaged === true) reportTracker.current?.(); }, [detail?.order.trackerManaged]);
  const load = async () => {
    const next = await getFormOrder(orderId); setDetail(next);
    setPrices(Object.fromEntries(next.lines.map((line) => [line.id, line.unitPricePaise === null ? '' : String(line.unitPricePaise / 100)])));
    setGst(String(Number(next.order.gst || 0) / 100)); return next;
  };
  useEffect(() => {
    let active = true; setLoading(true); setError('');
    getFormOrder(orderId).then((next) => { if (active) { setDetail(next); setPrices(Object.fromEntries(next.lines.map((line) => [line.id, line.unitPricePaise === null ? '' : String(line.unitPricePaise / 100)]))); setGst(String(Number(next.order.gst || 0) / 100)); } })
      .catch((e: unknown) => { if (active) setError(errorMessage(e)); }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [orderId]);
  const mutate = async (operation: () => Promise<unknown>, message: string) => {
    setBusy(true); setError(''); setNotice('');
    try { await operation(); await load(); setNotice(message); onChanged?.(); }
    catch (e) { setError(errorMessage(e)); try { await load(); } catch { /* Keep the visible details during a network failure. */ } }
    finally { setBusy(false); }
  };
  const upload = (kind: AssetKind, file?: File) => {
    if (!file) return;
    const form = new FormData(); form.append('file', file); form.append('assetKind', kind);
    void mutate(() => api.post(`/supply/orders/${orderId}/assets`, form), 'Attachment saved.');
  };
  const status = String(detail?.order.status || '').toUpperCase();
  const customization = detail ? selectionCodes(detail.orderSelections).CUSTOMIZATION : '';
  const currentAssets = detail?.assets.filter((a) => !a.supersededAt) || [];
  const design = currentAssets.find((asset) => asset.assetKind === 'DESIGN');
  const designApproved = customization !== 'CUSTOMIZED' || (!!detail?.approvedDesignAssetId && detail.approvedDesignAssetId === design?.id);
  // An order an order workflow runs is never design-approved, approved or delivered from this screen: the workflow owns
  // those steps. One placed before its workflow existed keeps this flow to the end (owner decision D1).
  const onTracker = detail?.order.trackerManaged === true;
  // Design D5: a notebook on a workflow is never priced; every other workflow item keeps its quote as a commercial record,
  // which superadmin may still save until the workflow completes.
  const unpriced = onTracker && (detail?.pricingStatus === 'NOT_APPLICABLE' || detail?.formDefinition.category.code === 'NOTEBOOKS');
  const quoted = !unpriced && detail?.pricingStatus === 'QUOTED';
  const final = ['APPROVED', 'CUSTOKING_APPROVED', 'DELIVERED', 'FULFILLED', 'CANCELLED', 'COMPLETED'].includes(status);
  // Quotation & Billing: the six quotation categories are priced by the quotation panel, whose acceptance marks the order
  // QUOTED; the per-line quote, its price columns and its pricing badge serve every other category, unchanged.
  const quotationCategory = isQuotationCategory(detail?.formDefinition.category.code);
  const canQuote = !quotationCategory && !unpriced && superadmin && can('catalog:quote') && status !== 'DRAFT' && !final;
  const showPrices = !quotationCategory && (canQuote || quoted);
  const [quotationStatus, setQuotationStatus] = useState<string | null>(null);
  // An order the old quote already priced has no quotation to call accepted, so the label follows the quotation itself.
  const quotationAccepted = quotationStatus === 'ACCEPTED' || quotationStatus === 'INVOICED';
  const quotationChanged = () => { load().catch(() => undefined); onChanged?.(); };
  // The server refuses quotation writes on a DRAFT or CANCELLED order (CatalogOrderQuotationService.writable); a draft shows its
  // form instead of this screen, so only a cancelled order reaches the panel locked.
  const quotationLock = status === 'CANCELLED' ? 'This order is cancelled, so its quotation can no longer change.' : undefined;
  const label = orderLabel({ orderId, orderNumber: detail?.order.orderNumber });
  const workflowStep = detail ? workflowStepText(status, detail.order.workflowStep, prettyOrderStatus) : null;
  // Staff see the workflow's step; a school sees only Processing or Delivered (design D5).
  const statusText = !onTracker ? prettyOrderStatus(status) : canOperate ? workflowStep?.stage ?? '' : schoolWorkflowStatus(status);
  const waitingDesign = !onTracker && status === 'DESIGN_APPROVAL';
  const readyForApproval = !onTracker && ['DESIGN_APPROVED_PROCESSING', 'PROCESSING', 'IN_PROGRESS', 'AWAITING_APPROVAL'].includes(status);
  // Spec v4: a notebook order on the tracker leaves the delivery flow (its delivery proof is tracker step 12), so the school is
  // never asked for a pre-delivery photo. An order placed before the tracker keeps the requirement and its upload (D1).
  const assetKinds: AssetKind[] = onTracker ? ['DESIGN'] : ['DESIGN', 'PRE_DELIVERY_PHOTO'];
  const missingDeliveryAsset = detail?.formDefinition.rules.some((rule) => rule.active !== false && rule.ruleType === 'REQUIRE_ASSET' && rule.params.stage === 'BEFORE_DELIVERY' && detail.lines.some((line) => matches(rule.matchOptions, { ...selectionCodes(line.optionSelections), ...selectionCodes(detail.orderSelections) })) && !currentAssets.some((asset) => asset.assetKind === rule.params.assetKind));
  const pricing = (paise: number) => `Rs. ${formatMoney(Number(paise || 0) / 100)}`;
  const paged = detail?.formDefinition.category.paged !== false;
  const lineGroups = detail?.formDefinition.groups.filter((group) => group.active && group.scope === 'LINE') || [];
  const orderGroups = detail?.formDefinition.groups.filter((group) => group.active && group.scope === 'ORDER') || [];
  const externalUrl = (value: string) => {
    try {
      const url = new URL(value);
      return url.protocol === 'https:' ? url.href : null;
    } catch { return null; }
  };
  return <div className="ck-content"><div className="ck-product-detail ck-product-form">
    <div className="ck-product-section-head"><button className="ck-btn ck-btn-ghost" onClick={onBack} disabled={busy}><ArrowLeft size={16} />Back to orders</button><button className="ck-btn ck-btn-ghost ck-product-icon" title="Refresh order" aria-label="Refresh order" disabled={busy} onClick={() => void mutate(async () => undefined, '')}><RefreshCw size={16} /></button></div>
    <div className="ck-product-section-head"><div><h1 className="ck-page-title">{detail?.order.orderNumber ? label.headline : `Order ${orderId}`}</h1>
      {label.reference && detail?.order.orderNumber && <p className="ck-product-muted ck-product-order-ref">{label.reference}</p>}</div>
      {detail && <span className="ck-status">{statusText}</span>}</div>
    {error && <div className="ck-alert ck-alert-re" role="alert">{error}</div>}
    {notice && <div className="ck-alert ck-alert-g" role="status">{notice}</div>}
    {loading ? <p role="status">Loading order...</p> : detail && (status === 'DRAFT' ? <ProductFormBuilder key={`${orderId}-${detail.version}`} definition={detail.formDefinition} initialOrder={detail} onSaved={(next, placed) => { setDetail(next); onChanged?.(); if (placed) void load(); }} /> : <>
      <div className="ck-product-section-head"><h2>{detail.formDefinition.category.label}</h2>{!unpriced && !quotationCategory && <span className={`ck-status ${quoted ? 'sg' : 'sam'}`}>{quoted ? 'Quoted' : 'Pending pricing'}</span>}</div>
      <p>{selectionLabel(detail.orderSelections, 'CUSTOMIZATION')}{detail.order.requiredByDate ? ` | Required by ${detail.order.requiredByDate}` : ''}</p>
      {orderGroups.some((group) => selectionLabel(detail.orderSelections, group.code)) && <dl className="ck-product-order-meta">
        {orderGroups.map((group) => {
          const value = selectionLabel(detail.orderSelections, group.code);
          if (!value) return null;
          const href = group.code.endsWith('_LINK') || group.code.endsWith('_URL') ? externalUrl(value) : null;
          return <div key={group.code}><dt>{group.label}</dt><dd>{href
            ? <a href={href} target="_blank" rel="noopener noreferrer">{value}</a>
            : value}</dd></div>;
        })}
      </dl>}
      {!onTracker && <p className="ck-product-muted">{customization !== 'CUSTOMIZED' ? 'No design approval required' : designApproved ? 'Design approval completed' : 'Design approval pending'}</p>}
      <div className="ck-product-table-scroll"><table className="ck-product-order-lines"><thead><tr>
        {paged ? <><th scope="col">Size</th><th scope="col">Ruling</th></> : lineGroups.map((group) => <th scope="col" key={group.code}>{group.label}</th>)}
        <th scope="col">{paged ? 'Books' : 'Quantity'}</th>{paged && <th scope="col">Printed pages</th>}{showPrices && <><th scope="col">Unit price (Rs.)</th><th scope="col">Line total</th></>}</tr></thead><tbody>
        {detail.lines.map((line) => <tr key={line.id} aria-label={`Order sub item ${line.lineNo}`}>
          {paged ? <><td data-label={`Sub Item ${line.lineNo} - Size`}><span className="ck-product-sub-item">Sub Item {line.lineNo}</span>{selectionLabel(line.optionSelections, 'SIZE')}<div className="ck-product-muted">{selectionSpec(line.optionSelections, 'SIZE')}</div></td><td data-label="Ruling">{selectionLabel(line.optionSelections, 'RULING')}</td></> : lineGroups.map((group, index) => <td key={group.code} data-label={group.label}>{index === 0 && <span className="ck-product-sub-item">Sub Item {line.lineNo}</span>}{selectionLabel(line.optionSelections, group.code) || String(line.attributes?.[group.code] ?? '')}<div className="ck-product-muted">{selectionSpec(line.optionSelections, group.code)}</div></td>)}
          <td data-label={paged ? 'Books' : 'Quantity'}>{line.bookCount}</td>{paged && <td data-label="Printed pages">{line.pageCount}{line.requestedPageCount !== line.pageCount && <div className="ck-product-muted">Requested {line.requestedPageCount}</div>}</td>}{showPrices && <><td data-label="Unit price (Rs.)">{canQuote ? <input aria-label={`Unit price for sub item ${line.lineNo}`} type="number" min="0" step="0.01" value={prices[line.id] ?? ''} disabled={busy} onChange={(event) => setPrices((current) => ({ ...current, [line.id]: event.target.value }))} /> : pricing(line.unitPricePaise || 0)}</td><td data-label="Line total">{line.lineTotalPaise === null ? 'Pending pricing' : pricing(line.lineTotalPaise)}</td></>}</tr>)}
      </tbody></table></div>
      {showPrices && <div className="ck-product-totals"><div><span>Subtotal</span><strong>{quoted ? pricing(detail.order.subtotal) : 'Pending pricing'}</strong></div><div><span>GST amount (Rs.)</span>{canQuote ? <label className="field"><input aria-label="GST amount in rupees" type="number" min="0" step="0.01" value={gst} disabled={busy} onChange={(event) => setGst(event.target.value)} /></label> : <strong>{pricing(detail.order.gst)}</strong>}</div><div><strong>Total</strong><strong>{quoted ? pricing(detail.order.totalAmount) : 'Pending pricing'}</strong></div>
        {canQuote && <button className="ck-btn ck-btn-g" disabled={busy} onClick={() => {
          if (detail.lines.some((line) => !prices[line.id]?.trim() || !Number.isFinite(Number(prices[line.id])) || Number(prices[line.id]) < 0) || !gst.trim() || !Number.isFinite(Number(gst)) || Number(gst) < 0) { setError('Enter a non-negative price for every line and a GST amount.'); return; }
          void mutate(() => api.put(`/supply/orders/${orderId}/quote`, { version: detail.version, lines: detail.lines.map((line) => ({ id: line.id, unitPricePaise: Math.round(Number(prices[line.id]) * 100) })), gstPaise: Math.round(Number(gst) * 100) }), 'Quote saved.');
        }}><Save size={16} />Save quote</button>}
      </div>}
      {quotationCategory && <QuotationPanel orderId={orderId} categoryCode={detail.formDefinition.category.code} onChanged={quotationChanged} onStatus={setQuotationStatus} orderLockedReason={quotationLock} />}
      <div className="ck-product-assets">{assetKinds.filter((kind) => currentAssets.some((asset) => asset.assetKind === kind) || detail.formDefinition.rules.some((rule) => rule.active !== false && rule.ruleType === 'REQUIRE_ASSET' && rule.params.assetKind === kind && detail.lines.some((line) => matches(rule.matchOptions, { ...selectionCodes(line.optionSelections), ...selectionCodes(detail.orderSelections) })))).map((kind) => <OrderAssetField assetKind={kind} key={kind} label={kind === 'DESIGN' ? 'Design artwork' : 'Pre-delivery photo'} requirement={kind === 'DESIGN' ? 'Approved artwork stays with this order' : 'Required before delivery'} orderId={orderId} asset={currentAssets.find((asset) => asset.assetKind === kind)} disabled={busy} onFile={can('order:update') && !['DELIVERED', 'FULFILLED', 'CANCELLED'].includes(status) && (kind !== 'DESIGN' || waitingDesign) ? (file) => upload(kind, file) : undefined} />)}</div>
      {detail.order.notes && <p>{detail.order.notes}</p>}
      <div className="ck-product-actions">
        {canOperate && waitingDesign && can('order:update') && <button className="ck-btn ck-btn-ghost" disabled={busy || !design} onClick={() => void mutate(() => api.post(`/catalog/orders/${orderId}/design-approved`, { assetId: design?.id }), 'Design approved.')}><Check size={16} />Approve design</button>}
        {superadmin && can('order:approve') && readyForApproval && <><span className="ck-product-muted">{quotationCategory ? quoted ? quotationAccepted ? 'Quotation accepted' : 'Pricing complete' : 'Accepted quotation required before approval' : quoted ? 'Pricing complete' : 'Quote required before approval'}{customization === 'CUSTOMIZED' ? designApproved ? ' | Design approval completed' : ' | Design approval required' : ''}</span><button className="ck-btn ck-btn-g" disabled={busy || !quoted || !designApproved} onClick={() => void mutate(() => api.post(`/catalog/orders/${orderId}/superadmin-approve`), 'Order approved.')}><Check size={16} />Approve order</button></>}
        {!onTracker && canOperate && (can('order:fulfill') || can('order:update')) && ['APPROVED', 'CUSTOKING_APPROVED'].includes(status) && <>{missingDeliveryAsset && <span className="ck-product-muted">Pre-delivery photo required</span>}<button className="ck-btn ck-btn-g" disabled={busy || missingDeliveryAsset} onClick={() => void mutate(() => catalogClient.markDelivered({ id: orderId }), 'Order marked delivered.')}><Truck size={16} />Mark delivered</button></>}
      </div>
      {/* Design D4: the free-text production workflow is retired; staff work a workflow order on its own screen. */}
      {onTracker && canOperate && workflowStep && <section className="ck-order-workflow-link" aria-labelledby={workflowHeadingId}>
        <div>
          <h2 id={workflowHeadingId}>Order workflow</h2>
          <p className="ck-product-muted">{[workflowStep.stage, workflowStep.progress].filter(Boolean).join(' · ')}</p>
        </div>
        <OrderWorkflowLink orderId={orderId} onOpenWorkflow={onOpenWorkflow} />
      </section>}
    </>)}
  </div></div>;
}
