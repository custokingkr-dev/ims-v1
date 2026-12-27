import { QuotationPanel } from '../../../catalog/quotation/QuotationPanel';
import { quotationLockReason } from '../../../catalog/quotation/api';
import { useWorkflow } from '../context';
import type { BlockSpec } from '../types';
import { BlockCard, blockTitle } from './shared';

/**
 * The Quotation & Billing card (quotation and billing PR 3): the same quotation panel as the order screen. The stage's gate
 * reads the quotation from school-core, so every accepted write reloads the order and the list of what is left follows it.
 * The layout preview has no order behind it, so it says what the card holds instead of reading a quotation.
 */
export function QuotationBlock({ block }: { block: BlockSpec }) {
  const { view, summary, reload, preview = false } = useWorkflow();
  return (
    <BlockCard title={blockTitle(block)} className="ck-wf-quotation">
      {preview
        ? <p className="ck-wf-muted">The order&apos;s quotation appears here. Staff prepare and send it, and the stage can be completed once the school has accepted it.</p>
        : <QuotationPanel orderId={view.orderId} categoryCode={view.categoryCode} onChanged={() => { void reload(); }}
          orderLockedReason={quotationLockReason(summary?.status)} headingLevel={5} />}
    </BlockCard>
  );
}
