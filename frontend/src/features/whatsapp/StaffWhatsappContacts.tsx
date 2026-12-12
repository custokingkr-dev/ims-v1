import { useEffect, useState } from 'react';
import { Modal } from '../../components/Modal';
import { Field } from '../../pages/workspace/ui';
import { useAuth } from '../../contexts/AuthContext';
import { usePermissions } from '../../hooks/usePermissions';
import type { StaffWhatsappContact } from '../../generated/staffWhatsappContactClient';
import { httpStatus, staffWhatsapp, workflowError } from './api';
import './whatsapp.css';

export function OwnWhatsappContactAction() {
  const { user } = useAuth();
  const [open, setOpen] = useState(false);
  if (user?.role !== 'OPERATIONS' && user?.role !== 'OPERATOR_SUPERADMIN') return null;
  return <><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" onClick={() => setOpen(true)}>My WhatsApp</button>
    {open && <StaffContactDialog key={user.userId} onClose={() => setOpen(false)} />}</>;
}

function StaffContactDialog({ contact, onClose, onSaved }: { contact?: StaffWhatsappContact; onClose: () => void; onSaved?: () => void }) {
  const [current, setCurrent] = useState<StaffWhatsappContact | null>(contact ?? null);
  const [phone, setPhone] = useState(contact?.phone ?? '');
  const [enabled, setEnabled] = useState(contact?.enabled ?? false);
  const [confirmed, setConfirmed] = useState(false);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const apply = (value: StaffWhatsappContact) => {setCurrent(value);setPhone(value.phone ?? '');setEnabled(value.enabled);setConfirmed(false);};
  useEffect(() => {
    if (contact) return;
    let active = true;
    staffWhatsapp.getOwnWhatsappContact().then(value => {if (active) apply(value);}, () => {if (active) setError('Unable to load your WhatsApp contact. Close and reopen to retry.');});
    return () => { active = false; };
  }, [contact]);
  const save = async () => {
    if (!current || busy) return;
    const clean = phone.trim();
    if (clean && !/^\+[1-9]\d{7,14}$/.test(clean) || enabled && !clean) {setError('Use an international number, for example +919876543210.');return;}
    if (enabled && (clean !== current.phone || !current.enabled) && !confirmed) {setError('Confirm consent before enabling alerts for this number.');return;}
    setBusy(true);setError('');
    try {
      const request = { phone: clean || null, enabled, expectedVersion: current.version, consentConfirmed: confirmed };
      apply(contact ? await staffWhatsapp.updateStaffWhatsappContact({ userId: current.userId }, request) : await staffWhatsapp.updateOwnWhatsappContact(request));
      onSaved?.();onClose();
    } catch (e) {
      if (httpStatus(e) === 409) {
        setCurrent(null);setConfirmed(false);
        try {
          const fresh = contact ? (await staffWhatsapp.listStaffWhatsappContacts({ limit: 200 })).find(c => c.userId === contact.userId) : await staffWhatsapp.getOwnWhatsappContact();
          if (fresh) apply(fresh);
          setError('Contact changed. Review the current details and confirm consent again before saving.');
        } catch {setError('Contact changed; close and reopen to reread it before saving.');}
      } else setError(workflowError(e, 'Unable to save the contact. Reread before repeating an uncertain save.'));
    } finally {setBusy(false);}
  };
  return <Modal title={contact ? `WhatsApp contact: ${contact.fullName}` : 'My WhatsApp contact'} onClose={onClose} disabled={busy}
    subtitle="Use a number with its country code. Alerts only start after consent and live delivery are enabled."
    footer={<><button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={onClose}>Close</button><button type="button" className="ck-btn ck-btn-g" disabled={busy || !current} onClick={() => void save()}>Save contact</button></>}>
    {error && <p role="alert">{error}</p>}{!current && !error && <p role="status">Loading contact…</p>}
    <div className="ck-wa-form"><Field label="WhatsApp number"><input type="tel" autoComplete="tel" value={phone} maxLength={16} disabled={busy || !current} onChange={e => {setPhone(e.target.value);setConfirmed(false);}} /></Field>
      <label><input type="checkbox" checked={enabled} disabled={busy || !current} onChange={e => {setEnabled(e.target.checked);setConfirmed(false);}} /> Receive order date alerts</label>
      <label><input type="checkbox" checked={confirmed} disabled={busy || !current} onChange={e => setConfirmed(e.target.checked)} /> I confirm consent for this number to receive order date alerts.</label>
      <p>You can opt out at any time. This preference is separate from your login and other contact details.</p>
    </div>
  </Modal>;
}

export function StaffWhatsappContacts() {
  const { user } = useAuth();const { can } = usePermissions();
  const allowed = user?.role === 'OPERATOR_SUPERADMIN' && can('user:read');
  return allowed ? <StaffContactList key={user.userId} canEdit={can('user:update')} /> : null;
}
function StaffContactList({ canEdit }: { canEdit: boolean }) {
  const [contacts, setContacts] = useState<StaffWhatsappContact[] | null>(null);
  const [editing, setEditing] = useState<StaffWhatsappContact | null>(null);
  const [error, setError] = useState('');const [revision, setRevision] = useState(0);
  useEffect(() => {let active = true;staffWhatsapp.listStaffWhatsappContacts({ limit: 200 }).then(value => {if (active) {setContacts(value);setError('');}}, () => {if (active) setError('Unable to load staff contacts.');});return () => {active = false;};}, [revision]);
  return <section className="ck-wa-card"><h3>Staff WhatsApp contacts</h3><p>Manage ordinary Operators and your own contact. Each enabled number needs consent.</p>
    <button type="button" className="ck-btn ck-btn-ghost" onClick={() => setRevision(v => v + 1)}>Refresh staff contacts</button>
    {error && <p role="alert">{error}</p>}{!contacts && !error && <p role="status">Loading staff contacts…</p>}
    {(contacts ?? []).map(c => <div className="ck-wa-recipient" key={c.userId}><span><strong>{c.fullName}</strong><br />{c.phone || 'No number'} · {c.enabled ? 'Opted in' : 'Opted out'}</span>
      {canEdit && <button type="button" className="ck-btn ck-btn-ghost" onClick={() => setEditing(c)} aria-label={`Edit WhatsApp contact ${c.fullName}`}>Edit</button>}</div>)}
    {contacts?.length === 200 && <p>Showing up to 200 eligible accounts.</p>}
    {editing && <StaffContactDialog key={editing.userId} contact={editing} onClose={() => setEditing(null)} onSaved={() => setRevision(v => v + 1)} />}
  </section>;
}
