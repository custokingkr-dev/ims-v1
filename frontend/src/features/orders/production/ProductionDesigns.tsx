import {useEffect,useState} from 'react';
import {getFormOrder} from '../../catalog/api';
import {savedLineSelections,selectionCodes,type FormOrderDetail} from '../../catalog/types';
import {workflowApi} from '../workflow/api';
import {useDesignFiles} from '../workflow/context';
import {currentUploadedDesigns} from '../workflow/designFiles';
import {DesignHistoryDialog,DesignRevisionDialog} from '../workflow/DesignManagement';
import {UploadedDesign} from '../workflow/blocks/LatestDesignBlock';
import {useAuth} from '../../../contexts/AuthContext';
import type {DesignFile} from '../workflow/types';
import type {ProductionOrder,ProductionTrack} from './api';
export function ProductionDesigns({order,track,onChanged}:{order:ProductionOrder;track:ProductionTrack;onChanged:()=>Promise<void>}){
 const {user}=useAuth();const gallery=useDesignFiles(order.orderId,workflowApi.uploadedDesignFiles,order.version);
 const [history,setHistory]=useState(false),[editor,setEditor]=useState<{file?:DesignFile}|null>(null),[detail,setDetail]=useState<FormOrderDetail|null>(null),[detailError,setDetailError]=useState('');
 useEffect(()=>{setHistory(false);setEditor(null);},[order.orderId,track.key]);
 useEffect(()=>{let current=true;getFormOrder(order.orderId).then(data=>{if(current){setDetail(data);setDetailError('');}},()=>{if(current)setDetailError('Saved specifications could not be loaded. Refresh production to retry.');});return()=>{current=false;};},[order.orderId,order.version]);
 const relevant=(gallery.files||[]).filter(file=>!file.lineKey||track.lineKeys.includes(file.lineKey));const files=currentUploadedDesigns(relevant);
 const verifiedReference=order.categoryCode==='TIES'&&['READYMADE','COTTON'].includes(track.key)&&track.stages.some(stage=>stage.key==='ORDER_DETAILS'&&stage.status==='COMPLETED');
 const edit=['OPERATIONS','OPERATOR_SUPERADMIN'].includes(user?.role||'')&&order.status!=='COMPLETED';
 return <><section aria-label="Saved order specifications"><h3>Saved order specifications</h3>{detailError&&<p role="alert">{detailError}</p>}{detail&&<><dl className="ck-production-specs">{Object.entries(selectionCodes(detail.orderSelections)).map(([key,value])=><div key={key}><dt>{key.replace(/_/g,' ')}</dt><dd>{value}</dd></div>)}</dl>{detail.lines.filter(line=>!!line.lineKey&&track.lineKeys.includes(line.lineKey)).map(line=><div key={line.lineKey}><h4>Sub Item {line.lineNo} · {line.bookCount} units</h4><dl className="ck-production-specs">{Object.entries(savedLineSelections(line)).map(([key,value])=><div key={key}><dt>{key.replace(/_/g,' ')}</dt><dd>{value}</dd></div>)}</dl></div>)}</>}</section>
  <section aria-label="Track designs"><h3>Designs · {track.label}</h3>{verifiedReference&&<p className="ck-wf-muted">Operator Superadmin must reopen verified Order Details before replacing references.</p>}{gallery.error?<><p role="alert">{gallery.error}</p><button type="button" className="ck-btn ck-btn-ghost" onClick={()=>void gallery.reload()}>Retry design files</button></>:gallery.files===null?<p role="status">Loading designs...</p>:files.length?<ul className="ck-wf-design-gallery">{files.map(file=><li key={file.id}><UploadedDesign orderId={order.orderId} file={file} zone={order.timeZone} onReplace={edit&&!!file.lineKey?()=>setEditor({file}):undefined}/></li>)}</ul>:<p>No designs uploaded.</p>}
  <div className="ck-production-actions">{edit&&!!track.lineKeys.length&&<button type="button" className="ck-btn ck-btn-ghost" onClick={()=>setEditor({})}>Add design</button>}{relevant.length>0&&<button type="button" className="ck-btn ck-btn-ghost" onClick={()=>setHistory(true)}>Design history</button>}</div>
  {history&&<DesignHistoryDialog orderId={order.orderId} files={relevant} timeZone={order.timeZone} onClose={()=>setHistory(false)}/>}
  {editor&&<DesignRevisionDialog key={`${track.key}:${editor.file?.id||'new'}`} orderId={order.orderId} file={editor.file} draft={track.currentStage==='DESIGNING'} workflowRevision={track.revisionId} allowedLineKeys={track.lineKeys} onClose={()=>{setEditor(null);void gallery.reload();}} onSaved={async()=>{await gallery.reload();await onChanged();}}/>}</section></>;
}
