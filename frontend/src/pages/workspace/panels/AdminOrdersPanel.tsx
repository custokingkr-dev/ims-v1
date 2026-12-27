import Paginator from '../../../components/Paginator';
import { useState } from 'react';
import { ProductOrderDetail } from '../../../features/catalog/ProductOrderDetail';
import { ModuleShell, Stat } from '../ui';
import { formatMoney, prettyOrderStatus, orderItemsSummary } from '../utils';
import { schoolWorkflowStatus } from '../../../features/catalog/types';
import { orderLabel } from '../../../features/orders/shared/orderLabel';

// Supply order status → stage index mapping.
// DESIGN_APPROVAL / DESIGN_APPROVED_PROCESSING are mid-review sub-states.
// An order an order workflow runs never passes through these stages; its row shows only Processing or Delivered
// (design D5). The step codes stay mapped for any row that arrives without its trackerManaged flag.
const ORDER_STAGES = [
  { label: 'Draft',       statuses: ['DRAFT'] },
  { label: 'Submitted',   statuses: ['SUBMITTED', 'AWAITING_APPROVAL'] },
  { label: 'Approval',    statuses: ['DESIGN_APPROVAL', 'DESIGN_APPROVED_PROCESSING', 'APPROVED'] },
  { label: 'Processing',  statuses: ['PROCESSING', 'ORDER_DETAILS', 'DESIGNING_ACTIVITY', 'QUOTATION_BILLING', 'HEAD_APPROVAL', 'CDR_CONVERSION', 'PRODUCTION_PLANNING', 'BOARD_PROCUREMENT', 'PRINTING_PRESS', 'PRE_PRINT_QUALITY_GATE', 'PRE_PRINT_QUALITY_CHECK', 'FACTORY_HANDOVER', 'PRODUCTION_FOLLOW_UP', 'VALIDATION_COUNT', 'FINAL_APPROVAL', 'DELIVERY_INVOICING'] },
  { label: 'Delivered',   statuses: ['DELIVERED', 'FULFILLED', 'COMPLETED'] },
] as const;

function resolveStageIdx(status: string): number {
  const upper = status.toUpperCase();
  return ORDER_STAGES.findIndex((s) => (s.statuses as readonly string[]).includes(upper));
}

function orderStatusClass(status: string): string {
  if (['DELIVERED', 'FULFILLED', 'COMPLETED'].includes(status)) return 'spaid';
  if (status === 'APPROVED' || status === 'CUSTOKING_APPROVED') return 'sapproved';
  if (status === 'PROCESSING') return 'spending';
  if (status.includes('DESIGN')) return 'spartial';
  if (['SUBMITTED', 'AWAITING_APPROVAL'].includes(status)) return 'sneutral';
  return 'sneutral'; // DRAFT, etc.
}

/** A school sees where its workflow order is only as Processing or Delivered (design D5), never the internal step. */
function SchoolWorkflowStatus({ status }: { status: string }) {
  return (
    <div>
      <div className="ts">Order status</div>
      <div className="tb">{schoolWorkflowStatus(status)}</div>
    </div>
  );
}

function OrderWorkflowBanner({ status }: { status: string }) {
  const currentIdx = resolveStageIdx(status);
  return (
    <div style={{ display: 'flex', alignItems: 'center', gap: 0, padding: '10px 0', marginBottom: 4 }}>
      {ORDER_STAGES.map((stage, i) => {
        const done = currentIdx > i;
        const active = currentIdx === i;
        return (
          <div key={stage.label} style={{ display: 'flex', alignItems: 'center', flex: i < ORDER_STAGES.length - 1 ? '1' : 'none' }}>
            <div style={{ display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 3 }}>
              <div style={{
                width: 20, height: 20, borderRadius: '50%', flexShrink: 0,
                background: done ? 'var(--g)' : active ? 'var(--b)' : 'var(--border2)',
                display: 'flex', alignItems: 'center', justifyContent: 'center',
                fontSize: 9, color: done || active ? 'var(--ck-text-inverse)' : 'var(--ink3)', fontWeight: 700,
              }}>
                {done ? '✓' : i + 1}
              </div>
              <div style={{ fontSize: 9.5, fontWeight: active ? 700 : 500, color: done ? 'var(--g)' : active ? 'var(--b)' : 'var(--ink3)', whiteSpace: 'nowrap' }}>
                {stage.label}
              </div>
            </div>
            {i < ORDER_STAGES.length - 1 && (
              <div style={{ flex: 1, height: 2, background: done ? 'var(--g)' : 'var(--border2)', margin: '0 3px', marginBottom: 14 }} />
            )}
          </div>
        );
      })}
    </div>
  );
}

interface Props {
  orders: any[];
  stats: any;
  loading: boolean;
  notice: { type: string; msg: string } | null;
  page?: number;
  totalPages?: number;
  onPageChange?: (page: number) => void;
  onNewOrder: () => void;
  onMarkDesignApproved: (id: string) => void;
  onReorder: (row: any) => void;
}

export function AdminOrdersPanel({
  orders, stats, loading, notice,
  page = 0, totalPages = 1, onPageChange,
  onNewOrder, onMarkDesignApproved, onReorder,
}: Props) {
  const [selectedOrder, setSelectedOrder] = useState<string | null>(null);
  if (selectedOrder) return <ProductOrderDetail orderId={selectedOrder} onBack={() => setSelectedOrder(null)} onChanged={() => onPageChange?.(page)} />;
  return (
    <ModuleShell
      title="School Orders"
      subtitle="All supply orders from Custoking — track, reorder, download invoices"
      actions={<button className="ck-btn ck-btn-g" onClick={onNewOrder}>+ New order</button>}
    >
      {notice && (
        <div className={`ck-alert ${notice.type === 'error' ? 'ck-alert-re' : 'ck-alert-g'}`} style={{ marginBottom: 16 }}>
          <span>{notice.type === 'error' ? '✕' : '✓'}</span>
          <div>{notice.msg}</div>
        </div>
      )}
      <div className="ck-grid ck-grid-4" style={{ marginBottom: 16 }}>
        <Stat label="Active orders" value={stats?.activeOrders ?? 0} sub="Awaiting, processing, transit" pill="Live" tone="blue" />
        <Stat label="Term spend" value={`₹${formatMoney(Number(stats?.termSpend || 0) / 100)}`} sub="Placed this term" tone="green" />
        <Stat label="Active services" value={stats?.activeServices ?? 0} sub="Running contracts" pill="Service" tone="blue" />
        <Stat label="Delivered" value={stats?.deliveredCount ?? 0} sub="Completed orders" pill="Closed" tone="orange" />
      </div>
      <div className="ck-card">
        {loading ? (
          <table className="ck-table">
            <thead>
              <tr><th>Order</th><th>Category</th><th>Items</th><th className="col-money">Amount</th><th>Workflow</th><th>Status</th><th>Date</th><th /></tr>
            </thead>
            <tbody>
              {[1,2,3,4,5].map(i => (
                <tr key={i} style={{ animationDelay: `${(i-1)*60}ms` }}>
                  <td><div className="ck-skeleton ck-skeleton-text" style={{ marginBottom: 4 }} /><div className="ck-skeleton ck-skeleton-text" style={{ width: '60%' }} /></td>
                  <td><div className="ck-skeleton ck-skeleton-text" /></td>
                  <td><div className="ck-skeleton ck-skeleton-text" style={{ width: 30 }} /></td>
                  <td><div className="ck-skeleton ck-skeleton-text" style={{ width: 60 }} /></td>
                  <td><div className="ck-skeleton" style={{ height: 20, borderRadius: 4 }} /></td>
                  <td><div className="ck-skeleton ck-skeleton-badge" /></td>
                  <td><div className="ck-skeleton ck-skeleton-text" style={{ width: 80 }} /></td>
                  <td />
                </tr>
              ))}
            </tbody>
          </table>
        ) : (
          <table className="ck-table">
            <thead>
              <tr><th>Order</th><th>Category</th><th>Items</th><th className="col-money">Amount</th><th>Workflow</th><th>Status</th><th>Date</th><th /></tr>
            </thead>
            <tbody>
              {orders.length === 0 ? (
                <tr>
                  <td colSpan={8}>
                    <div style={{ padding: '40px 20px', textAlign: 'center' }}>
                      <div style={{ fontSize: 32, marginBottom: 12 }}>📦</div>
                      <div style={{ fontWeight: 600, marginBottom: 4 }}>No orders yet</div>
                      <div style={{ fontSize: 13, color: 'var(--ink3)' }}>Place your first order to see it here</div>
                    </div>
                  </td>
                </tr>
              ) : orders.map((row: any, i: number) => {
                const status = String(row.status).toUpperCase();
                // A notebook order on the tracker carries no price until its quotation is accepted, which marks it QUOTED
                // with the agreed total; one placed before the tracker keeps its quote (D1). Other workflow items keep their
                // quote (D5), so only an unpriced workflow order hides its amount.
                const onTracker = row.trackerManaged === true;
                const unpriced = onTracker && row.pricingStatus !== 'QUOTED' && (row.pricingStatus === 'NOT_APPLICABLE' || row.category === 'NOTEBOOKS');
                const label = orderLabel({ orderId: String(row.id || row.code), orderNumber: row.orderNumber });
                return (
                  <tr key={i}>
                    <td><div className="tb">{label.headline}</div><div className="ts">{label.reference ?? (row.description || row.title || row.category)}</div></td>
                    <td>{row.category}</td>
                    <td>{orderItemsSummary(row.orderData) || row.items || '—'}</td>
                    <td className="col-money">{unpriced ? '—' : row.pricingStatus === 'PENDING_PRICING' ? 'Pending pricing' : `₹${formatMoney(Number(row.totalAmount ?? row.amount ?? 0) / 100)}`}</td>
                    <td style={{ minWidth: 200 }}>
                      {onTracker ? <SchoolWorkflowStatus status={row.status} /> : <OrderWorkflowBanner status={status} />}
                    </td>
                    <td>
                      {onTracker
                        ? <span className={`ck-status ${status === 'COMPLETED' ? 'spaid' : 'spending'}`}>{schoolWorkflowStatus(row.status)}</span>
                        : <span className={`ck-status ${orderStatusClass(status)}`}>{prettyOrderStatus(row.status)}</span>}
                    </td>
                    <td>{row.placedAt || row.date || '—'}</td>
                    <td>
                      {Number(row.formVersion) === 2 ? <button className="ck-btn ck-btn-ghost" onClick={() => setSelectedOrder(row.id)}>{status === 'DRAFT' ? 'Edit draft' : 'View order'}</button> : status === 'DESIGN_APPROVAL'
                        ? <button className="ck-btn ck-btn-ghost" onClick={() => onMarkDesignApproved(row.id)}>Mark design approved</button>
                        : <button className="ck-btn ck-btn-ghost" onClick={() => onReorder(row)}>Reorder</button>
                      }
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        )}
      </div>

      {onPageChange && (
        <Paginator page={page} totalPages={totalPages} onPageChange={onPageChange} />
      )}
    </ModuleShell>
  );
}
