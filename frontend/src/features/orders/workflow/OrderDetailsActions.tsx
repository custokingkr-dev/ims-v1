import { useEffect, useRef, useState } from 'react';
import { Download, ExternalLink } from 'lucide-react';
import api from '../../../services/api';
import { useWorkflow } from './context';

export const OPERATIONS_DESIGN_FOLDER = 'https://drive.google.com/drive/folders/1avI0LroZ1KNtCLBTm5OlMRkxlunaT9Mh';

export function OrderDetailsActions() {
  const { summary, view, user, preview } = useWorkflow();
  const [busy,setBusy]=useState(false);const locked=useRef(false);const [error,setError]=useState('');
  const scope=useRef(view.orderId);scope.current=view.orderId;
  const generation=useRef(0);
  useEffect(()=>{++generation.current;locked.current=false;setBusy(false);setError('');return()=>{++generation.current;};},[view.orderId]);
  const download=async(format:'xlsx'|'pdf')=>{
    if (locked.current || !summary || preview) return;
    const id=view.orderId;const request=generation.current;locked.current=true;setBusy(true);setError('');
    try {
      const result=await api.get<Blob>(`/catalog/orders/${encodeURIComponent(id)}/export`,{params:{format,portalOrigin:window.location.origin},responseType:'blob'});
      if (scope.current!==id||generation.current!==request) return;
      const type=format==='pdf'?'application/pdf':'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';
      const url=URL.createObjectURL(new Blob([result.data],{type}));const anchor=document.createElement('a');
      anchor.href=url;anchor.download=`Order_Details_${(summary.orderNumber || id).replace(/[^A-Za-z0-9_-]/g,'_')}.${format}`;
      document.body.append(anchor);anchor.click();anchor.remove();setTimeout(()=>URL.revokeObjectURL(url),1000);
    } catch { if(scope.current===id&&generation.current===request)setError(format==='pdf'?'PDF could not be exported. Try Excel or retry.':'Order details could not be exported. Please try again.'); }
    finally {if(scope.current===id&&generation.current===request){locked.current=false;setBusy(false);}}
  };
  const operations=user?.role==='OPERATIONS'||user?.role==='OPERATOR_SUPERADMIN';
  return <div className="ck-wf-order-actions">
    <div className="ck-wf-order-export" role="group" aria-label="Export order details">
      <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={busy||!summary||!!preview} onClick={()=>void download('xlsx')}><Download size={14} aria-hidden="true"/>Export Excel</button>
      <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={busy||!summary||!!preview} onClick={()=>void download('pdf')}><Download size={14} aria-hidden="true"/>Export PDF</button>
      {busy&&<span role="status">Preparing export…</span>}
    </div>
    {error&&<p role="alert" className="ck-wf-error">{error}</p>}
    {operations&&<aside className="ck-wf-manual-artwork" aria-label="Manual design uploads">
      <a className="ck-btn ck-btn-ghost ck-btn-sm" href={OPERATIONS_DESIGN_FOLDER} target="_blank" rel="noopener noreferrer"><ExternalLink size={14} aria-hidden="true"/>Upload images in Google Drive<span className="ck-sr-only"> (opens in a new tab)</span></a>
      <p><strong>Important for Operations:</strong> Name each file in this format: <code>SCHOOL_NAME_ORDER_NO_DDMMYYY</code>.</p>
      <p className="ck-wf-muted">Upload manually in Google Drive. These files do not automatically appear in the portal gallery.</p>
    </aside>}
  </div>;
}
