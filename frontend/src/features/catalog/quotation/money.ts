// The quotation money formula, in integer paise, rounding half up. A live preview only: the server's QuotationMath is
// authoritative and both are pinned by contracts/fixtures/quotation-math-vectors.json.

export type GstMode = 'NONE' | 'CGST_SGST' | 'IGST';
export type GstRate = 0 | 5 | 12 | 18 | 28;

export interface QuotationInput {
  lines: { quantity: number; ratePaise: number }[];
  discountBasisPoints: number;
  discountPaise: number;
  gstMode: GstMode;
  gstRate: GstRate;
  shippingPaise: number;
}

export interface QuotationTotals {
  subtotalPaise: number;
  discountValuePaise: number;
  taxablePaise: number;
  cgstPaise: number;
  sgstPaise: number;
  igstPaise: number;
  gstTotalPaise: number;
  shippingPaise: number;
  grandTotalPaise: number;
}

function safe(n: number): number {
  if (!Number.isSafeInteger(n)) throw new RangeError('Amount out of range');
  return n;
}

function mul(a: number, b: number): number {
  return safe(a * b);
}

function add(a: number, b: number): number {
  return safe(a + b);
}

// round-half-up of n / d for non-negative n and positive d.
function divideHalfUp(n: number, d: number): number {
  return Math.floor(add(mul(n, 2), d) / mul(d, 2));
}

export function computeQuotationTotals(input: QuotationInput): QuotationTotals {
  let subtotal = 0;
  for (const line of input.lines) subtotal = add(subtotal, mul(line.quantity, line.ratePaise));
  const flat = input.discountPaise > 0 ? input.discountPaise : divideHalfUp(mul(subtotal, input.discountBasisPoints), 10_000);
  const discount = Math.min(flat, subtotal);
  const taxable = subtotal - discount;
  const rate = input.gstMode === 'NONE' ? 0 : input.gstRate;
  let cgst = 0;
  let sgst = 0;
  let igst = 0;
  if (input.gstMode === 'CGST_SGST') {
    cgst = divideHalfUp(mul(taxable, rate), 200);
    sgst = cgst;
  } else if (input.gstMode === 'IGST') {
    igst = divideHalfUp(mul(taxable, rate), 100);
  }
  const gst = add(add(cgst, sgst), igst);
  return {
    subtotalPaise: subtotal,
    discountValuePaise: discount,
    taxablePaise: taxable,
    cgstPaise: cgst,
    sgstPaise: sgst,
    igstPaise: igst,
    gstTotalPaise: gst,
    shippingPaise: input.shippingPaise,
    grandTotalPaise: add(add(taxable, gst), input.shippingPaise),
  };
}

/** "12", "12.5" and "12.50" are accepted; anything else (empty, 3 decimals, commas, negatives, text) is null. */
export function parseRupeesToPaise(text: string): number | null {
  const m = /^(\d+)(?:\.(\d{1,2}))?$/.exec(text.trim());
  if (!m) return null;
  const paise = Number(m[1]) * 100 + Number((m[2] ?? '').padEnd(2, '0'));
  return Number.isSafeInteger(paise) ? paise : null;
}

const rupees = new Intl.NumberFormat('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });

export function formatRupees(paise: number): string {
  return `₹${rupees.format(paise / 100)}`;
}
