import { formatStamp } from '../../shared/slaFormat';
import { useWorkflow } from '../context';
import { useStage } from './shared';

/** A saved request for the current evidence; review decisions remain separate server-authorized actions. */
export function ReviewRequestControls({ reviewer, label }: { reviewer: string; label: string }) {
  const { view, busy, mutate, api: workflowApi } = useWorkflow();
  const { stage, flush } = useStage();
  const pending = stage.view.reviewRequest;
  const request = async () => {
    const current = await flush();
    if (current) await mutate(() => workflowApi.requestReview(view.orderId, stage.view.step, current.version), 'Review requested');
  };
  if (pending?.decision === 'CHANGES_REQUESTED') return <div className="ck-wf-record" role="status">
    <div className="ck-wf-strong">Changes requested by {pending.byName ?? `user ${pending.by}`}.</div>
    {pending.comment && <p>{pending.comment}</p>}
    <p className="ck-wf-muted">{formatStamp(pending.at, view.timeZone)}</p>
  </div>;
  if (pending) {
    return (
      <div className="ck-wf-record" role="status">
        <div className="ck-wf-strong">Awaiting {reviewer} review.</div>
        <p className="ck-wf-muted">Requested by {pending.byName ?? `user ${pending.by}`} · {formatStamp(pending.at, view.timeZone)}</p>
      </div>
    );
  }
  if (!stage.view.can.canRequestReview) return null;
  return (
    <div className="ck-wf-block-actions">
      <button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={() => void request()}>{label}</button>
    </div>
  );
}
