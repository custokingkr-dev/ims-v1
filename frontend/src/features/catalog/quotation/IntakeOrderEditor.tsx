import { useEffect, useState } from 'react';
import { Modal } from '../../../components/Modal';
import type { OrderQuotation } from '../../../generated/catalogClient';
import { errorMessage, getFormOrder } from '../api';
import { savedLineSelections, selectionCodes, type FormOrderDetail } from '../types';
import { quotationApi } from './api';

type EditorProps = { orderId: string; onClose: () => void; onSaved: (next: OrderQuotation) => void };
type EditableLine = { lineKey: string; selections: Record<string, string>; bookCount: number; pageCount: number };

export function IntakeOrderEditor({ orderId, onClose, onSaved }: EditorProps) {
  const [detail, setDetail] = useState<FormOrderDetail>();
  const [lines, setLines] = useState<EditableLine[]>([]);
  const [requiredByDate, setRequiredByDate] = useState('');
  const [notes, setNotes] = useState('');
  const [error, setError] = useState('');
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    let alive = true;
    getFormOrder(orderId).then(next => {
      if (!alive) return;
      setDetail(next);
      setRequiredByDate(next.order.requiredByDate || '');
      setNotes(next.order.notes || '');
      setLines(next.lines.map(line => ({
        lineKey: line.lineKey || '', selections: savedLineSelections(line),
        bookCount: line.requestedBookCount, pageCount: line.requestedPageCount,
      })));
    }).catch(e => { if (alive) setError(errorMessage(e, 'The saved order could not be loaded.')); });
    return () => { alive = false; };
  }, [orderId]);

  const changeLine = (index: number, change: (line: EditableLine) => EditableLine) =>
    setLines(current => current.map((line, at) => at === index ? change(line) : line));

  const save = async () => {
    if (!detail || saving || lines.some(line => !line.lineKey)) return;
    setSaving(true);
    setError('');
    try {
      onSaved(await quotationApi.editOrderDetails(orderId, {
        version: detail.version, requiredByDate: requiredByDate || null, notes,
        orderData: { orderSelections: selectionCodes(detail.orderSelections), lines },
      }));
    } catch (e) {
      setError(errorMessage(e, 'The order details could not be saved.'));
    } finally {
      setSaving(false);
    }
  };

  return <Modal title="Edit order details" onClose={onClose} disabled={saving} footer={<>
    <button type="button" className="ck-btn ck-btn-ghost" onClick={onClose} disabled={saving}>Cancel</button>
    <button type="button" className="ck-btn ck-btn-g" disabled={saving || !detail || lines.some(line => !line.lineKey)}
      onClick={() => void save()}>{saving ? 'Saving?' : 'Save order details'}</button>
  </>}>
    <p>Saving clears the current quotation confirmation. Review and resend the quotation for the changed order.</p>
    {error && <p role="alert" className="ck-alert ck-alert-re">{error}</p>}
    {!detail && !error && <p role="status">Loading saved order details?</p>}
    {detail && <fieldset className="ck-product-fieldset" disabled={saving}>
      <label className="field"><span>Required date</span><input type="date" value={requiredByDate}
        onChange={event => setRequiredByDate(event.target.value)}/></label>
      <label className="field"><span>Order notes</span><textarea value={notes} rows={3} maxLength={1000}
        onChange={event => setNotes(event.target.value)}/></label>
      {lines.map((line, index) => <fieldset className="ck-product-fieldset" key={line.lineKey || index}>
        <legend>Sub Item {index + 1}</legend>
        {detail.formDefinition.category.code !== 'MEDALS' && <label className="field"><span>Quantity</span><input type="number" min={1} step={1}
          value={line.bookCount} onChange={event => changeLine(index, current => ({ ...current, bookCount: Number(event.target.value) }))}/></label>}
        {detail.formDefinition.category.paged && <label className="field"><span>Printed pages</span><input type="number" min={1} step={1}
          value={line.pageCount} onChange={event => changeLine(index, current => ({ ...current, pageCount: Number(event.target.value) }))}/></label>}
        {detail.formDefinition.groups.filter(group => group.active && group.scope === 'LINE' &&
          group.inputType && group.inputType !== 'SELECT' && Object.prototype.hasOwnProperty.call(line.selections, group.code)).map(group =>
          <label className="field" key={group.code}><span>{group.label}</span><input
            type={group.inputType === 'TEXT' ? 'text' : 'number'}
            step={group.inputType === 'DECIMAL' ? 'any' : undefined}
            value={line.selections[group.code]} onChange={event => {
              const value = event.target.value;
              changeLine(index, current => ({ ...current, selections: { ...current.selections, [group.code]: value } }));
            }}/></label>)}
      </fieldset>)}
    </fieldset>}
  </Modal>;
}
