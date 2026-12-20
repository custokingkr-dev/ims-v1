import { useEffect, useRef, useState } from 'react';
import { Modal } from '../../../components/Modal';
import { formatStamp } from '../shared/slaFormat';
import { httpStatus, workflowError } from '../shared/errors';
import { SHARED_ARTWORK, SHARED_ARTWORK_LABEL, defaultDesignTarget, designFileName, openDesignFile } from './designFiles';
import { readRevisionOrder, saveDesignRevision, type DesignRevisionWrite, type RevisionOrder } from './designRevisionApi';
import type { DesignFile } from './types';

const roleName = (role: unknown) => role === 'OPERATIONS' ? 'Operations' : role === 'OPERATOR_SUPERADMIN' ? 'Operator Superadmin' : typeof role === 'string' ? role.replace(/_/g, ' ') : 'Role not recorded';
const historicScope = (file: DesignFile) => `${file.itemLabelAtUpload || 'Order artwork'} · ${file.subItemAtUpload ? (/^Sub Item\b/i.test(String(file.subItemAtUpload)) ? file.subItemAtUpload : `Sub Item ${file.subItemAtUpload}`) : 'Shared / association not recorded'}`;

export function DesignHistoryDialog({ orderId, files, timeZone, onClose }: { orderId: string; files: DesignFile[]; timeZone: string; onClose: () => void }) {
  const [error, setError] = useState('');
  const sorted = [...files].sort((a, b) => Date.parse(b.uploadedAt) - Date.parse(a.uploadedAt) || b.id - a.id);
  return <Modal title="Design history" subtitle="Original files remain available. Historical item labels are shown as recorded." onClose={onClose}
    footer={<button type="button" className="ck-btn ck-btn-ghost" onClick={onClose}>Close</button>}>
    {error && <p role="alert" className="ck-wf-error">{error}</p>}
    <ol className="ck-wf-design-history">{sorted.map(file => <li key={file.id}>
      <div className="ck-wf-history-title"><strong>{designFileName(file)}</strong><span>{file.revisionNumber ? `Version ${file.revisionNumber}` : 'Historical upload'} · {file.supersededAt ? 'Replaced / removed' : 'Current'}</span></div>
      <p>{historicScope(file)}</p>
      <p className="ck-wf-muted">{roleName(file.uploadedRole)} · {file.uploadedBy ? `User #${file.uploadedBy}` : 'Uploader not recorded'} · {formatStamp(file.uploadedAt, timeZone)}</p>
      {file.changeReason && <p>{file.changeReason}</p>}
      {file.retirementReason && <p>Retirement reason: {file.retirementReason}</p>}
      {file.replacesAssetId && <p className="ck-wf-muted">Replaced file #{file.replacesAssetId}</p>}
      {file.supersededAt && <p className="ck-wf-muted">Retired {formatStamp(file.supersededAt, timeZone)}{file.supersededBy ? ` · User #${file.supersededBy}` : ''}</p>}
      <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" onClick={() => void openDesignFile(orderId, file).catch(e => setError(workflowError(e, 'The original file could not be opened.')))}>View {designFileName(file)}</button>
    </li>)}</ol>
    {!sorted.length && <p>No design uploads recorded.</p>}
  </Modal>;
}

export function DesignRevisionDialog({ orderId, file, draft, workflowRevision, allowedLineKeys, onClose, onSaved }: {
  orderId: string; file?: DesignFile; draft: boolean; workflowRevision?: string; allowedLineKeys?: string[]; onClose: () => void; onSaved: () => void | Promise<void>;
}) {
  const kind = file?.assetKind || (draft ? 'DESIGN_DRAFT' : 'DESIGN');
  const [snapshot, setSnapshot] = useState<RevisionOrder | null>(null);
  const [error, setError] = useState(''); const [reason, setReason] = useState(''); const [chosen, setChosen] = useState<File>();
  const [target, setTarget] = useState(file?.lineKey || allowedLineKeys?.[0] || (file ? SHARED_ARTWORK : ''));
  const lineKey = target === SHARED_ARTWORK ? '' : target; const [busy, setBusy] = useState(false);
  const [uncertain, setUncertain] = useState(false); const [conflicted, setConflicted] = useState(false);
  const [confirmed, setConfirmed] = useState(false);
  const pending = useRef<DesignRevisionWrite | null>(null); const locked = useRef(false); const active = useRef(true);
  useEffect(() => { active.current = true; void readRevisionOrder(orderId, kind).then(value => { if (active.current) { setSnapshot(value); setTarget(chosenTarget => chosenTarget || defaultDesignTarget(value.lines)); } }, e => { if (active.current) setError(workflowError(e, 'The current order could not be loaded.')); }); return () => { active.current = false; }; }, [orderId, kind]);
  const submit = async () => {
    if (locked.current || conflicted || confirmed || !snapshot) return;
    if (!pending.current) {
      if (allowedLineKeys && (!lineKey || !allowedLineKeys.includes(lineKey))) { setError('Choose a Sub Item belonging to this production track.'); return; }
      if (!target) { setError('Choose the Sub Item this design belongs to, or shared order artwork.'); return; }
      if (!chosen || !reason.trim()) { setError('Choose a file and enter a reason for this design change.'); return; }
      if (reason.trim().length > 500) { setError('Keep the change reason within 500 characters.'); return; }
      if (!chosen.size || chosen.size > snapshot.maxBytes) { setError(`Choose a non-empty file up to ${Math.round(snapshot.maxBytes / 1024 / 1024)} MB. The category rules also apply.`); return; }
      pending.current = { requestId: crypto.randomUUID(), expectedVersion: snapshot.version, replacesAssetId: file?.id, ...(lineKey ? { lineKey } : {}), assetKind: kind, reason: reason.trim(), file: chosen };
    }
    locked.current = true; setBusy(true); setError('');
    try {
      await saveDesignRevision(orderId, pending.current, workflowRevision);
      if (active.current) {
        setConfirmed(true);
        try { await onSaved(); } catch { if (active.current) setError('The design was saved, but the refreshed order could not be loaded. Close this dialog and refresh design history.'); return; }
        if (active.current) onClose();
      }
    } catch (e) {
      if (!active.current) return;
      const status = httpStatus(e);
      if (status === 409 || status === 428) { setConflicted(true); setUncertain(false); setError(`${workflowError(e, 'The order, design or workflow changed.')} Close this dialog, refresh the order and review its history before trying again. Approved designs require Operator Superadmin to reopen the stage first.`); }
      else if (status != null && status >= 400 && status < 500 && status !== 408 && status !== 429) { pending.current = null; setUncertain(false); setError(workflowError(e, 'The design was not accepted. Review the file and stage permissions.')); }
      else { setUncertain(true); setError('Upload outcome is unconfirmed. Keep this file and reason unchanged. Retry the same upload, or close and review history before starting another one.'); }
    } finally { locked.current = false; if (active.current) setBusy(false); }
  };
  const frozen = busy || uncertain || conflicted || confirmed;
  return <Modal title={file ? 'Replace design' : 'Add design'} subtitle={file ? designFileName(file) : 'Choose the Sub Item this design belongs to, or shared order artwork.'}
    onClose={onClose} disabled={busy} footer={<><button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={onClose}>Cancel</button>
      <button type="button" className="ck-btn ck-btn-g" disabled={busy || conflicted || confirmed || !snapshot} onClick={() => void submit()}>{busy ? 'Saving…' : confirmed ? 'Design saved' : uncertain ? 'Retry same upload' : file ? 'Save new version' : 'Upload design'}</button></>}>
    {!snapshot && !error && <p role="status">Loading current order…</p>}
    {error && <p role="alert" className="ck-wf-error">{error}</p>}
    {snapshot && <div className="ck-wf-design-editor">
      <p className="ck-wf-muted">The previous file stays in design history. Approved designs can change only after Operator Superadmin reopens their stage.</p>
      <label className="field"><span>Design for</span><select aria-label="Design for" value={target} disabled={frozen || !!file} onChange={event => setTarget(event.target.value)}>{!target && <option value="">Choose a Sub Item or shared artwork</option>}{snapshot.lines.filter(line => !allowedLineKeys || allowedLineKeys.includes(line.lineKey)).map(line => <option key={line.lineKey} value={line.lineKey}>Sub Item {line.lineNo}</option>)}{!allowedLineKeys && <option value={SHARED_ARTWORK}>{SHARED_ARTWORK_LABEL}</option>}</select></label>
      <label className="field"><span>{file ? 'Choose replacement file' : 'Choose design file'}</span><input type="file" aria-label={file ? 'Choose replacement file' : 'Choose design file'} disabled={frozen} accept={snapshot.accept} onChange={event => setChosen(event.target.files?.[0])} /></label>
      <p className="ck-wf-muted">Up to {Math.round(snapshot.maxBytes / 1024 / 1024)} MB. Category file rules apply.</p>
      <label className="field"><span>Reason for design change</span><textarea aria-label="Reason for design change" value={reason} disabled={frozen} maxLength={500} onChange={event => setReason(event.target.value)} /></label>
    </div>}
  </Modal>;
}
