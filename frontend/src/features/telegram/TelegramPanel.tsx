import { useEffect, useRef, useState } from 'react';
import { useAuth } from '../../contexts/AuthContext';
import { usePermissions } from '../../hooks/usePermissions';
import { Field } from '../../pages/workspace/ui';
import type { AuthUser } from '../../types/auth';
import type { TelegramDestination, TelegramInvitation, TelegramMessage, TelegramSettings } from '../../generated/telegramClient';
import { httpStatus, mutable, readDestinations, readInvitation, readMessage, readMessages, readSettings, reasonText, stateLabels, telegram, workflowError } from './api';
import { indiaText } from './time';
import { Composer } from './Composer';
import { Destinations, InvitationView } from './Destinations';
import { MessageEditor } from './MessageEditor';
import { Automations } from './Automations';
import './telegram.css';

export function TelegramPanel() {
  const { user } = useAuth();const { can } = usePermissions();
  if (!user || !['OPERATIONS', 'OPERATOR_SUPERADMIN'].includes(user.role) || !can('telegram:read')) return null;
  return <TelegramWorkspace key={user.userId} user={user} canSend={can('telegram:send')} canManage={user.role === 'OPERATOR_SUPERADMIN' && can('telegram:manage')} />;
}
type Dashboard = { settings: TelegramSettings; destinations: TelegramDestination[]; messages: TelegramMessage[] };
function TelegramWorkspace({ user, canSend, canManage }: { user: AuthUser; canSend: boolean; canManage: boolean }) {
  const [data, setData] = useState<Dashboard | null>(null);const [tab, setTab] = useState('messages');const [revision, setRevision] = useState(0);
  const [error, setError] = useState('');const [notice, setNotice] = useState('');const [busy, setBusy] = useState(false);const [loading, setLoading] = useState(true);
  const [invitation, setInvitation] = useState<TelegramInvitation | null>(null);const [editing, setEditing] = useState<TelegramMessage | null>(null);const [hasMore, setHasMore] = useState(false);const first = useRef(true);
  useEffect(() => {
    let active = true;setLoading(true);
    Promise.all([telegram.getTelegramSettings(), telegram.listTelegramDestinations(), telegram.listTelegramMessages()]).then(([s, d, m]) => {
      if (!active) return;const next = { settings: readSettings(s), destinations: readDestinations(d), messages: readMessages(m) };
      setData(next);setHasMore(next.messages.length === 50);setError('');if (first.current && canManage && !next.settings.configured) setTab('setup');first.current = false;
    }).catch(() => {if (active) setError('Unable to load Telegram workspace. Refresh to retry.');}).finally(() => {if (active) setLoading(false);});
    return () => {active = false;};
  }, [revision, canManage]);
  const refresh = () => setRevision(v => v + 1);
  const saved = (message: TelegramMessage) => setData(previous => previous ? { ...previous, messages: [message, ...previous.messages.filter(m => m.id !== message.id)].sort((a, b) => b.sequence - a.sequence) } : previous);
  const own = async () => {
    if (!data || busy || !canSend) return;setBusy(true);setError('');
    try {setInvitation(readInvitation(await telegram.createTelegramInvitation({ kind: 'PERSON', bindingType: 'STAFF', subjectId: user.userId, subjectRole: user.role, label: 'My Telegram', schoolId: null, vendorId: null }), data.settings.username));}
    catch (e) {setError(workflowError(e, 'Unable to create your invitation. Refresh and retry.'));}finally {setBusy(false);}
  };
  const sync = async () => {setBusy(true);setError('');try {await telegram.syncTelegramRegistrations();refresh();setNotice('Sync completed. Registered destinations refreshed.');}catch (e) {setError(workflowError(e, 'Registration sync unavailable.'));}finally {setBusy(false);}};
  const cancel = async (message: TelegramMessage) => {
    setBusy(true);setError('');setNotice('');
    try {const current = readMessage(await telegram.cancelTelegramMessage({ id: message.id }, { expectedVersion: message.version }));saved(current);setNotice(current.state === 'CANCELLED' ? 'Cancellation saved.' : 'Current status refreshed.');}
    catch (e) {
      if (httpStatus(e) === 409) {try {saved(readMessage(await telegram.getTelegramMessage({ id: message.id })));}catch { /* Retain the visible history and require a fresh read. */ }setError('Message changed. Review its current status before trying again.');}
      else setError(workflowError(e, 'Could not confirm cancellation. Refresh before trying again.'));
    } finally {setBusy(false);}
  };
  const older = async () => {if (!data || busy || !data.messages.length) return;setBusy(true);try {const rows = readMessages(await telegram.listTelegramMessages({ before: Math.min(...data.messages.map(m => m.sequence)) }));setHasMore(rows.length === 50);setData(previous => previous ? { ...previous, messages: [...previous.messages, ...rows.filter(m => !previous.messages.some(old => old.id === m.id))] } : previous);}catch {setError('Unable to load earlier messages.');}finally {setBusy(false);}};
  return <div className="ck-tg"><header className="ck-tg-header"><div><span className="ck-tg-kicker">OPERATIONS / COMMUNICATION</span><h2>Telegram</h2><p>Company messages. A clear record of every request.</p></div>
    <div className="ck-tg-header-actions">{data && <span className={`ck-tg-mode ck-tg-${data.settings.mode.toLowerCase()}`}>{data.settings.mode === 'DISABLED' ? 'Sending disabled' : data.settings.mode === 'DRY_RUN' ? 'Dry run' : 'Live'}</span>}<button type="button" className="ck-btn ck-btn-ghost" disabled={busy || loading} onClick={refresh}>Refresh Telegram</button></div></header>
    {error && <p role="alert" className="ck-tg-error">{error}</p>}{notice && <p role="status" className="ck-tg-note">{notice}</p>}
    {!data && loading && <p role="status">Loading Telegram…</p>}
    {data && <><div className="ck-tg-botline"><span>{data.settings.username ? `@${data.settings.username}` : 'Company bot not configured'}</span><span>Group updates · Personal schedules · Order date alerts</span></div>
      <div className="ck-tg-toolbar"><div className="ck-tg-tabs" role="group" aria-label="Telegram views">{[['messages', 'Messages'], ['destinations', 'Destinations'], ...(canManage ? [['automations', 'Automations / Scheduler'], ['setup', 'Bot setup']] : [])].map(([key, label]) => <button key={key} type="button" aria-pressed={tab === key} onClick={() => setTab(key)}>{label}</button>)}</div>
        <div className="ck-tg-actions"><button type="button" className="ck-btn ck-btn-ghost" disabled={busy || !canSend || !data.settings.verified} onClick={() => void own()}>Connect my Telegram</button>{canManage && <button type="button" className="ck-btn ck-btn-ghost" disabled={busy || !data.settings.verified} onClick={() => void sync()}>Sync registrations</button>}</div></div>
      {invitation && <InvitationView invitation={invitation} onClose={() => setInvitation(null)} />}
      {tab === 'messages' && <><div className="ck-tg-layout"><Composer userId={user.userId} settings={data.settings} destinations={data.destinations} canSend={canSend} onSaved={saved} /><aside className="ck-tg-guide"><span className="ck-tg-kicker">BEFORE YOU SEND</span><h3>One company voice.</h3><p>Messages come from the company bot. The portal records who requested them.</p><ul><li>Choose a registered group or person.</li><li>People must open an invitation and press Start.</li><li>Schedules use India time.</li><li>Acceptance is shown as “Sent to Telegram”.</li></ul><p>Automatic date alerts use enrolled school contacts, the assigned Operator and active Operator Superadmins.</p></aside></div>
        <section className="ck-tg-card"><div className="ck-tg-section-title"><span className="ck-tg-kicker">MESSAGE HISTORY</span><h3>Every update, accounted for.</h3><p>{canManage ? 'All portal requests and automatic order alerts.' : 'Your drafts, schedules and requests.'}</p></div>
          {!data.messages.length && <p>No messages yet</p>}<ol className="ck-tg-history">{data.messages.map(message => {const target = data.destinations.find(d => d.id === message.destinationId)?.label ?? 'Registered destination';return <li key={message.id}><div className="ck-tg-history-head"><div><strong>{target}</strong><p className="ck-tg-muted">{indiaText(message.dueAt)} IST · {message.actorId === user.userId ? 'You' : `Staff #${message.actorId}`}{message.eventId ? ' · Automatic order alert' : ''}</p></div><span className={`ck-tg-status ck-tg-state-${message.state.toLowerCase()}`}>{stateLabels[message.state]}</span></div><p className="ck-tg-message">{message.text}</p>
            {message.orderId && <a href={`/dashboard?panel=nb-work&order=${encodeURIComponent(message.orderId)}`}>Open order {message.orderId}</a>}{message.reason && <p className="ck-tg-muted">{reasonText(message.reason)}</p>}
            {message.state === 'UNKNOWN' && <p className="ck-tg-note">This message may already have been accepted. Check Telegram before creating another message.</p>}
            {message.state === 'SENT' && <p className="ck-tg-muted">Accepted by Telegram. Delivery and reading are not reported.</p>}
            {canSend && mutable(message) && <div className="ck-tg-actions"><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={busy} aria-label={`Edit message to ${target}`} onClick={() => setEditing(message)}>Edit</button><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={busy} aria-label={`Cancel message to ${target}`} onClick={() => void cancel(message)}>Cancel</button></div>}</li>;})}</ol>{hasMore && <button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={() => void older()}>Load earlier messages</button>}
        </section></>}
      {tab === 'destinations' && <Destinations user={user} settings={data.settings} destinations={data.destinations} canManage={canManage} onRefresh={refresh} />}
      {tab === 'automations' && canManage && <Automations settings={data.settings} destinations={data.destinations} />}
      {tab === 'setup' && canManage && <BotSetup current={data.settings} onSaved={settings => setData(previous => previous ? { ...previous, settings } : previous)} />}
      {editing && <MessageEditor message={editing} destinations={data.destinations} settings={data.settings} onClose={() => setEditing(null)} onSaved={saved} />}
    </>}
  </div>;
}

function BotSetup({ current, onSaved }: { current: TelegramSettings; onSaved: (settings: TelegramSettings) => void }) {
  const [mode, setMode] = useState(current.mode);const [daily, setDaily] = useState(String(current.dailyLimit));const [busy, setBusy] = useState(false);const [error, setError] = useState('');const [notice, setNotice] = useState('');
  const [token, setToken] = useState('');const [reviewRequired, setReviewRequired] = useState(false);
  useEffect(() => {setMode(current.mode);setDaily(String(current.dailyLimit));}, [current]);
  const refreshSetup = async () => {if (busy) return;setBusy(true);try {onSaved(readSettings(await telegram.getTelegramSettings()));setReviewRequired(false);setError('');setNotice('Current bot setup refreshed. Review it before making another change.');}catch {setError('Unable to refresh bot setup. Try refreshing again.');}finally {setBusy(false);}};
  const credentialAction = async (disconnect: boolean) => {
    if (busy || reviewRequired) return;
    if (!disconnect && !/^[0-9]{5,20}:[A-Za-z0-9_-]{20,256}$/.test(token.trim())) {setError('Enter a valid BotFather token.');return;}
    const candidate = token.trim();setToken('');setBusy(true);setError('');setNotice('');
    try {
      const value = disconnect ? await telegram.disconnectTelegramBot({ expectedVersion: current.version }) : await telegram.connectTelegramBot({ token: candidate, expectedVersion: current.version });
      onSaved(readSettings(value));setNotice(disconnect ? 'Bot disconnected. Sending is disabled.' : 'Bot verified and connected. Sending stays disabled until you choose a mode.');
    } catch (e) {
      // A credential-bearing request must never display a server/body error or retain a retry payload.
      setReviewRequired(true);setError(httpStatus(e) === 409 ? 'Bot setup changed or setup is incomplete. Refresh bot setup and review before trying again.' : 'Could not confirm bot setup. The change may have saved. Refresh bot setup and review before trying again.');
    } finally {setBusy(false);}
  };
  const action = async (verify: boolean) => {if (busy) return;if (!verify && (!Number.isInteger(Number(daily)) || Number(daily) < 1 || Number(daily) > 10000)) {setError('Choose a daily limit from 1 to 10,000.');return;}setBusy(true);setError('');setNotice('');
    try {onSaved(readSettings(verify ? await telegram.verifyTelegramBot({ expectedVersion: current.version }) : await telegram.updateTelegramSettings({ mode, dailyLimit: Number(daily), expectedVersion: current.version })));setNotice(verify ? 'Bot verified.' : 'Delivery settings saved.');}
    catch (e) {if (httpStatus(e) === 409) {try {onSaved(readSettings(await telegram.getTelegramSettings()));}catch { /* Reread is still required. */ }setError('Settings changed or setup is incomplete. Review the current settings before saving again.');}else setError(workflowError(e, 'Unable to confirm this change. Refresh before repeating it.'));}finally {setBusy(false);}};
  return <section className="ck-tg-card ck-tg-setup"><span className="ck-tg-kicker">COMPANY BOT</span><h3>Set up the company bot</h3><ol className="ck-tg-steps"><li><strong>Create your bot.</strong> Open <a href="https://t.me/BotFather" target="_blank" rel="noreferrer">@BotFather</a> in Telegram, send /newbot and choose its company name and username. Use a dedicated bot for this environment.</li><li><strong>Connect securely.</strong> Operator Superadmin enters the BotFather token below. It is stored in the managed secret store and is never shown again. Keep it out of chat and screenshots.</li><li><strong>Connect destinations.</strong> Issue an invitation and sync the registration. Rehearse in dry run, then choose live sending when ready.</li></ol>
    {error && <p role="alert" className="ck-tg-error">{error}</p>}{notice && <p role="status">{notice}</p>}
    <div className="ck-tg-note"><strong>{current.username ? `@${current.username}` : 'No bot verified'}</strong>{current.readiness.map(item => <p key={item}>{item}</p>)}{current.lastFailure && <p>{reasonText(current.lastFailure)}</p>}</div>
    <div className="ck-tg-form"><Field label="Bot token"><input type="password" value={token} maxLength={280} autoComplete="new-password" spellCheck={false} disabled={busy || reviewRequired || !current.setupAvailable} onChange={e => setToken(e.target.value)} /></Field><p>Connecting or replacing a bot disables sending. Existing queued work cannot inherit a new live activation.</p><div className="ck-tg-actions"><button type="button" className="ck-btn ck-btn-g" disabled={busy || reviewRequired || !current.setupAvailable || !token.trim()} onClick={() => void credentialAction(false)}>{current.configured ? 'Replace bot' : 'Connect bot'}</button><button type="button" className="ck-btn ck-btn-ghost" disabled={busy || reviewRequired || !current.configured} onClick={() => void credentialAction(true)}>Disconnect bot</button><button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={() => void refreshSetup()}>Refresh bot setup</button></div></div>
    <button type="button" className="ck-btn ck-btn-ghost" disabled={busy || reviewRequired || !current.configured} onClick={() => void action(true)}>Verify bot</button>
    <div className="ck-tg-form"><Field label="Delivery mode"><select value={mode} disabled={busy || reviewRequired} onChange={e => setMode(e.target.value as TelegramSettings['mode'])}><option value="DISABLED">Disabled</option><option value="DRY_RUN">Dry run</option><option value="LIVE" disabled={!current.liveAdmission || !current.verified}>Live</option></select></Field><Field label="Daily attempt limit"><input type="number" value={daily} min={1} max={10000} step={1} disabled={busy || reviewRequired} onChange={e => setDaily(e.target.value)} /></Field><p>Dry run makes no send request. New activations keep earlier disabled and dry-run work unsent. Normal bot messaging uses the existing services; paid broadcasts are not enabled.</p><button type="button" className="ck-btn ck-btn-g" disabled={busy || reviewRequired} onClick={() => void action(false)}>Save delivery settings</button></div>
  </section>;
}
