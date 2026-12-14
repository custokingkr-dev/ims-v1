import { useRef, useState } from 'react';
import api from '../../../services/api';
import { OrderAssetField } from '../../catalog/OrderAssetField';
import { useWorkflow } from './context';

/** Initial order artwork can be corrected during intake. Later production uses the existing design-review workflow. */
export function LineDesignUpload({lineKey,lineNo}:{lineKey:string|undefined;lineNo:number}) {
  const {view,summary,user,busy,preview,run,designFiles}=useWorkflow();
  const [file,setFile]=useState<File>();const locked=useRef(false);
  if (!lineKey||!user?.canUploadLineArtwork||preview||summary?.status!=='ORDER_DETAILS'||view.steps[0]?.status!=='ACTIVE') return null;
  const upload=async()=>{
    if (!file||locked.current) return;locked.current=true;
    try {
      const form=new FormData();form.append('file',file);
      if(await run(()=>api.post(`/supply/orders/${encodeURIComponent(view.orderId)}/lines/${encodeURIComponent(lineKey)}/design`,form),`Line ${lineNo} design uploaded`)) {
        await designFiles.reload();setFile(undefined);
      }
    } finally {locked.current=false;}
  };
  return <div className="ck-wf-line-design-upload">
    <OrderAssetField assetKind="DESIGN" label={`Line ${lineNo} design upload`} requirement="Optional · replaces only this line"
      file={file} onFile={setFile} disabled={busy} accept="image/png,image/jpeg,image/webp,application/pdf" maxBytes={10*1024*1024}/>
    <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" disabled={!file||busy} onClick={()=>void upload()}>Upload Line {lineNo} design</button>
  </div>;
}
