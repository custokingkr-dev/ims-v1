import { useEffect, useState } from 'react';
import type { OrderTelegramAlert } from '../../generated/orderWorkflowClient';
import { reasonText, stateLabels, telegramOrders } from './api';
import { indiaText } from './time';
import './telegram.css';

export function OrderTelegramPanel({ orderId }: { orderId: string }) {return <OrderHistory key={orderId} orderId={orderId} />;}
const recipient = (key: string) => key === 'SCHOOL' ? 'School contact' : key.startsWith('OPERATOR_SUPERADMIN:') ? 'Operator Superadmin' : key.startsWith('OPERATOR:') ? 'Assigned Operator' : 'Recipient';
function valid(value: unknown, order: string): value is OrderTelegramAlert[] {
  return Array.isArray(value) && value.every(row => row && typeof row.eventId === 'string' && row.orderId === order && typeof row.stepTitle === 'string' && Number.isFinite(Date.parse(row.occurredAt))
    && (row.delivery == null || row.delivery.eventId === row.eventId && row.delivery.orderId === order && Object.prototype.hasOwnProperty.call(stateLabels, row.delivery.status) && Array.isArray(row.delivery.messages)
      && row.delivery.messages.every((m: { id: unknown; state: unknown; recipientKeys: unknown }) => m && typeof m.id === 'string' && Object.prototype.hasOwnProperty.call(stateLabels, String(m.state)) && Array.isArray(m.recipientKeys) && m.recipientKeys.every(k => typeof k === 'string'))));
}
function OrderHistory({ orderId }: { orderId: string }) {
  const [rows, setRows] = useState<OrderTelegramAlert[] | null>(null);const [error, setError] = useState('');const [revision, setRevision] = useState(0);
  useEffect(() => {let active = true;setError('');telegramOrders.listOrderTelegramAlerts({ orderId }).then(value => {if (!active) return;if (!valid(value, orderId)) throw new Error('Invalid Telegram history');setRows(value);}).catch(() => {if (active) setError('Unable to load Telegram date-alert history.');});return () => {active = false;};}, [orderId, revision]);
  return <section className="ck-tg ck-tg-card"><div className="ck-tg-destination-title"><div><span className="ck-tg-kicker">AUTOMATIC COMMUNICATION</span><h3>Telegram date alerts</h3></div><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" onClick={() => setRevision(v => v + 1)}>Refresh Telegram alerts</button></div>
    <p className="ck-tg-muted">Eligible enrolled school contacts, the assigned Operator and Operator Superadmins. Acceptance does not report delivery or reading.</p>
    {error && <p role="alert" className="ck-tg-error">{error}</p>}{!rows && !error && <p role="status">Loading Telegram date alerts…</p>}{rows?.length === 0 && !error && <p>No displayed-date changes recorded.</p>}
    <ol className="ck-tg-history">{(rows ?? []).map(row => <li key={row.eventId}><div className="ck-tg-history-head"><strong>{row.stepTitle}</strong><span className="ck-tg-muted">{indiaText(row.occurredAt)} IST</span></div><p>{row.oldDate ?? 'Not set'} → {row.newDate ?? 'Not set'}</p>
      {row.delivery ? <>{row.delivery.messages.length === 0 && <p>{stateLabels[row.delivery.status]}</p>}{row.delivery.reason && <p className="ck-tg-muted">{reasonText(row.delivery.reason)}</p>}{row.delivery.messages.map(message => <div key={message.id} className="ck-tg-history-head"><span>{[...new Set(message.recipientKeys.map(recipient))].join(', ')}</span><div><span className={`ck-tg-status ck-tg-state-${message.state.toLowerCase()}`}>{stateLabels[message.state]}</span>{message.reason && <p className="ck-tg-muted">{reasonText(message.reason)}</p>}{message.state === 'UNKNOWN' && <p>This message may already have been accepted. Review Telegram before creating a new message.</p>}</div></div>)}</>
        : <p>{row.handoffReason === 'STATUS_UNAVAILABLE' || row.handoffStatus === 'RELAYED' ? 'Telegram status unavailable. The date change is saved.' : `Handoff: ${row.handoffStatus.toLowerCase()}`}</p>}
    </li>)}</ol>
  </section>;
}
