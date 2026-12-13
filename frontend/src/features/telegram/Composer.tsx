import { useState } from 'react';
import { Field } from '../../pages/workspace/ui';
import type { TelegramDestination, TelegramMessage, TelegramMessageCreate, TelegramSettings } from '../../generated/telegramClient';
import { httpStatus, readMessage, telegram, workflowError } from './api';
import { indiaInput, scheduleInstant } from './time';

type Props = { userId: number; settings: TelegramSettings; destinations: TelegramDestination[]; canSend: boolean; onSaved: (message: TelegramMessage) => void };
const pendingKey = (user: number) => `ims:telegram:pending:${user}`;
function recover(user: number): TelegramMessageCreate | null {
  try {const value = JSON.parse(sessionStorage.getItem(pendingKey(user)) ?? 'null');return value && typeof value.requestId === 'string' && typeof value.destinationId === 'string' && typeof value.text === 'string' && typeof value.draft === 'boolean' ? value : null;} catch {return null;}
}
function persist(user: number, value: TelegramMessageCreate | null) {try {if (value) sessionStorage.setItem(pendingKey(user), JSON.stringify(value));else sessionStorage.removeItem(pendingKey(user));} catch { /* The current mounted composer still retains the exact pending payload. */ }}

export function Composer({ userId, settings, destinations, canSend, onSaved }: Props) {
  const [pending, setPending] = useState(() => recover(userId));
  // A recovered request may have committed before the previous page disappeared.
  const [ambiguous, setAmbiguous] = useState(() => pending !== null);
  const [target, setTarget] = useState(pending?.destinationId ?? '');const [text, setText] = useState(pending?.text ?? '');
  const [scheduled, setScheduled] = useState(!!pending?.dueAt);const [local, setLocal] = useState(pending?.dueAt ? indiaInput(pending.dueAt) : '');
  const [busy, setBusy] = useState(false);const [error, setError] = useState('');const [notice, setNotice] = useState('');
  const selected = destinations.find(d => d.id === target);const locked = busy || !!pending || !canSend;
  const submit = async (draft: boolean, retry = false) => {
    if (busy || !canSend || pending && !retry) return;
    let request = pending;
    if (!request) {
      if (!target || !text.trim() || [...text].length > 4096) {setError('Choose a recipient and enter 1–4096 characters.');return;}
      let due: string | null = null;
      try {if (scheduled) {due = scheduleInstant(local);if (Date.parse(due) <= Date.now() || Date.parse(due) > Date.now() + 90 * 86400000) throw new Error('Choose a future time within 90 days.');}} catch (e) {setError((e as Error).message);return;}
      request = { requestId: crypto.randomUUID(), destinationId: target, text, dueAt: due, draft, expectedVersion: null };
      persist(userId, request);setPending(request);setAmbiguous(false);
    }
    setBusy(true);setError('');setNotice('');
    try {
      const saved = readMessage(await telegram.createTelegramMessage(request));onSaved(saved);persist(userId, null);setPending(null);setAmbiguous(false);setText('');setScheduled(false);setLocal('');
      setNotice(saved.state === 'DRAFT' ? 'Draft saved.' : `Request saved. ${saved.mode === 'DRY_RUN' ? 'Queued in dry run.' : 'Watch its status below.'}`);
    } catch (e) {
      const rejected = [400, 401, 403, 404, 409, 422].includes(httpStatus(e) ?? 0);
      if (!ambiguous && rejected) {
        // The first observed response rejected this command before acceptance. Keep the
        // typed draft editable; a later correction starts a new request identity.
        persist(userId, null);setPending(null);setAmbiguous(false);
        setError(workflowError(e, 'Request rejected. Review its details, then try again.'));
      } else {
        setAmbiguous(true);
        setError(workflowError(e, 'We could not confirm this request. Retry the same request to check or queue it once.'));
      }
    }
    finally {setBusy(false);}
  };
  return <section className="ck-tg-card ck-tg-composer"><div className="ck-tg-section-title"><span className="ck-tg-kicker">NEW MESSAGE</span><h3>A clear message. The right people.</h3></div>
    {error && <p role="alert" className="ck-tg-error">{error}</p>}{notice && <p role="status">{notice}</p>}
    {pending && <div className="ck-tg-note"><strong>Request awaiting confirmation</strong><p>The original details are held below. Retrying this request reuses its identity; it does not create another message.</p><button type="button" className="ck-btn ck-btn-g" disabled={busy || !canSend} onClick={() => void submit(pending.draft, true)}>Retry pending request</button></div>}
    <div className="ck-tg-form"><Field label="Recipient"><select value={target} disabled={locked} onChange={e => setTarget(e.target.value)}><option value="">Choose a registered destination</option>{destinations.map(d => <option key={d.id} value={d.id}>{d.label}{!d.active ? ' · inactive' : ''}</option>)}</select></Field>
      {selected && <p className="ck-tg-muted">{selected.kind === 'GROUP' ? 'Group' : 'Person'} · {selected.chatTitle}</p>}
      <Field label="Message"><textarea rows={5} value={text} disabled={locked} onChange={e => setText(e.target.value)} placeholder="Write your update…" /></Field><span className="ck-tg-count">{[...text].length} / 4096 characters</span>
      <label className="ck-tg-check"><input type="checkbox" checked={scheduled} disabled={locked} onChange={e => setScheduled(e.target.checked)} />Schedule for later</label>
      {scheduled && <Field label="Send at (India time)"><input type="datetime-local" value={local} disabled={locked} onChange={e => setLocal(e.target.value)} /></Field>}
      <p className="ck-tg-muted">Schedules use India time. Messages more than 15 minutes late pause for review.</p>
      <div className="ck-tg-actions"><button type="button" className="ck-btn ck-btn-ghost" disabled={locked || !target || !text.trim()} onClick={() => void submit(true)}>Save draft</button>
        <button type="button" className="ck-btn ck-btn-g" disabled={locked || !selected?.active || !text.trim() || settings.mode === 'DISABLED'} onClick={() => void submit(false)}>{settings.mode === 'DRY_RUN' ? 'Queue dry run' : scheduled ? 'Schedule message' : 'Send now'}</button></div>
      {settings.mode === 'DISABLED' && <p>Sending is disabled. You can save a draft for review.</p>}
    </div>
  </section>;
}
