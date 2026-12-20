import { useEffect, useRef, useState } from 'react';
import { Field } from '../../pages/workspace/ui';
import type { TelegramDestination, TelegramSettings } from '../../generated/telegramClient';
import { automations, automationTriggers, type Automation, type AutomationChange, type AutomationHistory, type AutomationPreview, type AutomationRole, type AutomationTrigger, type UploadScope } from './automationApi';
import { httpStatus, reasonText, stateLabels, workflowError } from './api';
import { indiaText } from './time';
import { AutomationFilters } from './AutomationFilters';

const roles: [AutomationRole, string][] = [['SCHOOL', 'Enrolled school contact'], ['OPERATOR', 'Assigned Operator'], ['OPERATOR_SUPERADMIN', 'Active Operator Superadmins']];
const initial = (): AutomationChange => ({ requestId: crypto.randomUUID(), expectedVersion: null, name: '', trigger: 'OPERATIONS_IMAGE_UPLOADED', nthUpload: 4, uploadScope: 'SUB_ITEM', includeAdmins: false, categoryCodes: [], schoolIds: [], destinationIds: [], recipientRoles: ['OPERATOR'], portalOrigin: window.location.origin, template: '{school_name}: Order {order_number}, {sub_item}, upload {upload_number} ({filename}).\nReview: {order_link}', delayMinutes: 0, enabled: false, mode: 'DRY_RUN' });
const editable = ({ id: _id, version, createdAt: _created, updatedAt: _updated, ...definition }: Automation): AutomationChange => ({ ...definition, requestId: null, expectedVersion: version });

const uploadRule = (rule: Automation) => rule.trigger === 'OPERATIONS_IMAGE_UPLOADED' ? ` · Upload ${rule.nthUpload} ${rule.uploadScope === 'SUB_ITEM' ? 'per Sub Item' : 'per order'}` : '';

export function Automations({ settings, destinations }: { settings: TelegramSettings; destinations: TelegramDestination[] }) {
  const [rules, setRules] = useState<Automation[]>([]);const [loading, setLoading] = useState(true);const [error, setError] = useState('');const [revision, setRevision] = useState(0);
  const [editing, setEditing] = useState<Automation | 'new' | null>(null);const [history, setHistory] = useState<Automation | null>(null);
  useEffect(() => {let active = true;setLoading(true);automations.list().then(rows => {if (active) {setRules(rows);setError('');}}).catch(() => {if (active) setError('Unable to load automations. Refresh to retry.');}).finally(() => {if (active) setLoading(false);});return () => {active = false;};}, [revision]);
  const refresh = () => {setRevision(v => v + 1);setEditing(null);setHistory(null);};
  return <section aria-label="Automations / Scheduler">
    <div className="ck-tg-card"><div className="ck-tg-history-head"><div><span className="ck-tg-kicker">AUTOMATIONS / SCHEDULER</span><h3>Order signals. A deliberate response.</h3><p>Rules apply to future occurrences. Every rule starts disabled in Dry run.</p></div><div className="ck-tg-actions"><button type="button" className="ck-btn ck-btn-ghost" disabled={loading} onClick={refresh}>Refresh automations</button><button type="button" className="ck-btn ck-btn-primary" disabled={loading} onClick={() => {setEditing('new');setHistory(null);}}>Create automation</button></div></div>
      <p className="ck-tg-muted">Committed PNG, JPEG and WebP uploads count, including replacements. Historical files are not counted. Late messages pause after 15 minutes; uncertain submissions need review.</p>
      {error && <p role="alert" className="ck-tg-error">{error}</p>}{loading && <p role="status">Loading automations…</p>}
      {!loading && !rules.length && !error && <p>No automations yet.</p>}
      <ol className="ck-tg-history">{rules.map(rule => <li key={rule.id}><div className="ck-tg-history-head"><div><strong>{rule.name}</strong><p className="ck-tg-muted">{automationTriggers[rule.trigger]}{uploadRule(rule)} · Version {rule.version}<br />{rule.categoryCodes.length ? rule.categoryCodes.join(', ') : 'All categories'} · {rule.schoolIds.length ? `Schools ${rule.schoolIds.join(', ')}` : 'All schools'}</p></div><span className="ck-tg-status">{rule.enabled ? 'Enabled' : 'Disabled'} · {rule.mode === 'DRY_RUN' ? 'Dry run' : 'Live'}</span></div><div className="ck-tg-actions"><button type="button" className="ck-btn ck-btn-ghost" onClick={() => {setEditing(rule);setHistory(null);}} aria-label={`Edit ${rule.name}`}>Edit</button><button type="button" className="ck-btn ck-btn-ghost" onClick={() => {setHistory(rule);setEditing(null);}} aria-label={`History for ${rule.name}`}>History</button></div></li>)}</ol>
    </div>
    {editing && <AutomationEditor key={editing === 'new' ? 'new' : `${editing.id}:${editing.version}`} rule={editing === 'new' ? null : editing} settings={settings} destinations={destinations} onClose={() => setEditing(null)} onSaved={saved => {setRules(rows => [saved, ...rows.filter(r => r.id !== saved.id)]);setEditing(null);}} />}
    {history && <RuleHistory key={history.id} rule={history} onClose={() => setHistory(null)} />}
  </section>;
}

/** Why Live is greyed out and what to do about it, or undefined when it can be chosen. */
function liveHint(saved: boolean, settings: TelegramSettings): string | undefined {
  if (!settings.liveAdmission) return 'Live sending is switched off for this site, so automations can only use Dry run.';
  const steps = [!saved && 'save this automation first',
    !settings.verified ? 'verify the bot and set Delivery mode to Live in Bot setup' : settings.mode !== 'LIVE' && 'set Delivery mode to Live in Bot setup'].filter(Boolean);
  return steps.length ? `To choose Live: ${steps.join(', then ')}.` : undefined;
}

function AutomationEditor({ rule, settings, destinations, onClose, onSaved }: { rule: Automation | null; settings: TelegramSettings; destinations: TelegramDestination[]; onClose: () => void; onSaved: (rule: Automation) => void }) {
  const [draft, setDraft] = useState<AutomationChange>(() => rule ? editable(rule) : initial());
  const [categories, setCategories] = useState(rule?.categoryCodes.join(', ') ?? '');const [schools, setSchools] = useState(rule?.schoolIds.join(', ') ?? '');
  const [order, setOrder] = useState('');const [preview, setPreview] = useState<AutomationPreview | null>(null);const [busy, setBusy] = useState(false);const [error, setError] = useState('');const [locked, setLocked] = useState(false);const [reviewed, setReviewed] = useState(false);
  const pending = useRef<AutomationChange | null>(null);const active = useRef(true);useEffect(() => () => {active.current = false;}, []);
  const change = <K extends keyof AutomationChange>(key: K, value: AutomationChange[K]) => {setDraft(d => ({ ...d, [key]: value }));setPreview(null);setReviewed(false);};
  const payload = () => {
    const categoryCodes = categories.split(',').map(s => s.trim()).filter(Boolean);const schoolIds = schools.split(',').map(s => s.trim()).filter(Boolean).map(Number);
    if (categoryCodes.some(c => !/^[A-Z0-9_-]{1,60}$/.test(c)) || new Set(categoryCodes).size !== categoryCodes.length) throw new Error('Use distinct uppercase category codes separated by commas. Leave blank for all.');
    if (schoolIds.some(n => !Number.isSafeInteger(n) || n <= 0) || new Set(schoolIds).size !== schoolIds.length) throw new Error('Use distinct positive school IDs separated by commas. Leave blank for all.');
    return { ...draft, categoryCodes, schoolIds };
  };
  const save = async (retry = false) => {
    if (busy) return;let body: AutomationChange;try {body = retry && pending.current ? pending.current : payload();}catch (e) {setError((e as Error).message);return;}
    if (!retry && body.mode === 'LIVE' && body.enabled && !reviewed) {setError('Review the Live rule before saving.');return;}
    setBusy(true);setError('');pending.current = body;
    try {const saved = await automations.save(rule?.id ?? null, body);if (active.current) {pending.current = null;onSaved(saved);}}
    catch (e) {if (active.current) {const status = httpStatus(e);setLocked(status !== 400);setError(status === 409 ? 'Automation changed. Refresh automations and review the current version before saving.' : status === 400 ? workflowError(e, 'Review the rule fields.') : 'The save may have completed. Refresh automations to review, or retry the exact pending save.');}}
    finally {if (active.current) setBusy(false);}
  };
  const renderPreview = async () => {
    if (busy) return;let body: AutomationChange;try {body = payload();}catch (e) {setError((e as Error).message);return;}setBusy(true);setError('');setPreview(null);
    try {const result = await automations.preview(body, order.trim());if (active.current) setPreview(result);}catch (e) {if (active.current) setError(workflowError(e, 'Preview unavailable. Check the rule and order, then retry.'));}finally {if (active.current) setBusy(false);}
  };
  const toggle = <T,>(values: T[], value: T) => values.includes(value) ? values.filter(v => v !== value) : [...values, value];
  const liveBlocked = liveHint(!!rule, settings);
  return <section className="ck-tg-card" aria-label={rule ? 'Edit automation' : 'Create automation'}><div className="ck-tg-history-head"><div><span className="ck-tg-kicker">{rule ? `VERSION ${rule.version} → ${rule.version + 1}` : 'DISABLED · DRY RUN'}</span><h3>{rule ? 'Edit automation' : 'Create automation'}</h3></div><button type="button" className="ck-btn ck-btn-ghost" onClick={onClose}>Close editor</button></div>
    {error && <p role="alert" className="ck-tg-error">{error}</p>}
    <form className="ck-tg-form" onSubmit={e => {e.preventDefault();void save();}}><fieldset className="ck-tg-rule-fields" disabled={busy || locked}>
      <Field label="Automation name"><input required maxLength={120} value={draft.name} onChange={e => change('name', e.target.value)} /></Field>
      <Field label="Trigger"><select value={draft.trigger} onChange={e => {const trigger = e.target.value as AutomationTrigger;change('trigger', trigger);setDraft(d => ({ ...d, trigger, nthUpload: trigger === 'OPERATIONS_IMAGE_UPLOADED' ? 4 : null, uploadScope: trigger === 'OPERATIONS_IMAGE_UPLOADED' ? 'SUB_ITEM' : null, template: trigger === 'OPERATIONS_IMAGE_UPLOADED' ? initial().template : '{school_name}: Order {order_number} — {item_label}.\nEstimated Completion: {completion_date} ({time_zone}).\nReview: {order_link}' }));}}>{Object.entries(automationTriggers).map(([key, label]) => <option key={key} value={key}>{label}</option>)}</select></Field>
      {draft.trigger === 'OPERATIONS_IMAGE_UPLOADED' && <><Field label="Upload number"><input type="number" min={1} max={1000000} required value={draft.nthUpload ?? 4} onChange={e => change('nthUpload', Number(e.target.value))} /></Field><Field label="Count images" hint="Replacements count. Shared order artwork has no Sub Item, so it counts only across the whole order."><select value={draft.uploadScope ?? 'ORDER'} onChange={e => change('uploadScope', e.target.value as UploadScope)}><option value="SUB_ITEM">For each Sub Item</option><option value="ORDER">Across the whole order</option></select></Field><label className="ck-tg-check"><input type="checkbox" checked={draft.includeAdmins} onChange={e => change('includeAdmins', e.target.checked)} />Include Operator Superadmin image uploads in the ordinal</label></>}
      <AutomationFilters categories={categories} schools={schools} onCategories={value => {setCategories(value);setPreview(null);setReviewed(false);}} onSchools={value => {setSchools(value);setPreview(null);setReviewed(false);}} />
      <fieldset className="ck-tg-grants"><legend>Current order roles</legend>{roles.map(([key, label]) => <label className="ck-tg-check" key={key}><input type="checkbox" checked={draft.recipientRoles.includes(key)} onChange={() => change('recipientRoles', toggle(draft.recipientRoles, key))} />{label}</label>)}</fieldset>
      <fieldset className="ck-tg-grants"><legend>Fixed enrolled destinations</legend>{destinations.filter(d => d.active || draft.destinationIds.includes(d.id)).map(d => <label className="ck-tg-check" key={d.id}><input type="checkbox" checked={draft.destinationIds.includes(d.id)} onChange={() => change('destinationIds', toggle(draft.destinationIds, d.id))} />{d.label}{!d.active ? ' · Inactive' : ''}</label>)}{!destinations.some(d => d.active) && <p className="ck-tg-muted">No active enrolled destinations.</p>}</fieldset>
      <Field label="Automation message" hint={`Fields: {order_number}, {order_link}, {school_name}, {item_label}, {category_code}, {completion_date}, {time_zone}, {occurred_at}${draft.trigger === 'OPERATIONS_IMAGE_UPLOADED' ? ', {sub_item}, {upload_number}, {filename}' : ''}. Plain text; maximum rendered length 4096.`}><textarea required maxLength={4096} value={draft.template} onChange={e => change('template', e.target.value)} /></Field>
      <div className="ck-tg-rule-grid"><Field label="Send after (minutes)"><input type="number" min={0} max={129600} required value={draft.delayMinutes} onChange={e => change('delayMinutes', Number(e.target.value))} /></Field><Field label="Automation mode" hint={liveBlocked}><select value={draft.mode} onChange={e => change('mode', e.target.value as 'DRY_RUN' | 'LIVE')}><option value="DRY_RUN">Dry run</option><option value="LIVE" disabled={!!liveBlocked}>Live</option></select></Field></div>
      <label className="ck-tg-check"><input type="checkbox" disabled={!rule} checked={draft.enabled} onChange={e => change('enabled', e.target.checked)} />Enable for future occurrences</label>
      {!rule && <p className="ck-tg-muted">Save disabled first. Review the published rule before enabling it.</p>}
      {draft.mode === 'LIVE' && draft.enabled && <label className="ck-tg-check"><input type="checkbox" checked={reviewed} onChange={e => setReviewed(e.target.checked)} />I reviewed the recipients, template and Live mode for this version.</label>}
      <Field label="Preview order ID" hint="Uses current order policy and enrollment. Preview never sends."><input value={order} onChange={e => {setOrder(e.target.value);setPreview(null);}} /></Field>
      <div className="ck-tg-actions"><button type="button" className="ck-btn ck-btn-ghost" disabled={!order.trim()} onClick={() => void renderPreview()}>Preview recipients and message</button><button type="submit" className="ck-btn ck-btn-primary">{rule ? 'Save new version' : 'Save disabled automation'}</button></div>
    </fieldset></form>
    {locked && pending.current && !error.startsWith('Automation changed') && <button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={() => void save(true)}>Retry pending save</button>}
    {preview && <div className="ck-tg-rule-preview" role="region" aria-label="Automation preview"><span className="ck-tg-kicker">PREVIEW · NO MESSAGE SENT</span><p className="ck-tg-message">{preview.text}</p><p className="ck-tg-muted">Intended due time: {indiaText(preview.dueAt)} IST. Overlapping selections share one message per Telegram chat.</p><ul>{preview.recipients.map(r => <li key={r.key}>{r.label} · {r.eligible ? 'Eligible now' : reasonText(r.reason)}</li>)}</ul>{!preview.recipients.length && <p>No eligible enrolled recipients.</p>}<p className="ck-tg-muted">{preview.trackingBoundary}</p></div>}
    <p className="ck-tg-muted">An edit or disable stops unsubmitted work from the old version. A message already marked Sending or Needs review may be in flight.</p>
  </section>;
}

function RuleHistory({ rule, onClose }: { rule: Automation; onClose: () => void }) {
  const [data, setData] = useState<AutomationHistory | null>(null);const [error, setError] = useState('');
  useEffect(() => {let active = true;automations.history(rule.id).then(result => {if (active) setData(result);}).catch(() => {if (active) setError('Unable to load rule history. Refresh automations and retry.');});return () => {active = false;};}, [rule.id]);
  return <section className="ck-tg-card" aria-label="Automation history"><div className="ck-tg-history-head"><h3>History · {rule.name}</h3><button type="button" className="ck-btn ck-btn-ghost" onClick={onClose}>Close history</button></div>{error && <p role="alert">{error}</p>}{!data && !error && <p role="status">Loading history…</p>}{data && <><h4>Published versions</h4><ol className="ck-tg-history">{data.versions.map(v => <li key={v.version}><strong>Version {v.version}</strong> · {v.enabled ? 'Enabled' : 'Disabled'} · {v.mode === 'DRY_RUN' ? 'Dry run' : 'Live'}<p className="ck-tg-muted">{indiaText(v.updatedAt)} IST · {automationTriggers[v.trigger]}{uploadRule(v)} · Delay {v.delayMinutes} min<br />{v.categoryCodes.length ? v.categoryCodes.join(', ') : 'All categories'} · {v.schoolIds.length ? `Schools ${v.schoolIds.join(', ')}` : 'All schools'}<br />Roles: {v.recipientRoles.join(', ') || 'None'} · Fixed destinations: {v.destinationIds.length}</p><p className="ck-tg-message">{v.template}</p></li>)}</ol><h4>Recent occurrences</h4>{!data.occurrences.length && <p>No future occurrence has matched this rule.</p>}<ol className="ck-tg-history">{data.occurrences.map(o => <li key={o.id}><a href={`/dashboard?panel=nb-work&order=${encodeURIComponent(o.orderId)}`}>Order {o.orderId}</a><p className="ck-tg-muted">{automationTriggers[o.trigger]} · Version {o.ruleVersion} · {indiaText(o.dueAt)} IST</p><p>{stateLabels[o.state] ?? o.state}{o.reason ? ` · ${reasonText(o.reason)}` : ''}</p>{o.messages.map(m => <div className="ck-tg-rule-preview" key={m.id}><strong>{stateLabels[m.state] ?? m.state}</strong><p className="ck-tg-muted">Destination {m.destinationId} · Attempts {m.attempts}{m.reason ? ` · ${reasonText(m.reason)}` : ''}</p><p className="ck-tg-message">{m.text}</p></div>)}</li>)}</ol></>}</section>;
}
