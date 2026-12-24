// Billing stores every invoice amount in whole rupees (billing migration V9, invoice monetary
// policy), while orders carry paise. The invoice screens therefore show and send invoice
// amounts unchanged, and convert only an order's paise total when it seeds a new invoice.

/** The GST rate billing applies to these invoices. */
export const INVOICE_GST_PERCENT = 12;

/** GST on a whole-rupee amount, rounded half up in integer arithmetic exactly as billing does. */
export function gstOf(amountRupees: number): number {
  return Math.round((Number(amountRupees || 0) * INVOICE_GST_PERCENT) / 100);
}

/** An order's paise total as the nearest whole rupee, the only unit billing's ledger accepts. */
export function paiseToWholeRupees(paise: number): number {
  return Math.round(Number(paise || 0) / 100);
}
