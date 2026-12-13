import { useState } from 'react';
import { Modal } from '../../components/Modal';
import { Field } from '../../pages/workspace/ui';
import type { TelegramDestination, TelegramMessage, TelegramSettings } from '../../generated/telegramClient';
import { httpStatus, readMessage, telegram, workflowError } from './api';
import { indiaInput, scheduleInstant } from './time';

export function MessageEditor({ message, destinations, settings, onClose, onSaved }: { message: TelegramMessage; destinations: TelegramDestination[]; settings: TelegramSettings; onClose: () => void; onSaved: (message: TelegramMessage) => void }) {
  const future = Date.parse(message.dueAt) > Date.now();const [target, setTarget] = useState(message.destinationId);const [text, setText] = useState(message.text);
  const [scheduled, setScheduled] = useState(future);const [local, setLocal] = useState(future ? indiaInput(message.dueAt) : '');
  const [busy, setBusy] = useState(false);const [blocked, setBlocked] = useState(false);const [error, setError] = useState('');
  const save = async (draft: boolean) => {
    if (busy || blocked) return;if (!text.trim() || [...text].length > 4096) {setError('Enter 1–4096 characters.');return;}
    let due: string | null = null;
    try {if (scheduled) {due = scheduleInstant(local);if (Date.parse(due) <= Date.now() || Date.parse(due) > Date.now() + 90 * 86400000) throw new Error('Choose a future time within 90 days.');}} catch (e) {setError((e as Error).message);return;}
    setBusy(true);setError('');
    try {onSaved(readMessage(await telegram.updateTelegramMessage({ id: message.id }, { requestId: null, destinationId: target, text, dueAt: due, draft, expectedVersion: message.version })));onClose();}
    catch (e) {if (httpStatus(e) === 409) {setBlocked(true);try {onSaved(readMessage(await telegram.getTelegramMessage({ id: message.id })));}catch { /* A fresh read is required. */ }setError('Message changed. Your typed text is kept here. Close and review its current status before editing again.');}else setError(workflowError(e, 'Unable to confirm this edit. Refresh the message before repeating it.'));}
    finally {setBusy(false);}
  };
  return <Modal title="Edit message" subtitle="Review the recipient, content and intended time before queuing again." onClose={onClose} disabled={busy}
    footer={<><button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={onClose}>Close</button><button type="button" className="ck-btn ck-btn-ghost" disabled={busy || blocked} onClick={() => void save(true)}>Save draft</button><button type="button" className="ck-btn ck-btn-g" disabled={busy || blocked || settings.mode === 'DISABLED' || !destinations.some(d => d.id === target && d.active)} onClick={() => void save(false)}>Queue reviewed message</button></>}>
    {error && <p role="alert" className="ck-tg-error">{error}</p>}<div className="ck-tg-form"><Field label="Recipient"><select value={target} disabled={busy || blocked} onChange={e => setTarget(e.target.value)}>{destinations.map(d => <option key={d.id} value={d.id}>{d.label}{d.active ? '' : ' · inactive'}</option>)}</select></Field>
      <Field label="Message"><textarea rows={6} value={text} disabled={busy || blocked} onChange={e => setText(e.target.value)} /></Field><label className="ck-tg-check"><input type="checkbox" checked={scheduled} disabled={busy || blocked} onChange={e => setScheduled(e.target.checked)} />Schedule for later</label>
      {scheduled && <Field label="Send at (India time)"><input type="datetime-local" value={local} disabled={busy || blocked} onChange={e => setLocal(e.target.value)} /></Field>}<p>Messages more than 15 minutes late pause for review. Current mode: {settings.mode === 'DRY_RUN' ? 'dry run' : settings.mode.toLowerCase()}.</p>
    </div>
  </Modal>;
}
