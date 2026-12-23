import { useEffect, useState } from 'react';
import { FileText, Maximize2 } from 'lucide-react';
import { Modal } from '../../../../components/Modal';
import { DesignHistoryDialog, DesignRevisionDialog } from '../DesignManagement';
import { formatStamp } from '../../shared/slaFormat';
import { workflowApi, workflowError } from '../api';
import { useDesignFiles, useWorkflow } from '../context';
import { currentUploadedDesigns, designFileKind, designFileName, designFileSource, isCdr, isRasterFile, openDesignFile, useDesignPicture } from '../designFiles';
import type { BlockSpec, DesignFile } from '../types';
import { BlockCard } from './shared';

/** Current artwork and explicit, versioned changes from the authenticated upload ledger. */
export function LatestDesignBlock({ block }: { block: BlockSpec }) {
  const { view, designFiles, preview, user, revisionId, reload, stages } = useWorkflow();
  const uploaded = useDesignFiles(view.orderId, preview ? null : workflowApi.uploadedDesignFiles, designFiles.files);
  const gallery = preview ? designFiles : uploaded;
  const files = currentUploadedDesigns(gallery.files ?? []);
  const [history, setHistory] = useState(false);
  const [editor, setEditor] = useState<{ file?: DesignFile } | null>(null);
  const operations = ['OPERATIONS', 'OPERATOR_SUPERADMIN'].includes(user?.role || '');
  const canEdit = !preview && operations;
  const productionDesign = !!stages?.some(stage => stage.view.status !== 'LOCKED' && stage.spec.blocks.some(item => item.type === 'DESIGN_FILES'));
  useEffect(() => { setHistory(false); setEditor(null); }, [view.orderId]);
  useEffect(()=>{
    const anchor=window.location.hash;
    if (/^#design-asset-\d+$/.test(anchor) && files.some(file=>`#design-asset-${file.id}`===anchor))
      document.getElementById(anchor.slice(1))?.scrollIntoView?.({block:'center'});
  },[view.orderId,gallery.files]);
  return <BlockCard title={block.type === 'LATEST_DESIGN' ? block.title || 'Latest uploaded design' : 'Latest uploaded design'}>
    {gallery.error ? <><p role="alert" className="ck-wf-error">{gallery.error}</p><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" onClick={() => void gallery.reload()}>Retry design files</button></>
      : gallery.files === null ? <p role="status" className="ck-wf-muted">Loading design files…</p>
        : files.length ? <ul className="ck-wf-design-gallery" aria-label="Current uploaded designs">{files.map(file => <li id={`design-asset-${file.id}`} key={`${view.orderId}:${file.id}`}><UploadedDesign orderId={view.orderId} file={file} zone={view.timeZone} onReplace={canEdit ? () => setEditor({ file }) : undefined} /></li>)}</ul>
          : <p className="ck-wf-muted">No design uploaded yet.</p>}
    {!preview && gallery.files !== null && !gallery.error && <div className="ck-wf-block-actions">
      {canEdit && <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" onClick={() => setEditor({})}>Add design</button>}
      {!!gallery.files?.length && <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" onClick={() => setHistory(true)}>Design history</button>}
    </div>}
    {history && <DesignHistoryDialog key={view.orderId} orderId={view.orderId} files={gallery.files || []} timeZone={view.timeZone} onClose={() => setHistory(false)} />}
    {editor && canEdit && <DesignRevisionDialog key={`${view.orderId}:${editor.file?.id || 'new'}`} orderId={view.orderId} file={editor.file}
      draft={productionDesign} workflowRevision={revisionId}
      onSaved={async () => { await Promise.all([designFiles.reload(), reload()]); }}
      onClose={() => { setEditor(null); void gallery.reload(); }} />}
  </BlockCard>;
}

export function UploadedDesign({ orderId, file, zone, onReplace }: { orderId: string; file: DesignFile; zone: string; onReplace?: () => void }) {
  const picture = useDesignPicture(orderId, file);
  const [expanded, setExpanded] = useState(false);
  const [error, setError] = useState('');
  const name = designFileName(file);
  const open = async () => {try {await openDesignFile(orderId, file);setError('');}catch (e) {setError(workflowError(e, 'The file could not be opened.'));}};
  const art = isRasterFile(file)
    ? picture ? <img src={picture} alt={`Latest uploaded design: ${name}`} />
      : <p className="ck-wf-muted" role="status">{picture === null ? 'The preview could not be loaded. You can still open the file.' : 'Loading preview…'}</p>
    : <span className="ck-wf-file-art"><FileText size={36} aria-hidden="true" /><span>{designFileKind(file)}</span></span>;
  return <>
    <div className="ck-wf-preview">{art}</div>
    <div className="ck-wf-preview-foot"><div className="ck-wf-design-meta"><strong>{name}</strong><div className="ck-wf-muted">{file.lineNo ? `Sub Item ${file.lineNo} · ` : ''}{designFileSource(file)} · Uploaded {formatStamp(file.uploadedAt, zone)}</div></div>
      <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" onClick={() => void open()}>{isCdr(file) ? 'Download file' : 'View file'}</button>
      {onReplace && <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" aria-label={`Replace design ${name}`} onClick={onReplace}>Replace design</button>}
      {isRasterFile(file) && picture && <button type="button" className="ck-wf-icon-btn" aria-label={`Expand latest uploaded design: ${name}`} onClick={() => setExpanded(true)}><Maximize2 size={14} aria-hidden="true" /></button>}
    </div>
    {error && <p className="ck-wf-error" role="alert">{error}</p>}
    {file.workflowReceiptPending && <p className="ck-wf-muted" role="status">Design saved. Workflow acknowledgement is pending; stage advancement remains paused.</p>}
    {expanded && <Modal title="Latest uploaded design" subtitle={name} onClose={() => setExpanded(false)} footer={<button type="button" className="ck-btn ck-btn-ghost" onClick={() => setExpanded(false)}>Close</button>}><div className="ck-wf-preview is-large">{art}</div></Modal>}
  </>;
}
