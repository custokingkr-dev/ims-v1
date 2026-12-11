import type { ReactNode } from 'react';
import { ExternalLink } from 'lucide-react';
import { useWorkflow } from './context';
import { formatDay } from './model';
import type { BillBookLine } from './types';

const display = (value: string | number | boolean | null | undefined): string => {
  if (value == null || (typeof value === 'string' && !value.trim())) return 'Not provided';
  if (typeof value === 'boolean') return value ? 'Yes' : 'No';
  return typeof value === 'number' ? value.toLocaleString('en-IN') : value;
};

/** Saved design files may use HTTP or HTTPS; other schemes remain visible text. */
function designHref(value: string | null | undefined): string | null {
  const link = value?.trim();
  if (!link || /\s/.test(link) || !/^https?:\/\//i.test(link)) return null;
  try {
    const url = new URL(link);
    return (url.protocol === 'http:' || url.protocol === 'https:') && url.hostname ? link : null;
  } catch { return null; }
}

function FieldValues({ name, rows }: { name: string; rows: Array<[string, ReactNode]> }) {
  return (
    <table className="ck-wf-bill-details" aria-label={name}>
      <tbody>{rows.map(([label, value]) => <tr key={label}><th scope="row">{label}</th><td>{value}</td></tr>)}</tbody>
    </table>
  );
}

function lineRows(line: BillBookLine): Array<[string, ReactNode]> {
  return [
    ['Size of bill book', display(line.size)],
    ['Pages per book', display(line.pagesPerBook)],
    ['Page copies', display(line.pageCopies)],
    ['Paper color — first page', display(line.paperColorFirstPage)],
    ['Paper color — first copy', display(line.paperColorFirstCopy)],
    ['Paper color — second copy', display(line.paperColorSecondCopy)],
    ['Slips per page', display(line.slipsPerPage)],
    ['Print color — first page', display(line.printColorFirstPage)],
    ['Print color — first copy', display(line.printColorFirstCopy)],
    ['Print color — second copy', display(line.printColorSecondCopy)],
    ['Number of books', display(line.bookCount)],
    ['Numbering required', display(line.numberingRequired)],
    ['Numbering start', display(line.numberingStart)],
    ['Numbering based on', display(line.numberingBasedOn)],
  ];
}

/** One presentation of the persisted bill-book form, reused by intake and planning. */
export function BillBookDetails() {
  const { summary } = useWorkflow();
  if (!summary) return null;
  const details = summary.billBookDetails;
  const href = designHref(details?.designFileLink);
  const design = href
    ? <a className="ck-wf-link" href={href} target="_blank" rel="noopener noreferrer">Open bill book design file <ExternalLink size={13} aria-hidden="true" /><span className="ck-sr-only"> (opens in a new tab)</span></a>
    : display(details?.designFileLink);
  return (
    <div className="ck-wf-bill-book">
      <FieldValues name="Bill book order" rows={[
        ['Order ID', summary.orderNumber ?? summary.orderId], ['School', display(summary.schoolName)],
        ['Item', display(summary.itemLabel)], ['Expected completion', formatDay(summary.requiredByDate) ?? 'Not provided'], ['Design file', design],
      ]} />
      {!details?.lines.length && <p className="ck-wf-muted">Bill book specifications are not available for this saved order.</p>}
      {details?.lines.map((line) => (
        <div key={line.lineNo} className="ck-wf-bill-line">
          {details.lines.length > 1 && <h5>Line {line.lineNo}</h5>}
          <FieldValues name={`Bill book line ${line.lineNo}`} rows={lineRows(line)} />
        </div>
      ))}
    </div>
  );
}
