import type { ReactNode } from 'react';
import { useWorkflow } from './context';
import { formatDay } from './model';
import type { BillBookLine } from './types';
import { displaySavedValue as display, FieldValues, SavedDesignLink } from './SavedDetails';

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
  return (
    <div className="ck-wf-bill-book">
      <FieldValues name="Bill book order" rows={[
        ['Order ID', summary.orderNumber ?? summary.orderId], ['School', display(summary.schoolName)],
        ['Item', display(summary.itemLabel)], ['Required by', formatDay(summary.requiredByDate) ?? 'Not provided'],
        ...(details?.designFileLink ? [['Design link', <SavedDesignLink value={details.designFileLink} label="Open bill book design file" />] as [string, ReactNode]] : []),
      ]} />
      {!details?.lines.length && <p className="ck-wf-muted">Bill book specifications are not available for this saved order.</p>}
      {details?.lines.map((line) => (
        <div key={line.lineNo} className="ck-wf-bill-line">
          <h5>Sub Item {line.lineNo}</h5>
          <FieldValues name={`Bill book sub item ${line.lineNo}`} rows={lineRows(line)} />
        </div>
      ))}
    </div>
  );
}
