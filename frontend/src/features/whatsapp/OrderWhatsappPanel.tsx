import { useEffect, useState } from 'react';
import type { OrderWhatsappAlertView, SchoolWhatsappConsentView } from '../../generated/orderWhatsappClient';
import { formatDay } from '../orders/workflow/model';
import { httpStatus, orderWhatsapp, readable, workflowError } from './api';
import './whatsapp.css';

const stateName: Record<string, string> = { UNKNOWN: 'Submission uncertain', ACCEPTED: 'Accepted by Meta', DELIVERED: 'Delivered', READ: 'Read', DRY_RUN: 'Dry run only', DISABLED: 'Sending disabled', BLOCKED: 'Blocked', QUEUED: 'Queued', SUBMITTING: 'Submitting', DELIVERY_FAILED: 'Delivery failed', SUPPRESSED: 'Suppressed', EXPIRED: 'Expired' };
interface Props { orderId: string; canEdit: boolean; contactRevision: string }
export function OrderWhatsappPanel(props: Props) {return <OrderWhatsappEditor key={`${props.orderId}:${props.contactRevision}`} {...props} />;}
function OrderWhatsappEditor({ orderId, canEdit }: Props) {
  const [consent, setConsent] = useState<SchoolWhatsappConsentView | null>(null);
  const [enabled, setEnabled] = useState(false);const [confirmed, setConfirmed] = useState(false);
  const [events, setEvents] = useState<OrderWhatsappAlertView[] | null>(null);
  const [error, setError] = useState('');const [historyError, setHistoryError] = useState('');const [notice, setNotice] = useState('');
  const [busy, setBusy] = useState(false);const [revision, setRevision] = useState(0);
  const apply = (v: SchoolWhatsappConsentView) => {setConsent(v);setEnabled(v.enabled);setConfirmed(false);};
  useEffect(() => {
    let active = true;
    orderWhatsapp.getOrderWhatsappConsent({ orderId }).then(v => {if (active) {apply(v);setError('');}}, () => {if (active) setError('Unable to load school WhatsApp consent.');});
    orderWhatsapp.listOrderWhatsappAlerts({ orderId }).then(v => {
      if (!active) return;
      if (!Array.isArray(v) || v.some(e => !e || typeof e.eventId !== 'string' || e.orderId !== orderId || e.delivery && !Array.isArray(e.delivery.recipients))) {
        setHistoryError('Unable to load date-alert history.');return;
      }
      setEvents(v);setHistoryError('');
    }, () => {if (active) setHistoryError('Unable to load date-alert history.');});
    return () => {active = false;};
  }, [orderId, revision]);
  const save = async () => {
    if (!consent || busy || !canEdit || !consent.canEdit) return;
    if (enabled && !consent.enabled && !confirmed) {setError('Confirm the school contact’s consent before enabling alerts.');return;}
    setBusy(true);setError('');setNotice('');
    try {apply(await orderWhatsapp.updateOrderWhatsappConsent({ orderId }, { enabled, expectedPhone: consent.phone, expectedVersion: consent.version, consentConfirmed: confirmed }));setNotice('School WhatsApp consent saved.');}
    catch (e) {
      if (httpStatus(e) === 409) {setConsent(null);setConfirmed(false);try {apply(await orderWhatsapp.getOrderWhatsappConsent({ orderId }));setError('School contact changed. Review the saved number and confirm consent again.');} catch {setError('School contact changed; refresh before saving again.');}}
      else setError(workflowError(e, 'Unable to save school consent.'));
    } finally {setBusy(false);}
  };
  const retry = async (eventId: string) => {
    if (busy || !canEdit) return;setBusy(true);setHistoryError('');setNotice('');
    try {const r = await orderWhatsapp.retryOrderWhatsappAlert({ orderId, eventId });setEvents(rows => rows?.map(v => v.eventId === eventId ? { ...v, delivery: r.status } : v) ?? null);setNotice(`${r.queued} eligible recipients queued. This does not confirm delivery.`);}
    catch (e) {setHistoryError(workflowError(e, 'Retry was not confirmed. Refresh the history before trying again.'));setRevision(v => v + 1);}
    finally {setBusy(false);}
  };
  return <section className="ck-wf-block ck-wa" aria-label="WhatsApp date alerts"><h4>WhatsApp date alerts</h4>
    <p>Save contact changes first. Consent is tied to the saved international school number; replacing it requires new consent.</p>
    {error && <p role="alert">{error}</p>}{notice && <p role="status">{notice}</p>}
    {consent && <div className="ck-wa-form"><p>Saved school WhatsApp number: <strong>{consent.phone || 'No valid international number saved'}</strong></p>
      <label><input type="checkbox" checked={enabled} disabled={busy || !canEdit || !consent.canEdit || !consent.phone} onChange={e => {setEnabled(e.target.checked);setConfirmed(false);}} /> School contact receives date alerts</label>
      {canEdit && consent.canEdit && <><label><input type="checkbox" checked={confirmed} disabled={busy || !consent.phone} onChange={e => setConfirmed(e.target.checked)} /> The school contact consented to WhatsApp date alerts for this number.</label>
        <button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={() => void save()}>Save school consent</button></>}
    </div>}
    <div className="ck-wa-history"><h4>Recent date changes</h4><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={busy} onClick={() => setRevision(v => v + 1)}>Refresh date alerts</button>
      {historyError && <p role="alert">{historyError}</p>}{!events && !historyError && <p role="status">Loading date-alert history…</p>}
      {events?.length === 0 && <p>No displayed-date changes recorded.</p>}
      {(events ?? []).map(e => <article key={e.eventId} className="ck-wa-card"><strong>{e.stepTitle}</strong><p>{formatDay(e.oldDate)} → {formatDay(e.newDate)}</p>
        <small>{new Date(e.occurredAt).toLocaleString()}</small>
        {e.delivery ? <><p>{e.delivery.recordedMode === 'DRY_RUN' ? 'Recorded in dry run' : e.delivery.recordedMode === 'DISABLED' ? 'Recorded while sending disabled' : 'Recorded for live delivery'}</p>
          {e.delivery.recipients.length === 0 && <p>{stateName[e.delivery.status] || readable(e.delivery.status)}</p>}
          {e.delivery.recipients.map(r => <div className="ck-wa-recipient" key={r.key}><span>{readable(r.role)} {r.maskedPhone && <span>{r.maskedPhone}</span>}</span><span>{stateName[r.state] || readable(r.state)}{r.reason && <small> · {readable(r.reason)}</small>}</span></div>)}
          {canEdit && e.delivery.recordedMode === 'LIVE' && Date.now() - Date.parse(e.occurredAt) < 86400000 && e.delivery.recipients.some(r => ['BLOCKED', 'SUPPRESSED'].includes(r.state) && r.attempts < 5) &&
            <button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={() => void retry(e.eventId)}>Retry eligible recipients</button>}
        </> : <p>{e.handoffReason === 'STATUS_UNAVAILABLE' ? 'Delivery status unavailable' : e.handoffStatus === 'PENDING' ? 'Waiting for delivery service' : e.handoffStatus === 'EXPIRED' ? 'Expired before handoff' : 'Delivery status unavailable'}</p>}
      </article>)}
      <p>Accepted by Meta is not delivery confirmation. Uncertain submissions are never resent automatically. Only eligible recipients within 24 hours can be retried.</p>
    </div>
  </section>;
}
