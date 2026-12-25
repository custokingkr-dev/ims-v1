import { catalogClient } from '../../../services/catalogApi';
import type { OrderInvoicePayment, OrderInvoiceSummary, OrderQuotation } from '../../../generated/catalogClient';
import type { GstMode, GstRate } from './money';

/** The categories priced through a quotation (school-core `CatalogOrderQuotationService.CATEGORIES`); every other keeps the old quote. */
export const QUOTATION_CATEGORIES = ['NOTEBOOKS', 'FLIERS', 'FLEX', 'BILLBOOKS', 'BILL_BOOKS', 'STANDEES', 'CERTIFICATES'] as const;

export function isQuotationCategory(code: string | null | undefined): boolean {
  return (QUOTATION_CATEGORIES as readonly string[]).includes(String(code ?? ''));
}

/**
 * Why an order of this status takes no quotation changes, for the panel's `orderLockedReason`. The server refuses quotation
 * writes on a DRAFT or CANCELLED order (`CatalogOrderQuotationService.writable`); a draft shows its form instead of a quotation,
 * so only a cancelled order needs saying.
 */
export function quotationLockReason(orderStatus: string | null | undefined): string | undefined {
  return orderStatus === 'CANCELLED' ? 'This order is cancelled, so its quotation can no longer change.' : undefined;
}

/** The request keys `QuotationDraft.parse` reads; money is integer paise and the discount percentage is in basis points. */
export type QuotationSave = {
  version: number | null;
  buyerName: string;
  buyerCode: string;
  billingAddress: string;
  buyerGstin: string;
  lines: { description: string; quantity: number; ratePaise: number }[];
  discountBasisPoints: number;
  discountPaise: number;
  shippingPaise: number;
  gstMode: GstMode;
  gstRate: GstRate;
  notes: string;
};

const MODES = ['NONE', 'CGST_SGST', 'IGST'];
const RATES = [0, 5, 12, 18, 28];
const STATUSES = ['DRAFT', 'SENT', 'ACCEPTED', 'INVOICED'];
const CAPABILITIES = ['edit', 'send', 'accept', 'acceptOnBehalf', 'reopen', 'download', 'issueInvoice', 'downloadInvoice', 'markPaid'];
export const PAYMENT_STATUSES = ['AWAITING_PAYMENT', 'PAID'] as const;
export type PaymentStatus = OrderInvoiceSummary['paymentStatus'];
const TOTALS = ['subtotalPaise', 'discountValuePaise', 'taxablePaise', 'cgstPaise', 'sgstPaise', 'igstPaise', 'gstTotalPaise', 'shippingPaise', 'grandTotalPaise'];

function isRecord(value: unknown): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value);
}
const integer = (value: unknown) => Number.isSafeInteger(value);
const text = (value: unknown) => typeof value === 'string';
const nullableText = (value: unknown) => value == null || typeof value === 'string';
/** A calendar date as the server writes a `LocalDate`: 2026-12-26. */
const calendarDate = (value: unknown) => typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value);

/** The issued invoice's summary (`CatalogOrderInvoiceService.summary`). */
function isInvoice(value: unknown): boolean {
  return isRecord(value) && text(value.id) && value.id !== '' && text(value.invoiceNumber) && value.invoiceNumber !== ''
    && calendarDate(value.issuedOn) && calendarDate(value.dueOn) && integer(value.grandTotalPaise)
    && (PAYMENT_STATUSES as readonly unknown[]).includes(value.paymentStatus);
}

function isContent(value: unknown): boolean {
  return isRecord(value) && isRecord(value.buyer) && ['name', 'code', 'billingAddress', 'gstin'].every((key) => text((value.buyer as Record<string, unknown>)[key]))
    && Array.isArray(value.lines) && value.lines.every((line: unknown) => isRecord(line) && text(line.description)
      && ['lineNo', 'quantity', 'ratePaise', 'amountPaise'].every((key) => integer(line[key])))
    && ['discountBasisPoints', 'discountPaise', 'shippingPaise'].every((key) => integer(value[key]))
    && MODES.includes(String(value.gstMode)) && RATES.includes(Number(value.gstRate)) && text(value.notes)
    && isRecord(value.totals) && TOTALS.every((key) => integer((value.totals as Record<string, unknown>)[key]));
}

/** The quotation as the server sends it, checked rather than trusted: a malformed answer is an error, never a guessed screen. */
export function parseOrderQuotation(value: unknown): OrderQuotation {
  const quotation = isRecord(value) ? value.quotation : undefined;
  const valid = isRecord(value) && text(value.orderId) && nullableText(value.orderNumber) && text(value.categoryCode)
    && isRecord(value.capabilities) && CAPABILITIES.every((key) => typeof (value.capabilities as Record<string, unknown>)[key] === 'boolean')
    && (value.prefill === null || isContent(value.prefill))
    && (value.invoice === null || isInvoice(value.invoice))
    && (quotation === null || (isContent(quotation) && isRecord(quotation) && STATUSES.includes(String(quotation.status)) && integer(quotation.version)
      && ['sentAt', 'acceptedAt', 'acceptNote'].every((key) => nullableText(quotation[key]))
      && (quotation.acceptedVia == null || ['SCHOOL', 'ON_BEHALF'].includes(String(quotation.acceptedVia)))));
  if (!valid) throw new Error('The quotation could not be read. Please reload.');
  return value as unknown as OrderQuotation;
}

const read = async (answer: Promise<unknown>) => parseOrderQuotation(await answer);

/** The invoice's payment answer, checked like the quotation: only its status is used, so only a known status is accepted. */
export function parsePaymentStatus(value: unknown, invoiceId: string): PaymentStatus {
  if (!isRecord(value) || value.id !== invoiceId || !(PAYMENT_STATUSES as readonly unknown[]).includes(value.paymentStatus)) {
    throw new Error('The payment status could not be read. Please reload.');
  }
  return (value as OrderInvoicePayment).paymentStatus;
}

export const quotationApi = {
  get: (orderId: string) => read(catalogClient.getOrderQuotation({ id: orderId })),
  save: (orderId: string, body: QuotationSave) => read(catalogClient.saveOrderQuotation({ id: orderId }, body)),
  send: (orderId: string, version: number) => read(catalogClient.sendOrderQuotation({ id: orderId }, { version })),
  reopen: (orderId: string, version: number) => read(catalogClient.reopenOrderQuotation({ id: orderId }, { version })),
  accept: (orderId: string, version: number, note?: string) => read(catalogClient.acceptOrderQuotation({ id: orderId }, note ? { version, note } : { version })),
  download: (orderId: string) => catalogClient.downloadOrderQuotation({ id: orderId }),
  issueInvoice: (orderId: string, version: number) => read(catalogClient.issueOrderInvoice({ id: orderId }, { version })),
  downloadInvoice: (orderId: string) => catalogClient.downloadOrderInvoice({ id: orderId }),
  setPaymentStatus: async (invoiceId: string, paymentStatus: PaymentStatus) =>
    parsePaymentStatus(await catalogClient.setOrderInvoicePaymentStatus({ invoiceId }, { paymentStatus }), invoiceId),
};

/** The file name the server gives an invoice PDF (`CatalogOrderInvoiceController.download`), which the blob alone does not carry. */
export function invoiceFileName(invoiceNumber: string): string {
  return `Invoice-${invoiceNumber.replace(/[^A-Za-z0-9._-]/g, '_')}.pdf`;
}

/** The HTTP status of a failed request, when it got an answer. */
/**
 * A 409 for a stale quotation version, the one conflict a reload fixes. The server marks it with a code; a 409 that carries no
 * message at all is treated the same, since nothing else can be shown for it.
 */
export function isVersionConflict(error: unknown): boolean {
  if (httpStatus(error) !== 409) return false;
  const data = (error as { response?: { data?: { code?: unknown; message?: unknown } } })?.response?.data;
  return data?.code === 'QUOTATION_VERSION_CONFLICT' || typeof data?.message !== 'string' || data.message.trim() === '';
}

export function httpStatus(error: unknown): number | undefined {
  const status = (error as { response?: { status?: unknown } })?.response?.status;
  return typeof status === 'number' ? status : undefined;
}
