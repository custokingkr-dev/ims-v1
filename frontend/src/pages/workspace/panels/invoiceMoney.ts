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

/**
 * The pre-GST amount a manual invoice is seeded from, in whole rupees. An order's total already
 * includes its GST, and billing adds 12 % on top, so seeding from the total charged GST twice.
 * An order row without a stored subtotal falls back to its total less its GST.
 */
export function orderSubtotalWholeRupees(order: { subtotal?: unknown; gst?: unknown; totalAmount?: unknown }): number {
  const subtotal = order.subtotal;
  if (subtotal !== null && subtotal !== undefined && subtotal !== '' && Number.isFinite(Number(subtotal))) {
    return paiseToWholeRupees(Number(subtotal));
  }
  return paiseToWholeRupees(Math.max(0, Number(order.totalAmount || 0) - Number(order.gst || 0)));
}

/** Two ledgers in one rupee figure: billing's whole rupees plus an order invoice's paise. */
export function mergedRupees(legacyWholeRupees: number, orderPaise: number): number {
  return Number(legacyWholeRupees || 0) + Number(orderPaise || 0) / 100;
}
