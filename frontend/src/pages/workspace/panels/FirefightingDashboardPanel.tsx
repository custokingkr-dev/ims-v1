import { useEffect, useState } from 'react';
import { BadgeCheck, Plus } from 'lucide-react';
import api from '../../../services/api';
import { ModuleShell, Stat } from '../ui';
import { formatMoney } from '../utils';
import type { FirefightingRequest } from '../../../types/workspace';
import type { PanelKey } from '../config';
import { FfTimelineModal, useFfTimeline } from './FfTimelineModal';
import { Alert } from '../../../shared/components/Alert';

interface Props {
  isSuperAdmin: boolean;
  setPanel: (key: PanelKey) => void;
  onOpenFfDraft: (code: string) => void;
}

export function FirefightingDashboardPanel({ isSuperAdmin, setPanel, onOpenFfDraft }: Props) {
  const [saFfRequests, setSaFfRequests] = useState<FirefightingRequest[]>([]);
  const [saFfLoading, setSaFfLoading] = useState(false);
  const [saFfError, setSaFfError] = useState('');
  const timeline = useFfTimeline();

  useEffect(() => {
    setSaFfLoading(true);
    setSaFfError('');
    api.get('/ff/requests', { params: { limit: 200 } })
      .then((res) => setSaFfRequests(Array.isArray(res.data) ? res.data : []))
      .catch(() => { setSaFfRequests([]); setSaFfError('Failed to load requests. Please refresh to try again.'); })
      .finally(() => setSaFfLoading(false));
  }, []);

  const allReqs = saFfRequests;
  // The skeleton has the shape of what arrives: four stats, then five pipeline columns.
  if (saFfLoading) return (
    <div className="ck-ff-loading" role="status" aria-label="Loading requests">
      <div className="ck-stats ck-s4">
        {[1, 2, 3, 4].map((i) => <div key={i} className="ck-skeleton ck-skeleton-stat" />)}
      </div>
      <div className="ck-skeleton ck-skeleton-title ck-ff-loading-title" />
      <div className="ck-pipeline">
        {[1, 2, 3, 4, 5].map((i) => <div key={i} className="ck-skeleton ck-skeleton-card ck-ff-loading-col" />)}
      </div>
    </div>
  );

  const totalReqs = allReqs.length;
  const awaitingCount = allReqs.filter((r) => ['AWAITING_BURSAR', 'AWAITING_PRINCIPAL'].includes(r.status)).length;
  const fulfilledReqs = allReqs.filter((r) => r.status === 'FULFILLED');
  const totalValue = allReqs.reduce((s, r) => s + (Number(r.amount) || 0), 0);
  const pipelineCols = [
    { label: 'Draft', statuses: ['DRAFT'], tone: 'neutral' },
    { label: 'Quotes submitted', statuses: ['AWAITING_BURSAR', 'AWAITING_PRINCIPAL'], tone: 'am' },
    { label: 'Approved', statuses: ['APPROVED', 'CUSTOKING_APPROVED'], tone: 'b' },
    { label: 'Fulfilled', statuses: ['FULFILLED'], tone: 'g' },
    { label: 'Rejected', statuses: ['REJECTED'], tone: 're' },
  ];
  // Each card that leads somewhere is a real button, so it is reachable and operable from the
  // keyboard; a rejected request has nowhere to go and stays a plain card.
  const actionFor = (r: FirefightingRequest): (() => void) | null => {
    if (r.status === 'DRAFT') return () => onOpenFfDraft(r.code);
    if (['AWAITING_BURSAR', 'AWAITING_PRINCIPAL'].includes(r.status)) return () => setPanel('ff-approvals');
    if (['FULFILLED', 'APPROVED', 'CUSTOKING_APPROVED'].includes(r.status)) return () => { void timeline.open(r); };
    return null;
  };

  return (
    <>
      <ModuleShell title="Urgent Procurement — Request Dashboard" subtitle="Non-catalog urgent procurement — transparent 3-stage approval workflow" actions={!isSuperAdmin ? <button className="ck-btn ck-btn-or" onClick={() => setPanel('ff-new')}><Plus size={15} strokeWidth={2} aria-hidden />New Urgent Request</button> : undefined}>
        {saFfError && <Alert tone="danger">{saFfError}</Alert>}
        <div className="ck-stats ck-s4">
          <Stat label="Total requests" value={totalReqs} sub="This academic year" pill={`${awaitingCount > 0 ? awaitingCount + ' active' : 'None active'}`} tone="orange" />
          <Stat label="Awaiting approval" value={awaitingCount} sub="Quotes submitted" pill={awaitingCount > 0 ? 'Action needed' : 'All clear'} tone={awaitingCount > 0 ? 'orange' : 'green'} onClick={() => setPanel('ff-approvals')} />
          <Stat label="Total value" value={`₹${formatMoney(totalValue)}`} sub="Non-catalog spend" pill="This year" tone="blue" />
          <Stat label="Placed orders" value={fulfilledReqs.length} sub="Fulfilled by Custoking" pill="All delivered" tone="green" onClick={() => setPanel('ff-orders')} />
        </div>
        <h2 className="section-label">Request pipeline</h2>
        <div className="ck-pipeline">
          {pipelineCols.map(col => {
            const colReqs = allReqs.filter((r) => col.statuses.includes(r.status));
            return (
              <section className={`ck-pipe-col tone-${col.tone}`} key={col.label} aria-label={`${col.label}: ${colReqs.length}`}>
                <div className="ck-pipe-head">
                  <h3 className="ck-pipe-label">{col.label}</h3>
                  <span className="ck-pipe-count">{colReqs.length}</span>
                </div>
                <div className="ck-pipe-body">
                  {colReqs.map((r) => {
                    const action = actionFor(r);
                    const content = (
                      <>
                        <span className="pc-id">{r.code}</span>
                        <span className="pc-title">{r.title}</span>
                        <span className="pc-meta">{r.category}</span>
                        {r.urgency === 'HIGH' && <span className="ck-pill po pc-pill">High urgency</span>}
                        {r.status === 'DRAFT' && <span className="pc-hint">Click to add quotations</span>}
                        {r.status === 'CUSTOKING_APPROVED' && <span className="pc-flag"><BadgeCheck size={13} strokeWidth={2} aria-hidden />Approved for fulfilment</span>}
                        {r.amount ? <span className="pc-amount">₹{formatMoney(Number(r.amount))}</span> : null}
                      </>
                    );
                    return action
                      ? <button type="button" className="ck-pipe-card is-action" key={r.code} onClick={action}>{content}</button>
                      : <div className="ck-pipe-card" key={r.code}>{content}</div>;
                  })}
                  {colReqs.length === 0 && <p className="ck-pipe-empty">None</p>}
                </div>
              </section>
            );
          })}
        </div>
        <Alert tone="info" className="ck-alert-after"><strong>Custoking insight:</strong> Raise an urgent procurement request for any non-catalog item. Add 2–3 vendor quotations, get Finance Review and Admin Approval, and Custoking fulfils with a single GST invoice.</Alert>
      </ModuleShell>

      <FfTimelineModal timeline={timeline} />
    </>
  );
}
