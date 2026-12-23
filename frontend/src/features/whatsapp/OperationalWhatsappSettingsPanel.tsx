import { useEffect, useState } from 'react';
import { useAuth } from '../../contexts/AuthContext';
import { usePermissions } from '../../hooks/usePermissions';
import { Field } from '../../pages/workspace/ui';
import type { OperationalWhatsappSettings } from '../../generated/operationalWhatsappSettingsClient';
import { httpStatus, readable, staffWhatsapp, whatsappSettings, workflowError } from './api';
import { StaffWhatsappContacts } from './StaffWhatsappContacts';
import './whatsapp.css';

export function OperationalWhatsappSettingsPanel() {
  const { user } = useAuth();const { can } = usePermissions();
  if (user?.role !== 'OPERATOR_SUPERADMIN' || !can('notification:read')) return null;
  return <SettingsEditor key={user.userId} canEdit={can('notification:send')} />;
}
function SettingsEditor({ canEdit }: { canEdit: boolean }) {
  const [current, setCurrent] = useState<OperationalWhatsappSettings | null>(null);
  const [mode, setMode] = useState<OperationalWhatsappSettings['mode']>('DISABLED');
  const [daily, setDaily] = useState('100');const [budget, setBudget] = useState('100');
  const [error, setError] = useState('');const [notice, setNotice] = useState('');const [busy, setBusy] = useState(false);const [revision, setRevision] = useState(0);
  const apply = (s: OperationalWhatsappSettings) => {setCurrent(s);setMode(s.mode);setDaily(String(s.dailyAttemptLimit));setBudget(String(s.monthlyBudgetInr));};
  useEffect(() => {let active = true;whatsappSettings.getOperationalWhatsappSettings().then(s => {if (active) {apply(s);setError('');}}, () => {if (active) setError('Unable to load delivery settings.');});return () => {active = false;};}, [revision]);
  const save = async () => {
    if (!current || busy || !canEdit) return;
    if (!Number.isInteger(Number(daily)) || Number(daily) < 1 || Number(daily) > 10000 || !Number.isFinite(Number(budget)) || Number(budget) <= 0 || Number(budget) > 10000) {setError('Use 1–10,000 daily attempts and a monthly budget above ₹0 up to ₹10,000.');return;}
    setBusy(true);setError('');setNotice('');
    try {apply(await whatsappSettings.updateOperationalWhatsappSettings({ mode, dailyAttemptLimit: Number(daily), monthlyBudgetInr: Number(budget), expectedVersion: current.version }));setNotice('Delivery settings saved. Earlier disabled or dry-run events will not be sent.');}
    catch(e) {
      if (httpStatus(e) === 409) {setCurrent(null);try {apply(await whatsappSettings.getOperationalWhatsappSettings());setError('Settings changed. Review the current values before saving again.');} catch {setError('Settings changed; refresh before saving again.');}}
      else setError(workflowError(e, 'Unable to save delivery settings. Refresh before repeating an uncertain save.'));
    } finally {setBusy(false);}
  };
  return <section className="ck-wa"><h2>WhatsApp date alerts</h2><p>Notify the school contact, assigned Operator and Operator Superadmins when the displayed order completion date changes.</p>
    {error && <p role="alert">{error}</p>}{notice && <p role="status">{notice}</p>}
    <button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={() => setRevision(v => v + 1)}>Refresh delivery settings</button>
    {!current && !error && <p role="status">Loading delivery settings…</p>}
    {current && <div className="ck-wa-card"><div className="ck-wa-form">
      <Field label="Delivery mode"><select value={mode} disabled={busy || !canEdit} onChange={e => setMode(e.target.value as typeof mode)}>
        <option value="DISABLED">Disabled</option><option value="DRY_RUN">Dry run</option><option value="LIVE" disabled={!current.liveAdmission || current.readiness.length > 0}>Live</option>
      </select></Field>
      <Field label="Daily attempt limit"><input type="number" min={1} max={10000} step={1} value={daily} disabled={busy || !canEdit} onChange={e => setDaily(e.target.value)} /></Field>
      <Field label="Monthly estimated fee budget (INR)"><input type="number" min={.01} max={10000} step={.01} value={budget} disabled={busy || !canEdit} onChange={e => setBudget(e.target.value)} /></Field>
      <p>Estimated Meta fees: ₹{current.estimatedReservedThisMonthInr.toFixed(2)} reserved this month; {current.attemptsToday} attempts today. Fee estimate: ₹{current.estimatedUnitFeeInr ?? 'unknown'} per message. Limits use India time. Taxes and other charges are excluded.</p>
      <AudienceSummary revision={revision} />
      <p>Dry run records eligibility without contacting Meta. Disabled and dry-run history stays unsent after enabling Live.</p>
      {!current.liveAdmission && <p>Live sending is disabled by deployment configuration.</p>}
      {current.readiness.length > 0 && <div><h3>Setup needed</h3><ul>{current.readiness.map(r => <li key={r}>{readable(r)}</li>)}</ul></div>}
      {current.lastProviderFailure && <p role="alert">Delivery paused after a provider configuration failure: {readable(current.lastProviderFailure)}. Correct the setup before enabling Live again.</p>}
      {canEdit && <button type="button" className="ck-btn ck-btn-g" disabled={busy} onClick={() => void save()}>Save delivery settings</button>}
    </div></div>}
    <StaffWhatsappContacts />
  </section>;
}

function AudienceSummary({ revision }: { revision: number }) {
  const [count, setCount] = useState<number | null>(null);
  const [error, setError] = useState(false);
  useEffect(() => {
    let active = true;setCount(null);setError(false);
    staffWhatsapp.getStaffWhatsappContactSummary().then(summary => {
      if (!active) return;
      if (!Number.isSafeInteger(summary?.activeOptedInOperatorSuperadminCount) || summary.activeOptedInOperatorSuperadminCount < 0) {setError(true);return;}
      setCount(summary.activeOptedInOperatorSuperadminCount);
    }, () => {if (active) setError(true);});
    return () => {active = false;};
  }, [revision]);
  return <div>{count !== null ? <p>Active opted-in Operator Superadmins: {count}</p> : <p role="status">{error ? 'Operator Superadmin recipient count unavailable. Refresh delivery settings to retry.' : 'Loading recipient count…'}</p>}
    <p>Missing consent and inactive accounts are excluded. This is an account count before phone deduplication; the school and assigned Operator can add recipients.</p></div>;
}
