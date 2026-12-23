import { useId } from 'react';
import { useWorkflow } from '../context';
import { checkedItems, checklistProgress, valueText } from '../model';
import type { BlockSpec, ChecklistSpec } from '../types';
import { Badge, BlockCard, blockTitle, useStage } from './shared';
import { FieldInput, fieldError } from './FieldsBlock';

/** A checklist's "N/M complete" badge and, for four or more items, its bar and percentage. */
export function ChecklistMeter({ spec, checked, signedOff, label }: { spec: ChecklistSpec; checked: number[]; signedOff: boolean; label: string }) {
  const progress = checklistProgress(spec, checked, signedOff);
  return (
    <>
      <Badge tone={progress.complete ? 'success' : 'warning'}>{progress.done}/{progress.total} complete</Badge>
      {progress.total >= 4 && (
        <div className="ck-wf-meter">
          <div className="ck-wf-meter-bar" role="progressbar" aria-label={`${label} progress`} aria-valuemin={0} aria-valuemax={100} aria-valuenow={progress.percent}>
            <span style={{ width: `${progress.percent}%` }} />
          </div>
          <span className="ck-wf-meter-text">{progress.percent}% complete</span>
        </div>
      )}
    </>
  );
}

/**
 * A checklist from the template. Each tick saves at once, sending only this checklist's list (a partial save), and says so
 * in a toast. The item only a sign-off may tick is read-only and shows who ticked it that way.
 */
export function ChecklistBlock({ block }: { block: BlockSpec }) {
  const { stage, editable, draft, saveData, saveFields } = useStage();
  const { busy } = useWorkflow();
  const key = block.checklist ?? '';
  const spec = stage.spec.checklists[key];
  const meter = useId();
  if (!spec) return null;
  const title = blockTitle(block) ?? 'Checklist';
  const checked = checkedItems(stage.view.data, key).filter((index) => index !== spec.signOffItem);
  const signedOff = !!stage.view.signOff;
  const comments = (block.fields ?? []).filter(field => stage.spec.fields[field] && !stage.spec.fields[field].legacy);
  const changedComments = comments.filter(field => field in draft && draft[field] !== valueText(stage.view.data[field]));
  const invalidComment = comments.some(field => fieldError(stage.spec.fields[field], draft[field] ?? valueText(stage.view.data[field])));
  const toggle = (index: number, on: boolean) => {
    const next = on ? [...checked, index].sort((a, b) => a - b) : checked.filter((item) => item !== index);
    void saveData({ [key]: next }, `${title} updated`);
  };
  return (
    <BlockCard title={null}>
      <fieldset className="ck-wf-checklist" aria-describedby={meter} disabled={busy}>
        <legend className="ck-wf-checklist-legend">{title}</legend>
        <div id={meter} className="ck-wf-checklist-meter"><ChecklistMeter spec={spec} checked={checked} signedOff={signedOff} label={title} /></div>
        <ul>
          {spec.items.map((item, index) => {
            const bySignOff = index === spec.signOffItem;
            const on = bySignOff ? signedOff : checked.includes(index);
            return (
              <li key={`${index}-${item}`} className={on ? 'is-done' : undefined}>
                <label>
                  <input type="checkbox" checked={on} disabled={!editable || bySignOff || busy} onChange={(e) => toggle(index, e.target.checked)} />
                  <span>{item}</span>
                </label>
                {bySignOff && <span className="ck-wf-muted">{signedOff ? 'Ticked by reviewer sign-off' : 'Set only by the reviewer sign-off'}</span>}
                {block.fields?.[index] && stage.spec.fields[block.fields[index]] && (
                  <div className="ck-wf-checklist-comment"><FieldInput name={block.fields[index]} spec={stage.spec.fields[block.fields[index]]} /></div>
                )}
              </li>
            );
          })}
        </ul>
      </fieldset>
      {editable && comments.length > 0 && (
        <div className="ck-wf-block-actions">
          <button type="button" className="ck-btn ck-btn-ghost" disabled={busy || !changedComments.length || invalidComment}
            onClick={() => void saveFields(changedComments, `${title} comments saved`)}>{block.save?.trim() || 'Save comments'}</button>
        </div>
      )}
    </BlockCard>
  );
}
