import type { ReactNode } from 'react';
import { useWorkflow } from './context';
import { formatDay } from './model';
import { displaySavedValue, FieldValues, SavedDesignLink } from './SavedDetails';

export const detailedProductCategories = new Set(['FLIERS', 'FLEX', 'BELTS', 'TIES', 'FLUTE_BOARDS', 'CERTIFICATES', 'REPORT_CARDS', 'BROCHURES', 'STANDEES']);

/** Frozen, whitelisted fields from the saved form, shared by intake and planning. */
export function ProductDetails() {
  const { summary } = useWorkflow();
  if (!summary) return null;
  const details = summary.productDetails;
  return (
    <div className="ck-wf-bill-book">
      <FieldValues name="Product order" rows={[
        ['Order ID', summary.orderNumber ?? summary.orderId], ['School', displaySavedValue(summary.schoolName)],
        ['Item', displaySavedValue(summary.itemLabel)], ['Required by', formatDay(summary.requiredByDate) ?? 'Not provided'],
        ...(details?.designFileLink ? [['Design link', <SavedDesignLink value={details.designFileLink} />] as [string, ReactNode]] : []),
      ]} />
      {!details?.lines.length && <p className="ck-wf-muted">Product specifications are not available for this saved order.</p>}
      {details?.lines.map((line) => (
        <div key={line.lineNo} className="ck-wf-bill-line">
          <h5>Sub Item {line.lineNo}</h5>
          <FieldValues name={`Product sub item ${line.lineNo}`} rows={[
            ...line.fields.map((field): [string, string] => [field.label,
              field.value == null || !field.value.trim() ? 'Not provided' : `${field.value}${field.unit ? ` ${field.unit}` : ''}`]),
            ['Quantity', displaySavedValue(line.quantity)],
          ]} />
        </div>
      ))}
    </div>
  );
}
