import { ModuleShell, PanelMessage, Stat, Field } from '../ui';
import { RefreshCw } from 'lucide-react';
import { formatIsoDay, formatMoney } from '../utils';
import { useState } from 'react';
import { ProductOrderDetail } from '../../../features/catalog/ProductOrderDetail';
import { useCategoryLabel } from '../../../features/catalog/useCategoryLabel';
import { orderHeadline, orderLabel } from '../../../features/orders/shared/orderLabel';
import { useAuth } from '../../../contexts/AuthContext';
import { usePermissions } from '../../../hooks/usePermissions';
import { isPlatformRole } from '../../../types/auth';
import { Modal } from '../../../components/Modal';
import { Alert } from '../../../shared/components/Alert';

interface Props {
  orders: any[];
  loading: boolean;
  notice: { type: string; msg: string } | null;
  savingId: string;
  rejectModalOrderId: string | null;
  rejectReason: string;
  onRefresh: () => void;
  onApprove: (id: string) => void;
  onOpenRejectModal: (id: string) => void;
  onCloseRejectModal: () => void;
  onSetRejectReason: (reason: string) => void;
  onReject: () => void;
}

export function SaOrderApprovalsPanel({
  orders, loading, notice, savingId,
  rejectModalOrderId, rejectReason,
  onRefresh, onApprove, onOpenRejectModal, onCloseRejectModal, onSetRejectReason, onReject,
}: Props) {
  const { user } = useAuth();
  const { can } = usePermissions();
  const canApprove = isPlatformRole(user?.role) && can('order:approve');
  const canReject = isPlatformRole(user?.role) && (can('order:reject') || can('order:approve'));
  const [selectedOrder, setSelectedOrder] = useState<string | null>(null);
  const categoryLabel = useCategoryLabel();
  if (selectedOrder) return <ProductOrderDetail orderId={selectedOrder} onBack={() => setSelectedOrder(null)} onChanged={onRefresh} />;
  return (
    <ModuleShell
      title="Supply order approvals"
      subtitle="Review submitted orders, quotations and approval prerequisites"
      actions={<button className="ck-btn ck-btn-ghost" onClick={onRefresh}><RefreshCw size={15} strokeWidth={2} aria-hidden />Refresh</button>}
    >
      {notice && (
        <Alert tone={notice.type === 'error' ? 'danger' : 'success'}>{notice.msg}</Alert>
      )}
      <div className="ck-stats ck-s4 ck-block-gap">
        <Stat
          label="Awaiting approval"
          value={orders.length}
          sub="Orders ready for pricing and final review"
          pill={orders.length > 0 ? 'Action needed' : 'All clear'}
          tone={orders.length > 0 ? 'orange' : 'green'}
        />
      </div>
      <div className="ck-card">
        {loading ? (
          <PanelMessage>Loading orders…</PanelMessage>
        ) : orders.length === 0 ? (
          <PanelMessage>No orders awaiting final approval.</PanelMessage>
        ) : (
          <div className="ck-table-wrap"><table className="ck-table">
            <thead>
              <tr>
                <th>Order</th><th>School</th><th>Category</th>
                <th className="ck-num">Amount</th><th>Placed on</th><th className="ck-actions-col">Actions</th>
              </tr>
            </thead>
            <tbody>
              {orders.map((row: any) => {
                const label = orderLabel({ orderId: row.id, orderNumber: row.orderNumber });
                return (
                <tr key={row.id}>
                  {/* The Description column repeated the Category verbatim: the order row carries no
                      description, title or items field, so the whole column could only ever echo its
                      neighbour. An order awaiting pricing also has no placedAt, and falling through to
                      an em dash hid how long it had been waiting; createdAt is always present. */}
                  <td>
                    {/* The order number heads the row with "Ref CK-…" beneath (design D14); an unnumbered order shows its id. */}
                    <div className="tb">{label.headline}</div>
                    {label.reference ? <div className="ts">{label.reference}</div> : null}
                    {row.estimatedDelivery ? <div className="ts">{row.estimatedDelivery}</div> : null}
                  </td>
                  {/* A school name is not an atomic value: as a no-wrap .tb a long name pushed the actions out of the card. */}
                  <td>{row.schoolName}</td>
                  <td className="ck-whole">{categoryLabel(row.category)}</td>
                  <td className="ck-num">{row.pricingStatus === 'PENDING_PRICING'
                    ? <span className="ck-muted">Pending pricing</span>
                    : <span className="tb">{`₹${formatMoney(Number(row.totalAmount ?? 0) / 100)}`}</span>}</td>
                  <td className="ck-whole ck-muted">{formatIsoDay(row.placedAt || row.createdAt)}</td>
                  <td>
                    <div className="ck-row-actions">
                      {Number(row.formVersion) === 2 ? <button className="ck-btn ck-btn-g" onClick={() => setSelectedOrder(row.id)}>Review order</button> : canApprove && <button className="ck-btn ck-btn-g" disabled={savingId === row.id} onClick={() => canApprove && onApprove(row.id)}>
                        {savingId === row.id ? 'Saving…' : 'Approve'}
                      </button>}
                      {canReject && <button className="ck-btn ck-btn-ghost" disabled={savingId === row.id} onClick={() => onOpenRejectModal(row.id)}>
                        Return
                      </button>}
                    </div>
                  </td>
                </tr>
                );
              })}
            </tbody>
          </table></div>
        )}
      </div>

      {rejectModalOrderId && canReject && (
        <Modal
          title="Return order for revision"
          onClose={onCloseRejectModal}
          footer={<>
            <button className="ck-btn ck-btn-ghost" onClick={onCloseRejectModal}>Cancel</button>
            {/* Approve and Return are opposite outcomes and wore the same green. */}
            <button className="ck-btn ck-btn-re" disabled={savingId === rejectModalOrderId} onClick={onReject}>
              {savingId === rejectModalOrderId ? 'Returning…' : 'Return to admin'}
            </button>
          </>}
        >
          <p className="ck-modal-lead">
            Order <strong>{orderHeadline({ orderId: rejectModalOrderId, orderNumber: orders.find((row: any) => row.id === rejectModalOrderId)?.orderNumber })}</strong> will be returned for revision and the admin will be notified.
          </p>
          {/* The label was a bare <label> beside the textarea, so the field had no accessible name. */}
          <Field label="Reason for returning (shown to school admin)">
            <textarea
              value={rejectReason}
              onChange={e => onSetRejectReason(e.target.value)}
              placeholder="e.g. Budget exceeded, missing specification details, please revise quantity…"
              rows={3}
            />
          </Field>
        </Modal>
      )}
    </ModuleShell>
  );
}
