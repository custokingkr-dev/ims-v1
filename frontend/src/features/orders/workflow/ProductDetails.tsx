import { useWorkflow } from './context';
import { formatDay } from './model';
import { displaySavedValue, FieldValues, SavedDesignLink } from './SavedDetails';
import { LineDesignUpload } from './LineDesignUpload';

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
        ['Item', displaySavedValue(summary.itemLabel)], ['Expected completion', formatDay(summary.requiredByDate) ?? 'Not provided'],
        ['Design file', <SavedDesignLink value={details?.designFileLink} />],
      ]} />
      {!details?.lines.length && <p className="ck-wf-muted">Product specifications are not available for this saved order.</p>}
      {details?.lines.map((line) => (
        <div key={line.lineNo} className="ck-wf-bill-line">
          {details.lines.length > 1 && <h5>Line {line.lineNo}</h5>}
          <FieldValues name={`Product line ${line.lineNo}`} rows={[
            ...line.fields.map((field): [string, string] => [field.label,
              field.value == null || !field.value.trim() ? 'Not provided' : `${field.value}${field.unit ? ` ${field.unit}` : ''}`]),
            ['Quantity', displaySavedValue(line.quantity)],
          ]} />
          {summary.category==='FLEX'&&<LineDesignUpload key={`${summary.orderId}:${line.lineNo}`} lineNo={line.lineNo} lineKey={summary.lines.find(saved=>saved.lineNo===line.lineNo)?.lineKey}/>}
        </div>
      ))}
    </div>
  );
}
