import type { OrderInvoiceListItem, OrderInvoiceStats } from '../../../generated/catalogClient';

// The invoice screens read two ledgers: billing's manual invoices and school-core's order invoices issued from accepted
// quotations. These helpers keep one ledger's failure from stopping the other and name what a merged figure is missing.

/** The most order invoices `GET /supply/order-invoices` returns in one call (the server's ceiling; its default is 100). */
export const ORDER_INVOICE_LIMIT = 500;

/** Runs a request so that even a synchronous throw becomes a rejection, keeping one ledger's failure from stopping the other. */
export const attempt = <T,>(request: () => Promise<T>): Promise<T> => Promise.resolve().then(request);

/** The server's reason for a rejected request, or the fallback; empty for a fulfilled one. */
export const reasonOf = (result: PromiseSettledResult<unknown>, fallback: string): string =>
  result.status === 'rejected' ? ((result.reason as any)?.response?.data?.message || fallback) : '';

/** Order invoices from school-core; a row without its number is not one and is dropped. */
export function orderInvoiceRows(data: unknown): OrderInvoiceListItem[] {
  return Array.isArray(data) ? data.filter((r: any) => typeof r?.invoiceNumber === 'string' && typeof r?.orderId === 'string') : [];
}

/** Order invoice statistics, or null when the answer is not an object of them. */
export function orderInvoiceStats(data: unknown): OrderInvoiceStats | null {
  return data && typeof data === 'object' && !Array.isArray(data) ? data as OrderInvoiceStats : null;
}

/** The sub-line of a merged figure: which ledger, if any, it is missing. */
export function partialSub(manualFailed: boolean, orderFailed: boolean, sub: string): string {
  if (manualFailed && orderFailed) return 'Did not load';
  if (manualFailed) return 'Partial: manual invoices did not load';
  if (orderFailed) return 'Partial: order invoices did not load';
  return sub;
}

/**
 * The sub-line of Paid and Pending, which count order invoices from the list: when the statistics know of more order
 * invoices than the list returned, the count is partial and says how much of it was counted.
 */
export function countSub(manualFailed: boolean, orderListFailed: boolean, loaded: number, total: number | null | undefined, sub: string): string {
  if (!manualFailed && !orderListFailed && typeof total === 'number' && total > loaded) {
    return `Partial: latest ${loaded} of ${total} order invoices counted`;
  }
  return partialSub(manualFailed, orderListFailed, sub);
}

/** Whether the list holds fewer order invoices than the statistics count. */
export function orderListCapped(loaded: number, stats: OrderInvoiceStats | null): boolean {
  return typeof stats?.count === 'number' && stats.count > loaded;
}
