import { useEffect, useState } from 'react';
import { Modal } from '../../components/Modal';
import { usePermissions } from '../../hooks/usePermissions';
import { Field } from '../../pages/workspace/ui';
import type { AuthUser } from '../../types/auth';
import type { TelegramDestination, TelegramInvitation, TelegramLinkSpec, TelegramSettings } from '../../generated/telegramClient';
import { setupApi, type OperatorUser, type SchoolOption, type VendorView } from '../orders/vendors/api';
import { httpStatus, readDestinations, readInvitation, telegram, workflowError } from './api';
import { indiaText } from './time';

type Choices = { operators: OperatorUser[]; schools: SchoolOption[]; vendors: VendorView[] };
export function InvitationView({ invitation, onClose }: { invitation: TelegramInvitation; onClose: () => void }) {
  return <div className="ck-tg-note ck-tg-invitation"><div><strong>{invitation.kind === 'GROUP' ? 'Add the company bot to the group' : 'Invitation ready'}</strong><p>{invitation.kind === 'GROUP' ? 'A group administrator opens this link, chooses the group and confirms adding the bot.' : 'Send this invitation only to its intended recipient. They must open it and press Start.'}</p><a className="ck-btn ck-btn-g" href={invitation.url} target="_blank" rel="noreferrer">{invitation.kind === 'GROUP' ? 'Open Telegram and choose a group' : 'Open Telegram and press Start'}</a><p className="ck-tg-muted">One use · Expires {indiaText(invitation.expiresAt)} IST. Then sync registrations or wait for the scheduled sync.</p></div><button type="button" className="ck-btn ck-btn-ghost" onClick={onClose}>Dismiss invitation</button></div>;
}
export function Destinations({ user, settings, destinations, canManage, onRefresh }: { user: AuthUser; settings: TelegramSettings; destinations: TelegramDestination[]; canManage: boolean; onRefresh: () => void }) {
  const { can } = usePermissions();const canUsers = can('user:read'), canSchools = can('school:read'), canVendors = can('notebook-tracker:read');
  const [choices, setChoices] = useState<Choices>({ operators: [], schools: [], vendors: [] });const [loadError, setLoadError] = useState('');
  const [invite, setInvite] = useState(false);const [editing, setEditing] = useState<TelegramDestination | null>(null);
  useEffect(() => {
    if (!canManage) return;let active = true;
    Promise.allSettled([canUsers ? setupApi.operatorUsers() : Promise.resolve([]), canSchools ? setupApi.schools() : Promise.resolve([]), canVendors ? setupApi.vendors() : Promise.resolve([])]).then(([operators, schools, vendors]) => {
      if (!active) return;setChoices({ operators: operators.status === 'fulfilled' ? operators.value : [], schools: schools.status === 'fulfilled' ? schools.value : [], vendors: vendors.status === 'fulfilled' ? vendors.value.filter(v => v.active) : [] });
      if ([operators, schools, vendors].some(v => v.status === 'rejected')) setLoadError('Some directory choices are unavailable. Existing access is kept; refresh before changing those selections.');
    });return () => {active = false;};
  }, [canManage, canUsers, canSchools, canVendors]);
  return <section className="ck-tg-card"><div className="ck-tg-destination-title"><div><span className="ck-tg-kicker">REGISTERED DESTINATIONS</span><h3>Groups and people you can reach.</h3><p>{canManage ? 'Connect destinations, name them clearly and grant Operator access.' : 'Your Operator Superadmin controls access. Connect your own Telegram using the button above.'}</p></div>{canManage && <button type="button" className="ck-btn ck-btn-g" disabled={!settings.verified} onClick={() => setInvite(true)}>Connect a destination</button>}</div>
    {loadError && <p role="alert">{loadError}</p>}{!destinations.length && <p>No registered destinations yet. Use an invitation, then sync registrations.</p>}
    <ul className="ck-tg-destinations">{destinations.map(d => <li key={d.id}><div><span className="ck-tg-kicker">{d.kind === 'GROUP' ? 'GROUP' : d.bindingType === 'SCHOOL' ? 'SCHOOL CONTACT' : d.bindingType === 'STAFF' ? 'STAFF' : 'PERSON'}</span><h4>{d.label}</h4><p>{d.chatTitle} · {d.active ? 'Active' : 'Inactive'}</p>{canManage && <p className="ck-tg-muted">{d.grantedUserIds.length} Operator grants</p>}</div>{canManage && <button type="button" className="ck-btn ck-btn-ghost" aria-label={`Edit destination ${d.label}`} onClick={() => setEditing(d)}>Edit</button>}</li>)}</ul>
    <p className="ck-tg-muted">A personal /stop or removing the bot from a group deactivates the destination. A new invitation is required to reconnect it.</p>
    {invite && <InvitationEditor user={user} settings={settings} choices={choices} onClose={() => setInvite(false)} />}
    {editing && <DestinationEditor destination={editing} choices={choices} onClose={() => setEditing(null)} onRefresh={onRefresh} />}
  </section>;
}
const optionalId = (value: string) => value ? Number(value) : null;
function InvitationEditor({ user, settings, choices, onClose }: { user: AuthUser; settings: TelegramSettings; choices: Choices; onClose: () => void }) {
  const [binding, setBinding] = useState<TelegramLinkSpec['bindingType']>('GROUP');const [label, setLabel] = useState('');const [subject, setSubject] = useState('');const [school, setSchool] = useState('');const [vendor, setVendor] = useState('');
  const [invitation, setInvitation] = useState<TelegramInvitation | null>(null);const [busy, setBusy] = useState(false);const [error, setError] = useState('');
  const create = async () => {
    if (busy || invitation) return;if (!label.trim() || label.length > 120 || ['SCHOOL', 'STAFF'].includes(binding) && !subject) {setError('Choose the recipient and a name of up to 120 characters.');return;}
    setBusy(true);setError('');const own = binding === 'STAFF' && Number(subject) === user.userId;
    try {setInvitation(readInvitation(await telegram.createTelegramInvitation({ kind: binding === 'GROUP' ? 'GROUP' : 'PERSON', bindingType: binding, subjectId: ['SCHOOL', 'STAFF'].includes(binding) ? Number(subject) : null, subjectRole: binding === 'STAFF' ? own ? user.role : 'OPERATIONS' : null, label: label.trim(), schoolId: binding === 'SCHOOL' ? Number(subject) : optionalId(school), vendorId: optionalId(vendor) }), settings.username));}
    catch (e) {setError(workflowError(e, 'Unable to create the invitation. Refresh and retry.'));}finally {setBusy(false);}
  };
  return <Modal title="Connect a destination" onClose={onClose} disabled={busy} footer={<><button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={onClose}>Close</button><button type="button" className="ck-btn ck-btn-g" disabled={busy || !!invitation} onClick={() => void create()}>Create invitation</button></>}>
    {error && <p role="alert">{error}</p>}{invitation ? <InvitationView invitation={invitation} onClose={onClose} /> : <div className="ck-tg-form"><Field label="Destination type"><select value={binding} disabled={busy} onChange={e => {setBinding(e.target.value as typeof binding);setSubject('');}}><option value="GROUP">Group</option><option value="SCHOOL">School contact</option><option value="STAFF">Staff member</option><option value="CONTACT">Other person · manual messages</option></select></Field>
      <Field label="Destination name"><input value={label} maxLength={120} disabled={busy} onChange={e => setLabel(e.target.value)} placeholder="For example, Delhi Public School · dispatch" /></Field>
      {binding === 'STAFF' && <Field label="Staff member"><select value={subject} disabled={busy} onChange={e => setSubject(e.target.value)}><option value="">Choose a staff member</option><option value={user.userId}>{user.fullName} · me</option>{choices.operators.filter(op => op.userId !== user.userId).map(op => <option key={op.userId} value={op.userId}>{op.fullName || op.email}</option>)}</select></Field>}
      {binding === 'SCHOOL' ? <Field label="School"><select value={subject} disabled={busy} onChange={e => setSubject(e.target.value)}><option value="">Choose a school</option>{choices.schools.map(s => <option key={s.id} value={s.id}>{s.name}</option>)}</select></Field> : <EntityFields choices={choices} school={school} vendor={vendor} setSchool={setSchool} setVendor={setVendor} disabled={busy} />}
      <p>{binding === 'GROUP' ? 'A group administrator must open the link. The bot can remain a normal group member with permission to send text.' : 'The intended person must open the one-use link and press Start. Replacing a school or staff enrollment invalidates its earlier queued bindings.'}</p><p>Invitations expire in 30 minutes. Keep each link with its intended recipient.</p>
    </div>}
  </Modal>;
}
function EntityFields({ choices, school, vendor, setSchool, setVendor, disabled, fixedSchoolId }: { choices: Choices; school: string; vendor: string; setSchool: (value: string) => void; setVendor: (value: string) => void; disabled: boolean; fixedSchoolId?: number }) {
  return <>{fixedSchoolId != null ? <><Field label="Enrolled school"><input readOnly value={choices.schools.find(s => s.id === fixedSchoolId)?.name ?? `School #${fixedSchoolId}`} /></Field><p>Use a new invitation to change the enrolled school.</p></> : <Field label="School (optional)"><select value={school} disabled={disabled} onChange={e => setSchool(e.target.value)}><option value="">No school mapping</option>{school && !choices.schools.some(s => String(s.id) === school) && <option value={school}>Current school #{school}</option>}{choices.schools.map(s => <option key={s.id} value={s.id}>{s.name}</option>)}</select></Field>}<Field label="Vendor (optional)"><select value={vendor} disabled={disabled} onChange={e => setVendor(e.target.value)}><option value="">No vendor mapping</option>{vendor && !choices.vendors.some(v => String(v.id) === vendor) && <option value={vendor}>Current vendor #{vendor}</option>}{choices.vendors.map(v => <option key={v.id} value={v.id}>{v.name}</option>)}</select></Field></>;
}
function DestinationEditor({ destination: d, choices, onClose, onRefresh }: { destination: TelegramDestination; choices: Choices; onClose: () => void; onRefresh: () => void }) {
  const [label, setLabel] = useState(d.label);const boundSchool = d.bindingType === 'SCHOOL' ? d.subjectId : d.schoolId;const [school, setSchool] = useState(boundSchool == null ? '' : String(boundSchool));const [vendor, setVendor] = useState(d.vendorId == null ? '' : String(d.vendorId));const [active, setActive] = useState(d.active);
  const [grants, setGrants] = useState(d.grantedUserIds);const [busy, setBusy] = useState(false);const [blocked, setBlocked] = useState(false);const [error, setError] = useState('');
  const options = [...choices.operators, ...d.grantedUserIds.filter(id => !choices.operators.some(op => op.userId === id)).map(id => ({ userId: id, fullName: `Staff #${id} · not in current directory`, email: '' }))];
  const save = async () => {
    if (busy || blocked) return;if (!label.trim() || label.length > 120) {setError('Enter a destination name of up to 120 characters.');return;}setBusy(true);setError('');
    try {readDestinations([await telegram.updateTelegramDestination({ id: d.id }, { label: label.trim(), schoolId: optionalId(school), vendorId: optionalId(vendor), active, grantedUserIds: grants, expectedVersion: d.version })]);onRefresh();onClose();}
    catch (e) {if (httpStatus(e) === 409) {setBlocked(true);onRefresh();setError('Destination changed. Close and review its current details before saving again.');}else setError(workflowError(e, 'Unable to confirm this change. Refresh before repeating it.'));}finally {setBusy(false);}
  };
  return <Modal title={`Edit destination: ${d.label}`} onClose={onClose} disabled={busy} subtitle="Mapping and access changes invalidate older queued bindings." footer={<><button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={onClose}>Close</button><button type="button" className="ck-btn ck-btn-g" disabled={busy || blocked} onClick={() => void save()}>Save destination</button></>}>
    {error && <p role="alert">{error}</p>}<div className="ck-tg-form"><Field label="Destination name"><input value={label} maxLength={120} disabled={busy || blocked} onChange={e => setLabel(e.target.value)} /></Field><EntityFields choices={choices} school={school} vendor={vendor} setSchool={setSchool} setVendor={setVendor} disabled={busy || blocked} fixedSchoolId={d.bindingType === 'SCHOOL' ? d.subjectId ?? undefined : undefined} />
      <label className="ck-tg-check"><input type="checkbox" checked={active} disabled={busy || blocked || !d.active} onChange={e => setActive(e.target.checked)} />Active destination</label>{!d.active && <p>Use a new invitation to reconnect this destination.</p>}
      <fieldset className="ck-tg-grants"><legend>Operators who can use this destination</legend>{!options.length && <p>No Operator directory choices available. Existing grants are kept.</p>}{options.map(op => <label className="ck-tg-check" key={op.userId}><input type="checkbox" checked={grants.includes(op.userId)} disabled={busy || blocked} onChange={e => setGrants(current => e.target.checked ? [...current, op.userId] : current.filter(id => id !== op.userId))} />{op.fullName || op.email}</label>)}</fieldset>
    </div>
  </Modal>;
}
