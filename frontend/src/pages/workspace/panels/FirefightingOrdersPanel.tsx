import { useEffect, useState } from 'react';
import { CircleAlert, CircleCheck } from 'lucide-react';
import api from '../../../services/api';
import { ModuleShell, PanelMessage, Field } from '../ui';
import { formatMoney } from '../utils';
import type { FirefightingRequest } from '../../../types/workspace';
import { getDisplayStatus } from '../../../shared/display/status';
import { markFirefightingVendorPaid } from '../../../api/dashboardCommandCenterApi';
import { formatFfDate } from './ffUtils';
import { FfTimelineModal, useFfTimeline } from './FfTimelineModal';
import { useAuth } from '../../../contexts/AuthContext';
import { usePermissions } from '../../../hooks/usePermissions';
import { Alert } from '../../../shared/components/Alert';
import { Modal } from '../../../components/Modal';

interface Props {
  isSuperAdmin: boolean;
  onRefresh: () => Promise<void>;
}

export function FirefightingOrdersPanel({ isSuperAdmin, onRefresh }: Props) {
  const { user } = useAuth();
  const { can } = usePermissions();
  const platformOperator = isSuperAdmin && user?.role === 'OPERATOR_SUPERADMIN';
  const canApprove = platformOperator && can('firefighting:fulfill');
  const canFulfill = platformOperator && (can('firefighting:fulfill') || can('firefighting:update'));
  const canPayVendor = platformOperator && can('firefighting:update');
  const [saFfRequests, setSaFfRequests] = useState<FirefightingRequest[]>([]);
  const [saFfLoading, setSaFfLoading] = useState(false);
  const [saFfError, setSaFfError] = useState('');
  const timeline = useFfTimeline();
  // A failure used to arrive in the same green "ok" toast as a success.
  const [toast, setToast] = useState<{ text: string; ok: boolean } | null>(null);
  const [vendorPaidLoading, setVendorPaidLoading] = useState<string | null>(null);
  // Recording a vendor payment asked for its note through window.prompt.
  const [vendorPaid, setVendorPaid] = useState<{ request: FirefightingRequest; note: string } | null>(null);

  useEffect(() => {
    if (!toast) return;
    const t = setTimeout(() => setToast(null), 3500);
    return () => clearTimeout(t);
  }, [toast]);

  useEffect(() => {
    setSaFfLoading(true);
    setSaFfError('');
    api.get('/ff/requests', { params: { limit: 200 } })
      .then((res) => setSaFfRequests(Array.isArray(res.data) ? res.data : []))
      .catch(() => { setSaFfRequests([]); setSaFfError('Failed to load orders. Please refresh to try again.'); })
      .finally(() => setSaFfLoading(false));
  }, []);

  const approveFfCustoking = async (req: FirefightingRequest) => {
    if (!canApprove) return;
    try {
      await api.post(`/ff/requests/${req.code}/approve-custoking`, {});
      const res = await api.get('/ff/requests', { params: { limit: 200 } });
      setSaFfRequests(Array.isArray(res.data) ? res.data : []);
      await onRefresh();
    } catch (err: unknown) {
      const msg = (err as { response?: { data?: { message?: string } } })?.response?.data?.message || 'Failed to approve for Custoking fulfilment';
      setToast({ text: msg, ok: false });
    }
  };

  const fulfillFfRequest = async (req: FirefightingRequest) => {
    if (!canFulfill) return;
    try {
      await api.patch(`/ff/requests/${req.code}/fulfill`);
      const res = await api.get('/ff/requests', { params: { limit: 200 } });
      setSaFfRequests(Array.isArray(res.data) ? res.data : []);
      await onRefresh();
    } catch (err: unknown) {
      const msg = (err as { response?: { data?: { message?: string } } })?.response?.data?.message || 'Failed to mark as delivered';
      setToast({ text: msg, ok: false });
    }
  };

  const handleMarkVendorPaid = async () => {
    if (!canPayVendor || !vendorPaid) return;
    const { request: req, note } = vendorPaid;
    setVendorPaidLoading(req.code);
    try {
      await markFirefightingVendorPaid(req.code, note.trim() ? { notes: note.trim() } : undefined);
      const res = await api.get('/ff/requests', { params: { limit: 200 } });
      setSaFfRequests(Array.isArray(res.data) ? res.data : []);
      await onRefresh();
      setVendorPaid(null);
      setToast({ text: 'Vendor payment recorded', ok: true });
    } catch (err: unknown) {
      const msg = (err as { response?: { data?: { message?: string } } })?.response?.data?.message || 'Failed to mark vendor as paid';
      setToast({ text: msg, ok: false });
    } finally {
      setVendorPaidLoading(null);
    }
  };

  const allReqs = saFfRequests;
  const displayRows = allReqs.filter((r) => ['FULFILLED', 'APPROVED', 'CUSTOKING_APPROVED'].includes(r.status));

  return (
    <>
      <ModuleShell
        title={isSuperAdmin ? 'Urgent Procurement — Fulfilment Tracking' : 'Urgent Procurement — Placed Orders'}
        subtitle={isSuperAdmin ? 'Approve for Custoking fulfilment and mark orders as delivered' : 'Urgent procurement requests approved and fulfilled by Custoking'}
      >
        {saFfLoading && <PanelMessage>Loading orders…</PanelMessage>}
        {saFfError && <Alert tone="danger">{saFfError}</Alert>}
        {isSuperAdmin && (
          <Alert tone="info" flow>Once Finance Review and Admin Approval are complete, click <strong>Move to Fulfilment</strong> to start Custoking processing. After delivery and invoice, click <strong>Mark as Delivered</strong>.</Alert>
        )}
        <div className="ck-card">
          {/* Unwrapped, this table was 555px wide in a 375px viewport and scrolled the page. */}
          <div className="ck-table-wrap"><table className="ck-table">
            <thead>
              <tr>
                <th>Request</th><th>Category</th><th>Vendor</th><th>Amount</th><th>Status</th><th>Date</th>
                {isSuperAdmin && <th>Action</th>}
              </tr>
            </thead>
            <tbody>
              {displayRows.map((row) => (
                <tr key={row.code}>
                  <td>
                    {/* A clickable cell was unreachable from the keyboard; the code is the control. */}
                    <button type="button" className="ck-table-link tb" onClick={() => void timeline.open(row)}>{row.code}</button>
                    <div className="ts">{row.title}</div>
                  </td>
                  <td>{row.category}</td>
                  <td>{row.winnerVendor || row.winner || '—'}</td>
                  <td className="ck-num tb">₹{formatMoney(Number(row.winnerAmount || row.amount || 0))}</td>
                  <td>
                    <span className={`ck-status ${row.status === 'FULFILLED' ? 'sg' : row.status === 'CUSTOKING_APPROVED' ? 'sg' : 'sb2'}`}>
                      {getDisplayStatus(row.status)}
                    </span>
                  </td>
                  <td className="ck-muted ck-whole">{formatFfDate(row.createdAt)}</td>
                  {isSuperAdmin && (
                    <td>
                      {canApprove && row.status === 'APPROVED' && <button className="ck-btn ck-btn-or ck-btn-sm" onClick={() => void approveFfCustoking(row)}>Move to Fulfilment</button>}
                      {canFulfill && row.status === 'CUSTOKING_APPROVED' && <button className="ck-btn ck-btn-g ck-btn-sm" onClick={() => void fulfillFfRequest(row)}>Mark as Delivered</button>}
                      {canPayVendor && row.status === 'FULFILLED' && <button className="ck-btn ck-btn-b ck-btn-sm" disabled={vendorPaidLoading === row.code} onClick={() => setVendorPaid({ request: row, note: '' })}>{vendorPaidLoading === row.code ? 'Saving…' : 'Mark Vendor Paid'}</button>}
                    </td>
                  )}
                </tr>
              ))}
              {displayRows.length === 0 && (
                <tr><td colSpan={isSuperAdmin ? 7 : 6}><PanelMessage>No approved orders yet.</PanelMessage></td></tr>
              )}
            </tbody>
          </table></div>
        </div>
        <Alert tone="info" className="ck-alert-after"><strong>Custoking note:</strong> Click any request title to view the full approval timeline.</Alert>
      </ModuleShell>

      <FfTimelineModal timeline={timeline} />

      {vendorPaid && (
        <Modal
          title="Record vendor payment"
          subtitle={`${vendorPaid.request.code} · ${vendorPaid.request.winnerVendor || vendorPaid.request.winner || 'Vendor'}`}
          onClose={() => setVendorPaid(null)}
          disabled={vendorPaidLoading === vendorPaid.request.code}
          footer={<>
            <button className="ck-btn ck-btn-ghost" onClick={() => setVendorPaid(null)} disabled={vendorPaidLoading === vendorPaid.request.code}>Cancel</button>
            <button className="ck-btn ck-btn-b" onClick={() => void handleMarkVendorPaid()} disabled={vendorPaidLoading === vendorPaid.request.code}>
              {vendorPaidLoading === vendorPaid.request.code ? 'Saving…' : 'Record payment'}
            </button>
          </>}
        >
          <Field label="Payment note or paid by (optional)">
            <textarea rows={3} value={vendorPaid.note} maxLength={500} onChange={(e) => setVendorPaid({ ...vendorPaid, note: e.target.value })} />
          </Field>
        </Modal>
      )}

      {toast && (
        <div className={`ck-command-toast ${toast.ok ? 'ok' : 'error'}`} role={toast.ok ? 'status' : 'alert'}>
          {toast.ok
            ? <CircleCheck className="ck-command-toast-icon ok" size={18} strokeWidth={2} aria-hidden />
            : <CircleAlert className="ck-command-toast-icon error" size={18} strokeWidth={2} aria-hidden />}
          <span className="ck-command-toast-text">{toast.text}</span>
        </div>
      )}
    </>
  );
}
