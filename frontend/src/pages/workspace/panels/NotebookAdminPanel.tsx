import { useCallback, useEffect, useId, useRef, useState, type KeyboardEvent } from 'react';
import { ExternalLink, RefreshCw } from 'lucide-react';
import { Modal } from '../../../components/Modal';
import { useAuth } from '../../../contexts/AuthContext';
import { usePermissions } from '../../../hooks/usePermissions';
import { INVALID_INVITE_MESSAGE, normaliseInvite, safeInviteHref } from '../../../features/orders/shared/invite';
import {
  setupApi, workflowError, type InternalApprovalGroupView, type ItemGroupLinkView, type OperatorRow, type SchoolGroupTarget,
  type SchoolOption, type SlaUnit,
} from '../../../features/orders/vendors/api';
import { timingChoices, timingSteps, type TimingProfile } from '../../../features/orders/vendors/timings';
import { GroupLinkHistory } from '../../../features/orders/vendors/GroupLinkHistory';
import { GroupLinkImport } from '../../../features/orders/vendors/GroupLinkImport';
import { VendorDirectory } from '../../../features/orders/vendors/VendorDirectory';
import '../../../features/orders/vendors/setup.css';

function useAction() {
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const run = async (operation: () => Promise<unknown>, done: string) => {
    setError(''); setNotice('');
    try { await operation(); setNotice(done); return true; } catch (e) { setError(workflowError(e)); return false; }
  };
  return { error, notice, run };
}

/**
 * A list the set-up reads from a service: null until it arrives, and an error (never an empty list) when it cannot load,
 * so "nothing here" is only ever said when the service said so. `load` must be stable between renders.
 */
function useList<T>(load: () => Promise<T[]>, failure: string) {
  const [rows, setRows] = useState<T[] | null>(null);
  const [error, setError] = useState('');
  const latest = useRef(0);
  const reload = useCallback(async () => {
    const request = ++latest.current;
    try { const next = await load(); if (request === latest.current) { setRows(next); setError(''); } }
    catch (e) { if (request === latest.current) setError(workflowError(e, failure)); }
  }, [load, failure]);
  useEffect(() => { setRows(null); setError(''); void reload(); }, [reload]);
  return { rows, error, reload };
}

function Messages({ error, notice }: { error: string; notice: string }) {
  return <>{error && <p className="ck-setup-error" role="alert">{error}</p>}{notice && <p className="ck-setup-notice" role="status">{notice}</p>}</>;
}

function LoadFailure({ message, onRetry }: { message: string; onRetry: () => void }) {
  return (
    <div className="ck-alert ck-alert-re">
      <span role="alert">{message}</span>
      <button type="button" className="ck-btn ck-btn-ghost" onClick={onRetry}><RefreshCw size={15} aria-hidden="true" /> Retry</button>
    </div>
  );
}

/** "4 hours · 24/7" or "2 working days · Mon–Fri" (design D23); hour slots run around the clock. */
function slaText(sla: { value: number; unit: SlaUnit } | null | undefined): string {
  if (!sla) return 'No timer';
  if (sla.unit === 'WORKING_DAYS') return `${sla.value} working ${sla.value === 1 ? 'day' : 'days'} · Mon–Fri`;
  return `${sla.value} ${sla.value === 1 ? 'hour' : 'hours'} · 24/7`;
}

const validSlaValue = (value: string) => /^\d+$/.test(value) && Number(value) >= 1 && Number(value) <= 9999;

interface SlaDraft { value: string; unit: SlaUnit }

/** Value, unit and Save on one line, wrapping only when the cell is too narrow; every control is labelled by its step. */
function SlaEditor({ step, label, draft, onChange, onSave }: {
  step: number; label: string; draft: SlaDraft; onChange: (draft: SlaDraft) => void; onSave: () => void;
}) {
  return (
    <div className="ck-setup-slot">
      <input className="ck-setup-slot-value" aria-label={`${label} value for step ${step}`} inputMode="numeric" value={draft.value}
        onChange={(e) => onChange({ ...draft, value: e.target.value })} />
      <select className="ck-setup-slot-unit" aria-label={`${label} unit for step ${step}`} value={draft.unit}
        onChange={(e) => onChange({ ...draft, unit: e.target.value as SlaUnit })}>
        <option value="HOURS">hours</option><option value="WORKING_DAYS">working days</option>
      </select>
      <button type="button" className="ck-btn ck-btn-g ck-btn-sm" aria-label={`Save ${label.toLowerCase()} for step ${step}`}
        disabled={!validSlaValue(draft.value)} onClick={onSave}>Save</button>
    </div>
  );
}

function OperatorsTab({ schools }: { schools: SchoolOption[] }) {
  const operators = useList(setupApi.operators, 'Unable to load the operator assignments.');
  const users = useList(setupApi.operatorUsers, 'Unable to load the operators.');
  const categories = useList(setupApi.categories, 'Unable to load the catalogue items.');
  const [form, setForm] = useState({ userId: '', schoolId: '', category: '' });
  const [created, setCreated] = useState({ schoolId: '', category: '', fullName: '', email: '', temporaryPassword: '' });
  const [revoking, setRevoking] = useState<OperatorRow | null>(null);
  const [revokeBusy, setRevokeBusy] = useState(false);
  const { error, notice, run } = useAction();
  const categoryOptions = (categories.rows ?? []).map((c) => <option key={c.code} value={c.code}>{c.label}</option>);
  const name = (id: number) => schools.find((s) => s.id === id)?.name ?? `School ${id}`;
  const scope = (row: OperatorRow) => row.catalogCategory ? (categories.rows?.find((c) => c.code === row.catalogCategory)?.label ?? row.catalogCategory) : 'School-wide';
  const revoke = async (row: OperatorRow) => {
    setRevokeBusy(true);
    await run(async () => { await setupApi.revokeAssignment(row.userId, row.assignmentId); await operators.reload(); }, 'Assignment revoked.');
    setRevokeBusy(false); setRevoking(null);
  };
  return (
    <section className="ck-setup-section">
      <div className="ck-setup-block">
        <h3>Operator assignments</h3>
        <p className="ck-setup-muted">A school-wide operator handles every workflow order of the school; an item-specific one only the item named here.</p>
        {operators.error ? <LoadFailure message={operators.error} onRetry={() => void operators.reload()} /> : (
          <div className="ck-table-wrap"><table className="ck-table">
            <thead><tr><th>Operator</th><th>School</th><th>Scope</th><th><span className="ck-sr-only">Actions</span></th></tr></thead>
            <tbody>{operators.rows === null ? <tr><td colSpan={4} className="ck-setup-muted">Loading operator assignments…</td></tr>
              : operators.rows.length === 0 ? <tr><td colSpan={4} className="ck-setup-muted">No operator assignments.</td></tr>
                : operators.rows.map((r) => (
                  <tr key={r.assignmentId}><td>{r.fullName}<div className="ck-setup-muted">{r.email}</div></td><td>{name(r.schoolId)}</td>
                    <td>{scope(r)}</td>
                    <td><button type="button" className="ck-btn ck-btn-ghost" aria-label={`Revoke ${r.fullName} at ${name(r.schoolId)}`} onClick={() => setRevoking(r)}>Revoke</button></td></tr>
                ))}</tbody>
          </table></div>
        )}
        {users.error && <LoadFailure message={users.error} onRetry={() => void users.reload()} />}
        {categories.error && <LoadFailure message={categories.error} onRetry={() => void categories.reload()} />}
      </div>
      <div className="ck-setup-block">
        <h4>Scope an operator to one catalogue item at a school</h4>
        <div className="ck-setup-fields">
          <label className="field">Operator
            <select value={form.userId} onChange={(e) => setForm({ ...form, userId: e.target.value })}>
              <option value="">Select operator…</option>{(users.rows ?? []).map((u) => <option key={u.userId} value={u.userId}>{u.fullName || u.email}{u.fullName && u.email ? ` · ${u.email}` : ''}</option>)}
            </select>
          </label>
          <label className="field">School to scope
            <select value={form.schoolId} onChange={(e) => setForm({ ...form, schoolId: e.target.value })}>
              <option value="">Select school…</option>{schools.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
            </select>
          </label>
          <label className="field">Catalogue item
            <select value={form.category} onChange={(e) => setForm({ ...form, category: e.target.value })}>
              <option value="">Select item…</option>{categoryOptions}
            </select>
          </label>
        </div>
        <div className="ck-setup-actions">
          <button type="button" className="ck-btn ck-btn-g" disabled={!form.userId || !form.schoolId || !form.category}
            onClick={() => void run(async () => { await setupApi.scopeOperator(Number(form.userId), Number(form.schoolId), form.category); await operators.reload(); }, 'Operator scoped.')}>Assign scope</button>
        </div>
      </div>
      <div className="ck-setup-block">
        <h4>Create a new item-specific operator</h4>
        <div className="ck-setup-fields">
          <label className="field">School
            <select aria-label="School for new operator" value={created.schoolId} onChange={(e) => setCreated({ ...created, schoolId: e.target.value })}>
              <option value="">Select school…</option>{schools.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
            </select>
          </label>
          <label className="field">Catalogue item for new operator
            <select value={created.category} onChange={(e) => setCreated({ ...created, category: e.target.value })}>
              <option value="">Select item…</option>{categoryOptions}
            </select>
          </label>
          <label className="field">Full name<input value={created.fullName} onChange={(e) => setCreated({ ...created, fullName: e.target.value })} /></label>
          <label className="field">Email<input type="email" value={created.email} onChange={(e) => setCreated({ ...created, email: e.target.value })} /></label>
          <label className="field">Temporary password<input type="password" autoComplete="new-password" value={created.temporaryPassword} onChange={(e) => setCreated({ ...created, temporaryPassword: e.target.value })} /></label>
        </div>
        <div className="ck-setup-actions">
          <button type="button" className="ck-btn ck-btn-g" disabled={!created.schoolId || !created.category || !created.fullName.trim() || !created.email.trim() || !created.temporaryPassword}
            onClick={() => void run(async () => {
              await setupApi.createScopedOperator(Number(created.schoolId), { fullName: created.fullName.trim(), email: created.email.trim(), temporaryPassword: created.temporaryPassword }, created.category);
              setCreated({ schoolId: '', category: '', fullName: '', email: '', temporaryPassword: '' });
              await operators.reload(); await users.reload();
            }, 'Operator created for that item at that school.')}>Create operator</button>
        </div>
      </div>
      <Messages error={error} notice={notice} />
      {revoking && (
        <Modal title="Revoke operator assignment" disabled={revokeBusy} onClose={() => setRevoking(null)} footer={<>
          <button type="button" className="ck-btn ck-btn-ghost" disabled={revokeBusy} onClick={() => setRevoking(null)}>Cancel</button>
          <button type="button" className="ck-btn ck-btn-re" disabled={revokeBusy} onClick={() => void revoke(revoking)}>Revoke assignment</button>
        </>}>
          <p><strong>{revoking.fullName}</strong> ({revoking.email}) will no longer handle {revoking.catalogCategory ? `${scope(revoking)} orders` : 'orders'} at {name(revoking.schoolId)}.</p>
        </Modal>
      )}
    </section>
  );
}

function DesignersTab() {
  const designers = useList(setupApi.designers, 'Unable to load the designers.');
  const [form, setForm] = useState({ name: '', phone: '' });
  const { error, notice, run } = useAction();
  return (
    <section className="ck-setup-section">
      <div className="ck-setup-block">
        <h3>Designers</h3>
        <p className="ck-setup-muted">Chosen per order on the School & vendor tab; inactive designers stay on the orders that already have them.</p>
        {designers.error ? <LoadFailure message={designers.error} onRetry={() => void designers.reload()} /> : (
          <div className="ck-table-wrap"><table className="ck-table">
            <thead><tr><th>Name</th><th>Phone</th><th>Status</th><th><span className="ck-sr-only">Actions</span></th></tr></thead>
            <tbody>{designers.rows === null ? <tr><td colSpan={4} className="ck-setup-muted">Loading designers…</td></tr>
              : designers.rows.length === 0 ? <tr><td colSpan={4} className="ck-setup-muted">No designers yet.</td></tr>
                : designers.rows.map((d) => (
                  <tr key={d.id}><td>{d.name}</td><td>{d.phone ?? '—'}</td><td>{d.active ? 'Active' : 'Inactive'}</td>
                    <td><button type="button" className="ck-btn ck-btn-ghost" aria-label={`${d.active ? 'Deactivate' : 'Activate'} ${d.name}`}
                      onClick={() => void run(async () => { await setupApi.updateDesigner(d.id, { name: d.name, phone: d.phone, active: !d.active }); await designers.reload(); }, d.active ? 'Designer deactivated.' : 'Designer activated.')}>{d.active ? 'Deactivate' : 'Activate'}</button></td></tr>
                ))}</tbody>
          </table></div>
        )}
      </div>
      <div className="ck-setup-block">
        <h4>Add a designer</h4>
        <div className="ck-setup-fields">
          <label className="field">Name<input value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} /></label>
          <label className="field">Phone<input type="tel" value={form.phone} onChange={(e) => setForm({ ...form, phone: e.target.value })} /></label>
        </div>
        <div className="ck-setup-actions">
          <button type="button" className="ck-btn ck-btn-g" disabled={!form.name.trim() || !form.phone.trim()}
            onClick={() => void run(async () => { await setupApi.createDesigner(form.name.trim(), form.phone.trim()); setForm({ name: '', phone: '' }); await designers.reload(); }, 'Designer added.')}>Add designer</button>
        </div>
      </div>
      <Messages error={error} notice={notice} />
    </section>
  );
}

function TimeSlotsTab({ schools }: { schools: SchoolOption[] }) {
  const categories = useList(setupApi.timingCategories, 'Unable to load the catalogue categories.');
  const [selected, setSelected] = useState('');
  const choices = timingChoices(categories.rows ?? []);
  const choice = choices.find(row => row.key === selected && !row.disabled) ?? choices.find(row => !row.disabled);
  return <section className="ck-setup-section">
    <div className="ck-setup-block">
      <h3>Time slots per step</h3>
      <p className="ck-setup-muted">Hour slots use continuous elapsed time, including weekends. Working-day slots run Monday to Friday. A new time slot applies to stages that start after it is saved.</p>
      <p className="ck-setup-muted">Each category and notebook variant has independent timings.</p>
      {categories.error ? <LoadFailure message={categories.error} onRetry={() => void categories.reload()} />
        : categories.rows === null ? <p role="status">Loading categories…</p>
        : <label className="field">Workflow template
          <select value={choice?.key ?? ''} onChange={event => setSelected(event.target.value)}>
            {!choice && <option value="">No configured workflows</option>}
            {choices.map(row => <option key={row.key} value={row.key} disabled={row.disabled}>{row.label}</option>)}
          </select>
        </label>}
    </div>
    {choice?.definitionId && <TimingEditor key={choice.key} label={choice.label} schools={schools}
      scope={{definitionId:choice.definitionId,categoryCode:choice.categoryCode,customised:choice.customised}} />}
  </section>;
}

const timingDraft = (drafts: Record<number,SlaDraft>, step: number, sla: {value:number;unit:SlaUnit}|null|undefined): SlaDraft =>
  drafts[step] ?? {value:sla ? String(sla.value) : '',unit:sla?.unit ?? 'HOURS'};

/** A distinct mounted editor per category/variant prevents old reads and drafts crossing selections. */
function TimingEditor({scope,label,schools}:{scope:TimingProfile;label:string;schools:SchoolOption[]}) {
  const loadTemplate = useCallback(async () => [await setupApi.timingTemplate(scope)], [scope.definitionId,scope.categoryCode,scope.customised]);
  const templates = useList(loadTemplate,'Unable to load the workflow template.');
  const template = templates.rows?.[0];
  const [defaults,setDefaults] = useState<Record<number,SlaDraft>>({});
  const [schoolId,setSchoolId] = useState('');
  const [revision,setRevision] = useState(0);
  const {error,notice,run} = useAction();
  return <>
    <div className="ck-setup-block">
      <h4>Default for every school</h4>
      {templates.error ? <LoadFailure message={templates.error} onRetry={() => void templates.reload()} />
        : !template ? <p role="status">Loading template…</p>
        : <div className="ck-table-wrap"><table className="ck-table">
          <caption className="ck-sr-only">Default time slots of {label}</caption>
          <thead><tr><th>Step</th><th>Default</th><th>Change to</th></tr></thead>
          <tbody>{timingSteps(template,scope.customised).map(step => <tr key={step.order}>
            <td>{step.order}. {step.title}{step.customisedOnly && <span className="ck-setup-step-note">Customised orders only</span>}</td>
            <td>{slaText(step.defaultSla)}</td>
            <td><SlaEditor step={step.order} label="Default" draft={timingDraft(defaults,step.order,step.defaultSla)}
              onChange={draft => setDefaults({...defaults,[step.order]:draft})}
              onSave={() => {
                const draft=timingDraft(defaults,step.order,step.defaultSla);
                void run(async () => {
                  await setupApi.setTimingDefault(scope,step.order,Number(draft.value),draft.unit);
                  await templates.reload();setRevision(value => value+1);
                },`Step ${step.order} default saved.`);
              }} /></td>
          </tr>)}</tbody>
        </table></div>}
    </div>
    <Messages error={error} notice={notice} />
    <div className="ck-setup-block">
      <h4>School overrides</h4>
      <label className="field">School<select value={schoolId} onChange={event => setSchoolId(event.target.value)}>
        <option value="">Select school…</option>{schools.map(school => <option key={school.id} value={school.id}>{school.name}</option>)}
      </select></label>
      {schoolId && <SchoolTimingEditor key={schoolId} scope={scope} schoolId={Number(schoolId)} revision={revision} />}
    </div>
  </>;
}

function SchoolTimingEditor({scope,schoolId,revision}:{scope:TimingProfile;schoolId:number;revision:number}) {
  const loadSlots = useCallback(() => setupApi.timingSlots(schoolId,scope),[schoolId,scope.definitionId,scope.categoryCode,scope.customised,revision]);
  const slots=useList(loadSlots,'Unable to load the time slots.');
  const [drafts,setDrafts]=useState<Record<number,SlaDraft>>({});
  const {error,notice,run}=useAction();
  return <>
    {slots.error ? <LoadFailure message={slots.error} onRetry={() => void slots.reload()} />
      : slots.rows===null ? <p role="status">Loading time slots…</p>
      : <div className="ck-table-wrap"><table className="ck-table">
        <caption className="ck-sr-only">Time slots at the chosen school</caption>
        <thead><tr><th>Step</th><th>Current</th><th>Source</th><th>Change to</th><th><span className="ck-sr-only">Actions</span></th></tr></thead>
        <tbody>{slots.rows.map(row => <tr key={row.step}>
          <td>{row.step}. {row.title}</td><td>{slaText(row.effective)}</td><td>{row.overridden ? 'School override' : 'Default'}</td>
          <td><SlaEditor step={row.step} label="School" draft={timingDraft(drafts,row.step,row.effective)}
            onChange={draft => setDrafts({...drafts,[row.step]:draft})}
            onSave={() => {
              const draft=timingDraft(drafts,row.step,row.effective);
              void run(async () => {await setupApi.setTimingSlot(schoolId,scope,row.step,Number(draft.value),draft.unit);await slots.reload();},`Step ${row.step} time slot saved.`);
            }} /></td>
          <td>{row.overridden && <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" aria-label={`Use the default for step ${row.step}`}
            onClick={() => void run(async () => {
              await setupApi.clearTimingSlot(schoolId,scope,row.step);
              setDrafts(({[row.step]:_cleared,...rest}) => rest);await slots.reload();
            },`Step ${row.step} back to default.`)}>Use default</button>}</td>
        </tr>)}</tbody>
      </table></div>}
    <Messages error={error} notice={notice} />
  </>;
}

/** One WhatsApp group link: the saved link to open, and (when editable) an input whose empty value removes it. */
function GroupLinkRow({ label, saved, value, saving, onChange, onSave }: {
  label: string; saved: string | null; value: string; saving: boolean; onChange: (value: string) => void; onSave: () => void;
}) {
  const ids = useId();
  const trimmed = value.trim();
  const invalid = trimmed !== '' && !normaliseInvite(trimmed);
  const href = safeInviteHref(saved);
  const unchanged = (trimmed ? normaliseInvite(trimmed) : '') === (saved ?? '');
  const verb = saving ? 'Saving…' : !trimmed && saved ? 'Remove' : 'Save';
  return (
    <div className="ck-setup-group" role="group" aria-labelledby={`${ids}-label`}>
      <strong id={`${ids}-label`}>{label}</strong>
      {href ? <a href={href} target="_blank" rel="noopener noreferrer">Open {label.toLowerCase()} <ExternalLink size={14} aria-hidden="true" /></a>
        : <span className="ck-setup-muted">Not set</span>}
      <div className="ck-setup-group-edit">
        <input aria-label={`${label} invite link`} type="url" inputMode="url" placeholder="https://chat.whatsapp.com/…" value={value} disabled={saving}
          aria-invalid={invalid || undefined} aria-describedby={invalid ? `${ids}-error` : undefined} onChange={(e) => onChange(e.target.value)} />
        <button type="button" className="ck-btn ck-btn-ghost" disabled={saving || invalid || unchanged} aria-label={`${verb.replace('…', '')} ${label.toLowerCase()} link`}
          onClick={onSave}>{verb}</button>
        {invalid && <span id={`${ids}-error`} className="ck-setup-error">{INVALID_INVITE_MESSAGE} Leave it empty to remove the link.</span>}
      </div>
    </div>
  );
}

const SCHOOL_TARGETS: ReadonlyArray<{ key: SchoolGroupTarget; label: string }> = [
  { key: 'SCHOOL_GROUP', label: 'School group' },
  { key: 'INTERNAL_APPROVAL', label: 'School internal approval group' },
];

/**
 * A school's own group per item (D34): it replaces the school group on that item's orders at the school. Operators save
 * one from an order when the school has no group; here superadmin sees, changes, removes and adds them. The parent mounts
 * one per school (keyed by it), so nothing typed or still saving for one school can land on another.
 */
function ItemGroups({ schoolId, attempt, categories, categoriesFailed, run, onSaved }: {
  schoolId: number; attempt: number; categories: Array<{ code: string; label: string; active: boolean }> | null; categoriesFailed: boolean;
  run: (operation: () => Promise<unknown>, done: string) => Promise<boolean>; onSaved: () => void;
}) {
  const [rows, setRows] = useState<ItemGroupLinkView[] | null>(null);
  const [loadError, setLoadError] = useState('');
  const [retry, setRetry] = useState(0);
  const [inputs, setInputs] = useState<Record<string, string>>({});
  const [saving, setSaving] = useState<string | null>(null);
  const [newItem, setNewItem] = useState('');
  const [newLink, setNewLink] = useState('');
  const heading = useRef<HTMLHeadingElement>(null);
  const ids = useId();

  useEffect(() => {
    let active = true;
    setRows(null); setLoadError('');
    setupApi.schoolItemGroups(schoolId).then(
      (next) => { if (active) { setRows(next); setInputs(Object.fromEntries(next.map((row) => [row.categoryCode, row.inviteUrl]))); } },
      (e: unknown) => { if (active) setLoadError(workflowError(e, "Unable to load the school's item groups.")); },
    );
    return () => { active = false; };
  }, [schoolId, attempt, retry]);

  const label = (code: string) => `${categories?.find((category) => category.code === code)?.label ?? code} group`;
  const save = async (code: string, text: string) => {
    const trimmed = text.trim();
    setSaving(code);
    const saved = await run(async () => {
      const next = await setupApi.saveSchoolItemGroup(schoolId, code, trimmed ? normaliseInvite(trimmed) ?? trimmed : '');
      setRows(next); setInputs(Object.fromEntries(next.map((row) => [row.categoryCode, row.inviteUrl])));
    }, trimmed ? `${label(code)} link saved.` : `${label(code)} link removed.`);
    setSaving(null);
    if (saved) onSaved();
    // A removed row takes its focused button with it; keep the keyboard in this section.
    if (saved && !trimmed) heading.current?.focus();
    return saved;
  };

  if (loadError) return <LoadFailure message={loadError} onRetry={() => setRetry((value) => value + 1)} />;
  if (rows === null) return <p className="ck-setup-muted" role="status">Loading the item groups…</p>;
  // New groups only for items the catalogue still offers; saved ones are listed whatever the item's state.
  const free = (categories ?? []).filter((category) => category.active && !rows.some((row) => row.categoryCode === category.code));
  const newInvalid = newLink.trim() !== '' && !normaliseInvite(newLink.trim());
  const newChosen = free.some((category) => category.code === newItem);
  return (
    <div className="ck-setup-block">
      <h4 ref={heading} tabIndex={-1}>Item groups at this school</h4>
      <p className="ck-setup-muted">An item&apos;s own group replaces the school group on that item&apos;s orders here. Operators can also save one from an order when the school has no group.</p>
      {rows.length === 0 && <p className="ck-setup-muted">No item has its own group at this school.</p>}
      {rows.map((row) => (
        <GroupLinkRow key={row.categoryCode} label={label(row.categoryCode)} saved={row.inviteUrl} value={inputs[row.categoryCode] ?? ''}
          saving={saving === row.categoryCode} onChange={(value) => setInputs((current) => ({ ...current, [row.categoryCode]: value }))}
          onSave={() => void save(row.categoryCode, inputs[row.categoryCode] ?? '')} />
      ))}
      {categories === null ? !categoriesFailed && <p className="ck-setup-muted" role="status">Loading the items…</p> : free.length > 0 && (
        <div className="ck-setup-group" role="group" aria-labelledby={`${ids}-add`}>
          <strong id={`${ids}-add`}>Add an item group</strong>
          <div className="ck-setup-group-edit">
            <select aria-label="Item" value={newItem} disabled={saving !== null} onChange={(e) => setNewItem(e.target.value)}>
              <option value="">Select item…</option>{free.map((category) => <option key={category.code} value={category.code}>{category.label}</option>)}
            </select>
            <input aria-label="New item group invite link" type="url" inputMode="url" placeholder="https://chat.whatsapp.com/…" value={newLink}
              disabled={saving !== null} aria-invalid={newInvalid || undefined} aria-describedby={newInvalid ? `${ids}-add-error` : undefined}
              onChange={(e) => setNewLink(e.target.value)} />
            <button type="button" className="ck-btn ck-btn-ghost" disabled={saving !== null || !newChosen || !newLink.trim() || newInvalid}
              onClick={() => void save(newItem, newLink).then((saved) => { if (saved) { setNewItem(''); setNewLink(''); } })}>Add item group</button>
            {newInvalid && <span id={`${ids}-add-error`} className="ck-setup-error">{INVALID_INVITE_MESSAGE}</span>}
          </div>
        </div>
      )}
    </div>
  );
}

function GroupsTab({ schools }: { schools: SchoolOption[] }) {
  const [global, setGlobal] = useState<InternalApprovalGroupView | null>(null);
  const [globalError, setGlobalError] = useState('');
  const [globalInput, setGlobalInput] = useState('');
  const [globalAttempt, setGlobalAttempt] = useState(0);
  const [schoolId, setSchoolId] = useState('');
  const [links, setLinks] = useState<Record<string, string> | null>(null);
  const [linksError, setLinksError] = useState('');
  const [inputs, setInputs] = useState<Record<string, string>>({});
  const [linksAttempt, setLinksAttempt] = useState(0);
  const [saving, setSaving] = useState<string | null>(null);
  // Bumped after every save on this tab, so the change history shows it.
  const [saves, setSaves] = useState(0);
  const saved = () => setSaves((value) => value + 1);
  const { error, notice, run } = useAction();
  const categories = useList(setupApi.allCategories, 'Unable to load the items.');

  useEffect(() => {
    let active = true;
    setGlobalError('');
    setupApi.internalApprovalGroup().then(
      (view) => { if (active) { setGlobal(view); setGlobalInput(view.inviteUrl ?? ''); } },
      (e: unknown) => { if (active) setGlobalError(workflowError(e, 'Unable to load the internal approval group.')); },
    );
    return () => { active = false; };
  }, [globalAttempt]);

  useEffect(() => {
    if (!schoolId) { setLinks(null); return undefined; }
    let active = true;
    setLinks(null); setLinksError('');
    setupApi.schoolGroups(Number(schoolId)).then(
      (next) => { if (active) { setLinks(next); setInputs(Object.fromEntries(SCHOOL_TARGETS.map(({ key }) => [key, next[key] ?? '']))); } },
      (e: unknown) => { if (active) setLinksError(workflowError(e, 'Unable to load the school groups.')); },
    );
    return () => { active = false; };
  }, [schoolId, linksAttempt]);

  const saveGlobal = async () => {
    const trimmed = globalInput.trim();
    setSaving('GLOBAL');
    const done = await run(async () => {
      const view = await setupApi.setInternalApprovalGroup(trimmed ? normaliseInvite(trimmed) : null);
      setGlobal(view); setGlobalInput(view.inviteUrl ?? '');
    }, trimmed ? 'Internal approval group saved.' : 'Internal approval group removed.');
    setSaving(null);
    if (done) saved();
  };
  const saveSchool = async (target: SchoolGroupTarget, label: string) => {
    const trimmed = (inputs[target] ?? '').trim();
    setSaving(target);
    const done = await run(async () => {
      const next = await setupApi.saveSchoolGroup(Number(schoolId), target, trimmed ? normaliseInvite(trimmed) ?? trimmed : '');
      setLinks(next); setInputs((current) => ({ ...current, [target]: next[target] ?? '' }));
    }, trimmed ? `${label} link saved.` : `${label} link removed.`);
    setSaving(null);
    if (done) saved();
  };

  return (
    <section className="ck-setup-section">
      <div className="ck-setup-block">
        <h3>Internal approval group</h3>
        <p className="ck-setup-muted">One WhatsApp group for internal review and approval, opened from Pre-Print Quality Check and Final Approval. A school's own internal approval group, where one is set below, is used instead for that school.</p>
        {globalError ? <LoadFailure message={globalError} onRetry={() => setGlobalAttempt((value) => value + 1)} />
          : global === null ? <p className="ck-setup-muted" role="status">Loading the internal approval group…</p>
            : <GroupLinkRow label="Internal approval group" saved={global.inviteUrl} value={globalInput} saving={saving === 'GLOBAL'}
              onChange={setGlobalInput} onSave={() => void saveGlobal()} />}
      </div>
      <div className="ck-setup-block">
        <h3>School groups</h3>
        <p className="ck-setup-muted">Each school's WhatsApp group is opened from the order's School Group Chat card. Vendor groups are kept on each vendor, under Vendors.</p>
        <div className="ck-setup-fields">
          <label className="field">School
            <select value={schoolId} onChange={(e) => setSchoolId(e.target.value)}>
              <option value="">Select school…</option>{schools.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
            </select>
          </label>
        </div>
        {schoolId && linksError && <LoadFailure message={linksError} onRetry={() => setLinksAttempt((value) => value + 1)} />}
        {schoolId && !linksError && links === null && <p className="ck-setup-muted" role="status">Loading the school groups…</p>}
        {schoolId && links && SCHOOL_TARGETS.map(({ key, label }) => (
          <GroupLinkRow key={key} label={label} saved={links[key] ?? null} value={inputs[key] ?? ''} saving={saving === key}
            onChange={(value) => setInputs((current) => ({ ...current, [key]: value }))} onSave={() => void saveSchool(key, label)} />
        ))}
        {schoolId && categories.error && <LoadFailure message={categories.error} onRetry={() => void categories.reload()} />}
        {schoolId && <ItemGroups key={schoolId} schoolId={Number(schoolId)} attempt={linksAttempt} categories={categories.rows}
          categoriesFailed={!!categories.error} run={run} onSaved={saved} />}
      </div>
      <Messages error={error} notice={notice} />
      <GroupLinkImport schools={schools} onApplied={() => { setLinksAttempt((value) => value + 1); saved(); }} />
      <GroupLinkHistory schools={schools} categories={categories.rows} refresh={saves} />
    </section>
  );
}

const TABS = [['vendors', 'Vendors'], ['designers', 'Designers'], ['slots', 'Time slots'], ['groups', 'Groups'], ['operators', 'Operators']] as const;
type Tab = typeof TABS[number][0];

function SetupHeading() {
  return (
    <div>
      <h2>Workflow set-up</h2>
      <p className="ck-setup-muted">Suppliers, designers, time slots and groups used by every item's order workflow.</p>
    </div>
  );
}

/**
 * Superadmin's Workflow set-up (design section 4.7, D42): vendors, designers, time slots, WhatsApp groups and operators.
 * The workspace mounts it for platform admins only; anyone else who reaches it is told why, and nothing is fetched.
 */
export function NotebookAdminPanel() {
  const { user } = useAuth();
  const { can } = usePermissions();
  if (user?.role !== 'OPERATOR_SUPERADMIN' || !can('workflow:setup')) {
    return (
      <div className="ck-setup">
        <SetupHeading />
        <p className="ck-setup-muted" role="status">Only an Operator Superadmin with workflow setup access manages workflow set-up. Operators see each order's vendors on its stage cards.</p>
      </div>
    );
  }
  return <WorkflowSetup />;
}

function WorkflowSetup() {
  const [tab, setTab] = useState<Tab>('vendors');
  const schools = useList(setupApi.schools, 'Unable to load the schools.');
  const base = useId();
  const tabs = useRef<Partial<Record<Tab, HTMLButtonElement | null>>>({});
  const tabId = (key: Tab) => `${base}-tab-${key}`;
  const panelId = `${base}-panel`;
  // Arrow keys move between tabs and wrap; Home and End jump to the first and last (WAI-ARIA tabs, automatic activation).
  const onKeyDown = (event: KeyboardEvent<HTMLButtonElement>, index: number) => {
    const last = TABS.length - 1;
    const moves: Partial<Record<string, number>> = { ArrowRight: index === last ? 0 : index + 1, ArrowLeft: index === 0 ? last : index - 1, Home: 0, End: last };
    const next = moves[event.key];
    if (next === undefined) return;
    event.preventDefault();
    const key = TABS[next][0];
    setTab(key); tabs.current[key]?.focus();
  };
  return (
    <div className="ck-setup">
      <SetupHeading />
      {schools.error && <LoadFailure message={schools.error} onRetry={() => void schools.reload()} />}
      <div className="ck-setup-tabs" role="tablist" aria-label="Set-up sections">
        {TABS.map(([key, label], index) => (
          <button key={key} ref={(node) => { tabs.current[key] = node; }} id={tabId(key)} type="button" role="tab" aria-selected={tab === key}
            aria-controls={tab === key ? panelId : undefined} tabIndex={tab === key ? 0 : -1}
            onClick={() => setTab(key)} onKeyDown={(e) => onKeyDown(e, index)}>{label}</button>
        ))}
      </div>
      <div role="tabpanel" id={panelId} aria-labelledby={tabId(tab)} tabIndex={0}>
        {tab === 'vendors' && <VendorDirectory />}
        {tab === 'designers' && <DesignersTab />}
        {tab === 'slots' && <TimeSlotsTab schools={schools.rows ?? []} />}
        {tab === 'groups' && <GroupsTab schools={schools.rows ?? []} />}
        {tab === 'operators' && <OperatorsTab schools={schools.rows ?? []} />}
      </div>
    </div>
  );
}
