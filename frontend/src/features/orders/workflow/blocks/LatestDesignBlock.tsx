import { useEffect, useState } from 'react';
import { FileText, Maximize2 } from 'lucide-react';
import { Modal } from '../../../../components/Modal';
import { formatStamp } from '../../shared/slaFormat';
import { workflowApi, workflowError } from '../api';
import { useDesignFiles, useWorkflow } from '../context';
import { currentUploadedDesigns, designFileKind, designFileName, designFileSource, isCdr, isRasterFile, openDesignFile, useDesignPicture } from '../designFiles';
import type { BlockSpec, DesignFile } from '../types';
import { BlockCard } from './shared';

/** Read-only artwork from the existing authenticated upload ledger, independent of former school PDF links. */
export function LatestDesignBlock({ block }: { block: BlockSpec }) {
  const { view, designFiles, preview } = useWorkflow();
  const uploaded = useDesignFiles(view.orderId, preview ? null : workflowApi.uploadedDesignFiles, designFiles.files);
  const gallery = preview ? designFiles : uploaded;
  const files = currentUploadedDesigns(gallery.files ?? []);
  useEffect(()=>{
    const anchor=window.location.hash;
    if (/^#design-asset-\d+$/.test(anchor) && files.some(file=>`#design-asset-${file.id}`===anchor))
      document.getElementById(anchor.slice(1))?.scrollIntoView?.({block:'center'});
  },[view.orderId,gallery.files]);
  return <BlockCard title={block.type === 'LATEST_DESIGN' ? block.title || 'Latest uploaded design' : 'Latest uploaded design'}>
    {gallery.error ? <><p role="alert" className="ck-wf-error">{gallery.error}</p><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" onClick={() => void gallery.reload()}>Retry design files</button></>
      : gallery.files === null ? <p role="status" className="ck-wf-muted">Loading design files…</p>
        : files.length ? <ul className="ck-wf-design-gallery" aria-label="Current uploaded designs">{files.map(file => <li id={`design-asset-${file.id}`} key={`${view.orderId}:${file.id}`}><UploadedDesign orderId={view.orderId} file={file} zone={view.timeZone} /></li>)}</ul>
          : <p className="ck-wf-muted">No design uploaded yet.</p>}
  </BlockCard>;
}

function UploadedDesign({ orderId, file, zone }: { orderId: string; file: DesignFile; zone: string }) {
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
      {isRasterFile(file) && picture && <button type="button" className="ck-wf-icon-btn" aria-label={`Expand latest uploaded design: ${name}`} onClick={() => setExpanded(true)}><Maximize2 size={14} aria-hidden="true" /></button>}
    </div>
    {error && <p className="ck-wf-error" role="alert">{error}</p>}
    {expanded && <Modal title="Latest uploaded design" subtitle={name} onClose={() => setExpanded(false)} footer={<button type="button" className="ck-btn ck-btn-ghost" onClick={() => setExpanded(false)}>Close</button>}><div className="ck-wf-preview is-large">{art}</div></Modal>}
  </>;
}
