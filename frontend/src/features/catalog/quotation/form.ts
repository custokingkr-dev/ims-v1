// The quotation editor's text state, its checks (the server's QuotationDraft limits, mirrored so a request is never sent that
// the server would refuse) and the request body it becomes. Money stays integer paise from parse to request.
import type { OrderQuotationPrefill, OrderQuotationRecord } from '../../../generated/catalogClient';
import type { QuotationSave } from './api';
import { computeQuotationTotals, parseRupeesToPaise, type GstMode, type GstRate, type QuotationTotals } from './money';

export const MAX_LINES = 200;
const MAX_PAISE = 1_000_000_000;
const MAX_QUANTITY = 1_000_000;
const GSTIN = /^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$/;
export const GST_RATES: GstRate[] = [0, 5, 12, 18, 28];

export interface LineForm { key: number; description: string; quantity: string; rate: string }
export interface QuotationForm {
  buyerName: string; buyerCode: string; billingAddress: string; buyerGstin: string;
  lines: LineForm[];
  discountPercent: string; discountRupees: string; shippingRupees: string;
  gstMode: GstMode; gstRate: string; notes: string;
}

let lastKey = 0;
export const newLine = (): LineForm => ({ key: ++lastKey, description: '', quantity: '1', rate: '' });

/** Paise as the rupee text an input takes ("25.50"); blank instead of zero when asked. */
export function paiseText(paise: number, blankZero = false): string {
  if (blankZero && paise === 0) return '';
  return `${Math.trunc(paise / 100)}.${String(paise % 100).padStart(2, '0')}`;
}

/** Basis points as a percentage ("10", "12.50"), blank for none. */
function percentText(basisPoints: number): string {
  if (basisPoints === 0) return '';
  return basisPoints % 100 === 0 ? String(basisPoints / 100) : paiseText(basisPoints);
}

/**
 * The editor state for a saved quotation, or for the server's one-time prefill. A prefilled line the old quote never priced
 * comes with rate 0; it is left blank so nobody quotes it at zero by accident. A saved zero rate is a decision and stays.
 */
export function formFrom(content: OrderQuotationRecord | OrderQuotationPrefill, prefilled: boolean): QuotationForm {
  return {
    buyerName: content.buyer.name, buyerCode: content.buyer.code, billingAddress: content.buyer.billingAddress, buyerGstin: content.buyer.gstin,
    lines: content.lines.length === 0 ? [newLine()] : content.lines.map((line) => ({
      key: ++lastKey, description: line.description, quantity: String(line.quantity), rate: prefilled && line.ratePaise === 0 ? '' : paiseText(line.ratePaise),
    })),
    discountPercent: percentText(content.discountBasisPoints),
    discountRupees: paiseText(content.discountPaise, true),
    shippingRupees: paiseText(content.shippingPaise, true),
    gstMode: content.gstMode, gstRate: String(content.gstMode === 'NONE' ? 0 : content.gstRate), notes: content.notes,
  };
}

export function emptyForm(): QuotationForm {
  return { buyerName: '', buyerCode: '', billingAddress: '', buyerGstin: '', lines: [newLine()], discountPercent: '', discountRupees: '',
    shippingRupees: '', gstMode: 'NONE', gstRate: '0', notes: '' };
}

/** The form without its React keys, so two forms with the same content compare equal. */
export function snapshot(form: QuotationForm): string {
  return JSON.stringify({ ...form, lines: form.lines.map(({ description, quantity, rate }) => ({ description, quantity, rate })) });
}

const LINE_FIELDS = ['description', 'quantity', 'rate'] as const;
export const lineField = (line: LineForm, field: typeof LINE_FIELDS[number]) => `line:${line.key}:${field}`;

export interface CheckedForm {
  /** Field key to message; line keys come from {@link lineField}. */
  errors: Map<string, string>;
  /** The request body when every field is valid, else null. */
  body: Omit<QuotationSave, 'version'> | null;
  /** The browser's preview of the server's totals when every field is valid, else null. */
  totals: QuotationTotals | null;
  /** Each line's amount when its quantity and rate are valid. */
  amounts: (number | null)[];
  /** Why the draft cannot be saved yet, for the action row. */
  blocked: string;
}

const RUPEES = 'Enter rupees, such as 25 or 25.50.';
const TOO_MUCH = 'Enter at most ₹1,00,00,000.00.';
const longer = (max: number) => `Use at most ${max.toLocaleString('en-IN')} characters.`;

function rupees(text: string, errors: Map<string, string>, key: string, optional: boolean): number | null {
  if (optional && text.trim() === '') return 0;
  const paise = parseRupeesToPaise(text);
  if (paise === null) { errors.set(key, RUPEES); return null; }
  if (paise > MAX_PAISE) { errors.set(key, TOO_MUCH); return null; }
  return paise;
}

export function checkForm(form: QuotationForm): CheckedForm {
  const errors = new Map<string, string>();
  const name = form.buyerName.trim();
  if (!name) errors.set('buyerName', "Enter the buyer's name.");
  else if (name.length > 200) errors.set('buyerName', longer(200));
  if (form.buyerCode.trim().length > 50) errors.set('buyerCode', longer(50));
  if (form.billingAddress.trim().length > 500) errors.set('billingAddress', longer(500));
  const gstin = form.buyerGstin.trim().toUpperCase();
  if (gstin && !GSTIN.test(gstin)) errors.set('buyerGstin', 'Enter a valid 15-character GSTIN, or leave it blank.');
  if (form.notes.trim().length > 1000) errors.set('notes', longer(1000));

  const lines = form.lines.map((line) => {
    const description = line.description.trim();
    if (!description) errors.set(lineField(line, 'description'), 'Enter a description.');
    else if (description.length > 300) errors.set(lineField(line, 'description'), longer(300));
    const quantityText = line.quantity.trim();
    const quantity = /^\d+$/.test(quantityText) ? Number(quantityText) : NaN;
    const quantityValid = quantity >= 1 && quantity <= MAX_QUANTITY;
    if (!quantityValid) errors.set(lineField(line, 'quantity'), 'Enter a whole number from 1 to 10,00,000.');
    const ratePaise = rupees(line.rate, errors, lineField(line, 'rate'), false);
    return { description, quantity: quantityValid ? quantity : null, ratePaise };
  });
  const amounts = lines.map(({ quantity, ratePaise }) => (quantity === null || ratePaise === null ? null : quantity * ratePaise));

  const percent = form.discountPercent.trim() === '' ? 0 : parseRupeesToPaise(form.discountPercent);
  const discountBasisPoints = percent !== null && percent <= 10_000 ? percent : null;
  if (discountBasisPoints === null) errors.set('discountPercent', 'Enter a percentage from 0 to 100, with at most two decimals.');
  const discountPaise = rupees(form.discountRupees, errors, 'discountRupees', true);
  const shippingPaise = rupees(form.shippingRupees, errors, 'shippingRupees', true);
  // A taxed mode starts with no rate chosen, so a quotation is never saved at 0% by leaving the default alone.
  if (form.gstMode !== 'NONE' && !GST_RATES.some((rate) => String(rate) === form.gstRate)) errors.set('gstRate', 'Choose a GST rate.');
  const gstRate = (form.gstMode === 'NONE' ? 0 : Number(form.gstRate)) as GstRate;

  const firstLine = form.lines.findIndex((line) => LINE_FIELDS.some((field) => errors.has(lineField(line, field))));
  const blocked = errors.has('buyerName') ? "Enter the buyer's name to save."
    : firstLine >= 0 ? `Complete line ${firstLine + 1} to save.`
      : errors.has('gstRate') && errors.size === 1 ? 'Choose a GST rate to save.'
      : errors.size > 0 ? 'Correct the highlighted fields to save.' : '';
  if (errors.size > 0 || discountBasisPoints === null || discountPaise === null || shippingPaise === null) {
    return { errors, body: null, totals: null, amounts, blocked };
  }
  const priced = lines.map(({ description, quantity, ratePaise }) => ({ description, quantity: quantity as number, ratePaise: ratePaise as number }));
  let totals: QuotationTotals;
  try {
    totals = computeQuotationTotals({ lines: priced, discountBasisPoints, discountPaise, gstMode: form.gstMode, gstRate, shippingPaise });
  } catch {
    return { errors, body: null, totals: null, amounts, blocked: 'The total is too large to quote. Reduce a quantity or a rate.' };
  }
  return {
    errors, totals, amounts, blocked: '',
    body: {
      buyerName: name, buyerCode: form.buyerCode.trim(), billingAddress: form.billingAddress.trim(), buyerGstin: gstin, lines: priced,
      discountBasisPoints, discountPaise, shippingPaise, gstMode: form.gstMode, gstRate, notes: form.notes.trim(),
    },
  };
}
